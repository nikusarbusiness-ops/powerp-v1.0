package de.power.ext;

import de.power.Power;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** Sammelt Spielerstatistiken (Kills, Bloecke, Erze, Geld ...) und speichert sie gebuendelt in der Datenbank. */
public final class StatTracker implements Listener {

    private static volatile StatTracker inst;

    private final Power pl;
    private final Db db;
    private final Map<UUID, Map<String, Long>> pending = new ConcurrentHashMap<>();

    public StatTracker(Power pl, Db db) {
        this.pl = pl;
        this.db = db;
        inst = this;
    }

    public static String[] schema() {
        return new String[]{"CREATE TABLE IF NOT EXISTS pl_stats(uuid TEXT NOT NULL, k TEXT NOT NULL, v INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(uuid,k))"};
    }

    public void start() {
        Bukkit.getScheduler().runTaskTimer(pl, this::flush, 20L * 30, 20L * 30);
    }

    public void stop() {
        flush();
        inst = null;
    }

    // ------------------------------------------------------------------ Zaehler

    public static void moneyIn(UUID id, double v) {
        StatTracker t = inst;
        if (t != null && v >= 1) t.add(id, "money_earned", Math.round(v));
    }

    public static void moneyOut(UUID id, double v) {
        StatTracker t = inst;
        if (t != null && v >= 1) t.add(id, "money_spent", Math.round(v));
    }

    public void add(UUID id, String key, long amount) {
        if (amount == 0) return;
        pending.computeIfAbsent(id, k -> new ConcurrentHashMap<>()).merge(key, amount, Long::sum);
    }

    private void flush() {
        if (pending.isEmpty()) return;
        Map<UUID, Map<String, Long>> snap = new HashMap<>();
        for (UUID id : pending.keySet()) {
            Map<String, Long> m = pending.remove(id);
            if (m != null && !m.isEmpty()) snap.put(id, m);
        }
        if (snap.isEmpty()) return;
        db.run(c -> {
            boolean auto = c.getAutoCommit();
            c.setAutoCommit(false);
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO pl_stats(uuid,k,v) VALUES(?,?,?) ON CONFLICT(uuid,k) DO UPDATE SET v=v+excluded.v")) {
                for (Map.Entry<UUID, Map<String, Long>> e : snap.entrySet()) {
                    for (Map.Entry<String, Long> s : e.getValue().entrySet()) {
                        ps.setString(1, e.getKey().toString()); ps.setString(2, s.getKey()); ps.setLong(3, s.getValue());
                        ps.addBatch();
                    }
                }
                ps.executeBatch();
                c.commit();
            } catch (Exception ex) {
                c.rollback();
                throw ex;
            } finally {
                c.setAutoCommit(auto);
            }
        });
    }

    private void setAbs(UUID id, String key, long value) {
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO pl_stats(uuid,k,v) VALUES(?,?,?) ON CONFLICT(uuid,k) DO UPDATE SET v=excluded.v")) {
                ps.setString(1, id.toString()); ps.setString(2, key); ps.setLong(3, value);
                ps.executeUpdate();
            }
        });
    }

    /** Liest alle Statistiken eines Spielers (inkl. noch nicht gespeicherter Werte). */
    public void read(UUID id, Consumer<Map<String, Long>> cb) {
        db.query(c -> {
            Map<String, Long> out = new HashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT k,v FROM pl_stats WHERE uuid=?")) {
                ps.setString(1, id.toString());
                try (ResultSet r = ps.executeQuery()) { while (r.next()) out.put(r.getString(1), r.getLong(2)); }
            }
            return out;
        }, res -> {
            Map<String, Long> out = res == null ? new HashMap<>() : res;
            Map<String, Long> pend = pending.get(id);
            if (pend != null) pend.forEach((k, v) -> out.merge(k, v, Long::sum));
            Player online = Bukkit.getPlayer(id);
            if (online != null) snapshot(online, out);
            cb.accept(out);
        });
    }

    /** Distanz-/Sprung-Werte aus der Minecraft-Statistik (live fuer Online-Spieler). */
    private void snapshot(Player p, Map<String, Long> out) {
        try {
            long walk = (p.getStatistic(Statistic.WALK_ONE_CM) + p.getStatistic(Statistic.SPRINT_ONE_CM)) / 100L;
            out.put("snap_walk_m", walk);
            out.put("snap_swim_m", p.getStatistic(Statistic.SWIM_ONE_CM) / 100L);
            out.put("snap_fly_m", p.getStatistic(Statistic.FLY_ONE_CM) / 100L);
            out.put("snap_jumps", (long) p.getStatistic(Statistic.JUMP));
        } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------------ Events

    private static boolean counts(Player p) {
        GameMode g = p.getGameMode();
        return g == GameMode.SURVIVAL || g == GameMode.ADVENTURE;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (!counts(p)) return;
        UUID id = p.getUniqueId();
        add(id, "blocks_mined", 1);
        String n = e.getBlock().getType().name();
        String ore = oreKind(n);
        if (ore != null) {
            add(id, "ores_mined", 1);
            add(id, "ore_" + ore, 1);
        }
    }

    private static String oreKind(String n) {
        if (n.equals("ANCIENT_DEBRIS")) return "debris";
        if (!n.endsWith("_ORE")) return null;
        if (n.contains("COAL")) return "coal";
        if (n.contains("COPPER")) return "copper";
        if (n.contains("IRON")) return "iron";
        if (n.contains("GOLD")) return "gold";
        if (n.contains("REDSTONE")) return "redstone";
        if (n.contains("LAPIS")) return "lapis";
        if (n.contains("DIAMOND")) return "diamond";
        if (n.contains("EMERALD")) return "emerald";
        if (n.contains("QUARTZ")) return "quartz";
        return "other";
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (counts(e.getPlayer())) add(e.getPlayer().getUniqueId(), "blocks_placed", 1);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        add(e.getEntity().getUniqueId(), "deaths", 1);
        Player killer = e.getEntity().getKiller();
        if (killer != null && !killer.equals(e.getEntity())) add(killer.getUniqueId(), "kills", 1);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onMobDeath(EntityDeathEvent e) {
        if (e.getEntity() instanceof Player) return;
        Player killer = e.getEntity().getKiller();
        if (killer != null && counts(killer)) add(killer.getUniqueId(), "mob_kills", 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFish(PlayerFishEvent e) {
        if (e.getState() == PlayerFishEvent.State.CAUGHT_FISH) add(e.getPlayer().getUniqueId(), "fish_caught", 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        long dmg = Math.round(e.getFinalDamage());
        if (dmg <= 0) return;
        Entity damager = e.getDamager();
        if (damager instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof Entity sh) damager = sh;
        if (damager instanceof Player p && counts(p)) add(p.getUniqueId(), "damage_dealt", dmg);
        if (e.getEntity() instanceof Player victim && counts(victim)) add(victim.getUniqueId(), "damage_taken", dmg);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        Map<String, Long> snap = new HashMap<>();
        snapshot(p, snap);
        snap.forEach((k, v) -> setAbs(p.getUniqueId(), k, v));
    }

    public static Material iconForOre(String kind) {
        return switch (kind) {
            case "coal" -> Material.COAL;
            case "copper" -> Material.COPPER_INGOT;
            case "iron" -> Material.IRON_INGOT;
            case "gold" -> Material.GOLD_INGOT;
            case "redstone" -> Material.REDSTONE;
            case "lapis" -> Material.LAPIS_LAZULI;
            case "diamond" -> Material.DIAMOND;
            case "emerald" -> Material.EMERALD;
            case "quartz" -> Material.QUARTZ;
            case "debris" -> Material.NETHERITE_SCRAP;
            default -> Material.STONE;
        };
    }
}
