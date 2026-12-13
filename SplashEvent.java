package de.power.ext;


import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import de.power.Lang;
import de.power.Power;
import de.power.bat.gui.Menu;
import de.power.bat.utils.ItemBuilder;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.boss.BarColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.io.File;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sommer Splash: Wasser-Event. Punkte gibt es fuers Angeln, Schwimmen, Melonen/Seegurken ernten und Wassermobs jagen.
 * Dazu 3 Tagesaufgaben, Belohnungsstufen, eine Rangliste, Delfin-Gnade im Wasser und eine Bonus-Stunde (x2 Punkte).
 */
public final class SplashEvent extends GameEvent implements Listener, TabExecutor {

    private static final Set<String> TREASURE = Set.of("ENCHANTED_BOOK", "SADDLE", "NAME_TAG", "NAUTILUS_SHELL", "BOW", "FISHING_ROD");

    private final Db db;
    private YamlConfiguration cfg;
    private final Map<UUID, Integer> points = new ConcurrentHashMap<>();
    private final Set<UUID> dirty = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Integer> swimSeconds = new ConcurrentHashMap<>();
    private final Map<UUID, int[]> hourly = new ConcurrentHashMap<>();   // {Stunde, Punkte}
    private int tickCounter = 0;
    private int bonusMult = 1;
    private long bonusEnd = 0;

    public SplashEvent(Power pl, EventManager mgr, Db db) {
        super(pl, mgr, "splash");
        this.db = db;
    }

    public static String[] schema() {
        return new String[]{"CREATE TABLE IF NOT EXISTS sp_points(run INTEGER NOT NULL, uuid TEXT NOT NULL, pts INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(run,uuid))"};
    }

    @Override public String name() { return "&b&l☀ Sommer Splash"; }
    @Override public Material icon() { return Material.WATER_BUCKET; }
    @Override public String command() { return "/splash"; }
    @Override public BarColor barColor() { return BarColor.BLUE; }

    @Override
    public List<String> description() {
        return List.of("&7Angeln, schwimmen und ernten", "&7bringt &bSplash-Punkte&7!", "&7Tagesaufgaben, Belohnungen & Rangliste.");
    }

    @Override
    public String barText() {
        return "<gradient:#00c6ff:#ffe259>☀ SOMMER SPLASH ☀</gradient> &8| &7/splash" + (bonusMult > 1 ? " &8| &d&lx" + bonusMult + " Punkte!" : "");
    }

    @Override
    public void onEnable() {
        reload();
        try { bonusMult = Math.max(1, Integer.parseInt(data("bonus_mult", "1"))); bonusEnd = Long.parseLong(data("bonus_end", "0")); } catch (NumberFormatException e) { bonusMult = 1; bonusEnd = 0; }
        if (bonusEnd > 0 && System.currentTimeMillis() >= bonusEnd) { bonusMult = 1; bonusEnd = 0; }
        if (active) loadPoints();
        Bukkit.getScheduler().runTaskTimer(pl, this::flush, 20L * 30, 20L * 30);
    }

    @Override
    public void onDisable() { flush(); }

    @Override
    public void reload() {
        File f = new File(pl.getDataFolder(), "splash.yml");
        if (!f.exists()) pl.saveResource("splash.yml", false);
        cfg = YamlConfiguration.loadConfiguration(f);
    }

    @Override
    public void onStart() {
        points.clear();
        dirty.clear();
        endBonus(false);
    }

    @Override
    public void onStop() { flush(); endBonus(false); }

    private void loadPoints() {
        long run = startedAt;
        points.clear();
        db.query(c -> {
            Map<UUID, Integer> m = new HashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT uuid,pts FROM sp_points WHERE run=?")) {
                ps.setLong(1, run);
                try (ResultSet r = ps.executeQuery()) {
                    while (r.next()) { try { m.put(UUID.fromString(r.getString(1)), r.getInt(2)); } catch (IllegalArgumentException ignored) { } }
                }
            }
            return m;
        }, m -> { if (m != null) m.forEach((k, v) -> points.merge(k, v, Math::max)); });
    }

    private void flush() {
        if (dirty.isEmpty()) return;
        Map<UUID, Integer> snap = new HashMap<>();
        for (UUID id : new ArrayList<>(dirty)) { dirty.remove(id); Integer p = points.get(id); if (p != null) snap.put(id, p); }
        long run = startedAt;
        if (snap.isEmpty() || run <= 0) return;
        db.run(c -> {
            boolean auto = c.getAutoCommit();
            c.setAutoCommit(false);
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO sp_points(run,uuid,pts) VALUES(?,?,?) ON CONFLICT(run,uuid) DO UPDATE SET pts=excluded.pts")) {
                for (Map.Entry<UUID, Integer> e : snap.entrySet()) {
                    ps.setLong(1, run); ps.setString(2, e.getKey().toString()); ps.setInt(3, e.getValue());
                    ps.addBatch();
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

    // ------------------------------------------------------------------ Punkte

    public int points(UUID id) { return points.getOrDefault(id, 0); }

    private void addPoints(Player p, int base, String what) {
        if (!active || base <= 0) return;
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return;
        int amount = base * bonusMult;
        UUID id = p.getUniqueId();
        int before = points.getOrDefault(id, 0);
        int now = before + amount;
        points.put(id, now);
        dirty.add(id);
        p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(Fmt.color("&b+" + amount + " Splash-Punkte &8(&7" + Lang.tr(p, what) + "&8)")));
        for (ConfigurationSection t : tiers()) {
            int need = t.getInt("points");
            if (before < need && now >= need) {
                p.sendMessage(Lang.tr(p, "§8[§bSplash§8] §7Neue Belohnung freigeschaltet: §b" + need + " Punkte§7! §f/splash"));
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.4f);
            }
        }
    }

    private List<ConfigurationSection> tiers() {
        List<ConfigurationSection> out = new ArrayList<>();
        List<Map<?, ?>> raw = cfg.getMapList("tiers");
        for (Map<?, ?> m : raw) {
            YamlConfiguration y = new YamlConfiguration();
            for (Map.Entry<?, ?> e : m.entrySet()) y.set(String.valueOf(e.getKey()), e.getValue());
            out.add(y);
        }
        out.sort(Comparator.comparingInt(s -> s.getInt("points")));
        return out;
    }

    // ------------------------------------------------------------------ Tagesaufgaben

    private record Quest(String id, String name, String type, int target, int bonus) { }

    private List<Quest> todaysQuests() {
        List<Quest> pool = new ArrayList<>();
        for (Map<?, ?> m : cfg.getMapList("quests")) {
            try {
                pool.add(new Quest(String.valueOf(m.get("id")), String.valueOf(m.get("name")), String.valueOf(m.get("type")).toUpperCase(Locale.ROOT),
                        Integer.parseInt(String.valueOf(m.get("target"))), Integer.parseInt(String.valueOf(m.get("bonus")))));
            } catch (Exception ignored) { }
        }
        if (pool.size() <= 3) return pool;
        LocalDate today = LocalDate.now(ZoneId.systemDefault());
        Collections.shuffle(pool, new Random(today.toEpochDay() * 31L + startedAt));
        return new ArrayList<>(pool.subList(0, 3));
    }

    private String qKey(Quest q, String what) {
        return "splash.q." + startedAt + "." + LocalDate.now(ZoneId.systemDefault()) + "." + q.id() + "." + what;
    }

    private void progress(Player p, String type, int amount) {
        if (!active) return;
        for (Quest q : todaysQuests()) {
            if (!q.type().equals(type)) continue;
            int cur = pl.store().getInt(p.getUniqueId(), qKey(q, "p"), 0);
            if (cur >= q.target()) continue;
            cur = Math.min(q.target(), cur + amount);
            pl.store().setInt(p.getUniqueId(), qKey(q, "p"), cur);
            if (cur >= q.target()) {
                p.sendMessage(Lang.tr(p, "§8[§bSplash§8] §aTagesaufgabe geschafft: §f" + q.name() + "§a! §7Hol dir den Bonus in §f/splash"));
                p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
            }
        }
    }

    // ------------------------------------------------------------------ Aktionen

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFish(PlayerFishEvent e) {
        if (!active || e.getState() != PlayerFishEvent.State.CAUGHT_FISH || !(e.getCaught() instanceof org.bukkit.entity.Item item)) return;
        Player p = e.getPlayer();
        boolean treasure = TREASURE.contains(item.getItemStack().getType().name());
        addPoints(p, treasure ? cfg.getInt("points.fish-treasure", 25) : cfg.getInt("points.fish", 5), treasure ? "Schatz geangelt" : "Fisch gefangen");
        progress(p, "FISH", 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (!active) return;
        Material m = e.getBlock().getType();
        int pts = cfg.getInt("points.break." + m.name(), 0);
        if (m == Material.SWEET_BERRY_BUSH && e.getBlock().getBlockData() instanceof org.bukkit.block.data.Ageable ag && ag.getAge() < ag.getMaximumAge()) return;
        if (pts <= 0) return;
        addPoints(e.getPlayer(), pts, "Ernte");
        if (m == Material.MELON) progress(e.getPlayer(), "MELON", 1);
        if (m == Material.SEA_PICKLE) progress(e.getPlayer(), "SEA_PICKLE", 1);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKill(EntityDeathEvent e) {
        if (!active) return;
        Player p = e.getEntity().getKiller();
        if (p == null) return;
        int pts = cfg.getInt("points.kill." + e.getEntityType().name(), 0);
        if (pts <= 0) return;
        addPoints(p, pts, "Meeresjagd");
        progress(p, "WATER_MOB", 1);
    }

    @Override
    public void onTick() {
        tickCounter++;
        if (bonusEnd > 0 && System.currentTimeMillis() >= bonusEnd) endBonus(true);
        boolean buff = cfg.getBoolean("water-buff", true);
        int hour = (int) (System.currentTimeMillis() / 3_600_000L);
        for (Player p : Bukkit.getOnlinePlayers()) {
            boolean inWater = p.isInWater() && p.getGameMode() != GameMode.SPECTATOR;
            if (!inWater) continue;
            if (buff) p.addPotionEffect(new PotionEffect(PotionEffectType.DOLPHINS_GRACE, 80, 0, true, false, true));
            if (tickCounter % 5 == 0) p.getWorld().spawnParticle(Particle.SPLASH, p.getLocation().add(0, 1, 0), 6, .4, .4, .4, 0.05);
            if (!p.isSwimming() && !p.getLocation().getBlock().isLiquid()) continue;
            int s = swimSeconds.merge(p.getUniqueId(), 1, Integer::sum);
            if (s >= 30) {
                swimSeconds.put(p.getUniqueId(), 0);
                int[] h = hourly.computeIfAbsent(p.getUniqueId(), k -> new int[]{hour, 0});
                if (h[0] != hour) { h[0] = hour; h[1] = 0; }
                int per = cfg.getInt("points.swim-per-30s", 2);
                if (h[1] + per <= cfg.getInt("points.swim-hourly-cap", 120)) {
                    h[1] += per;
                    addPoints(p, per, "Schwimmen");
                }
                progress(p, "SWIM", 1);
            }
        }
    }

    private void startBonus(int mult, long ms) {
        bonusMult = mult;
        bonusEnd = System.currentTimeMillis() + ms;
        setData("bonus_mult", String.valueOf(mult));
        setData("bonus_end", String.valueOf(bonusEnd));
        for (Player p : Bukkit.getOnlinePlayers())
            p.sendMessage(Lang.tr(p, "§8[§bSplash§8] §d§lSplash-Stunde! §7Alle Punkte zählen jetzt §dx" + mult + " §8(" + Fmt.duration(ms) + ")"));
    }

    private void endBonus(boolean announce) {
        boolean was = bonusMult > 1;
        bonusMult = 1;
        bonusEnd = 0;
        setData("bonus_mult", "1");
        setData("bonus_end", "0");
        if (announce && was) for (Player p : Bukkit.getOnlinePlayers()) p.sendMessage(Lang.tr(p, "§8[§bSplash§8] §7Die Splash-Stunde ist vorbei."));
    }

    @Override
    public void extras(List<EventsMenu.Extra> list, Player viewer) {
        long[] durs = {1_800_000L, 3_600_000L};
        for (long d : durs) {
            list.add(new EventsMenu.Extra(new ItemBuilder(Material.HEART_OF_THE_SEA).name("&b&lSplash-Stunde x2")
                    .lore("&7Doppelte Punkte für " + Fmt.duration(d), "&8(nur wenn das Event läuft)").build(), c -> {
                if (!active) { viewer.sendMessage("§cDas Event läuft nicht."); return; }
                startBonus(2, d);
                Bukkit.getScheduler().runTask(pl, () -> new EventsMenu(pl, mgr, viewer, this).open());
            }));
        }
        list.add(new EventsMenu.Extra(new ItemBuilder(Material.GLASS_BOTTLE).name("&c&lSplash-Stunde beenden").build(), c -> {
            endBonus(true);
            Bukkit.getScheduler().runTask(pl, () -> new EventsMenu(pl, mgr, viewer, this).open());
        }));
        list.add(new EventsMenu.Extra(new ItemBuilder(Material.WRITABLE_BOOK).name("&e&lEinstellungen")
                .lore("&7Punkte, Stufen und Aufgaben stehen in", "&fplugins/Power/splash.yml", "&7Nach dem Ändern: &f/power reload").build(), c -> { }));
    }

    // ------------------------------------------------------------------ Menue

    @Override
    public void openMenu(Player p) {
        if (!active) { p.sendMessage(Lang.tr(p, "§8[§bSplash§8] §7Sommer Splash ist gerade nicht aktiv.")); return; }
        new SplashMenu(pl, p, this).open();
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!(s instanceof Player p)) { s.sendMessage("Nur im Spiel nutzbar."); return true; }
        openMenu(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) { return List.of(); }

    private List<Map.Entry<UUID, Integer>> ranking() {
        List<Map.Entry<UUID, Integer>> list = new ArrayList<>(points.entrySet());
        list.removeIf(e -> e.getValue() <= 0);
        list.sort((x, y) -> y.getValue() - x.getValue());
        return list;
    }

    private static final class SplashMenu extends Menu {
        private final SplashEvent ev;

        SplashMenu(Power plugin, Player viewer, SplashEvent ev) {
            super(plugin, viewer);
            this.ev = ev;
        }

        @Override protected String title() { return "&8☀ &bSommer Splash"; }
        @Override protected int rows() { return 6; }

        @Override
        protected void build() {
            decorate();
            UUID id = viewer.getUniqueId();
            int pts = ev.points(id);
            List<Map.Entry<UUID, Integer>> rank = ev.ranking();
            int place = 0;
            for (int i = 0; i < rank.size(); i++) if (rank.get(i).getKey().equals(id)) { place = i + 1; break; }
            set(4, new ItemBuilder(Material.HEART_OF_THE_SEA).name("&b&lDeine Splash-Punkte").glow(true)
                    .lore("&7Punkte: &b" + pts, place > 0 ? "&7Platz: &e#" + place : "&7Platz: &8-",
                            ev.bonusMult > 1 ? "&d&lSplash-Stunde x" + ev.bonusMult + " &7(noch " + Fmt.duration(Math.max(0, ev.bonusEnd - System.currentTimeMillis())) + ")" : "&8Tipp: Angeln, Schwimmen, Melonen ernten!",
                            ev.endAt > 0 ? "&7Event endet in: &f" + Fmt.duration(ev.remaining()) : "&7Das Event läuft unbegrenzt").build());

            // Belohnungsstufen (Reihe 2)
            List<ConfigurationSection> tiers = ev.tiers();
            for (int i = 0; i < Math.min(7, tiers.size()); i++) {
                ConfigurationSection t = tiers.get(i);
                int need = t.getInt("points");
                String key = "splash.t." + ev.startedAt + "." + need;
                boolean claimed = plugin.store().getInt(id, key, 0) == 1;
                boolean avail = pts >= need && !claimed;
                List<String> lore = new ArrayList<>();
                lore.add("&7Benötigt: &b" + need + " Punkte");
                for (String r : Rewards.describe(plugin, t.getStringList("rewards"))) lore.add(" &8» " + r);
                lore.add(claimed ? "&7Bereits abgeholt." : avail ? "&aKlicke zum Abholen!" : "&cNoch " + (need - pts) + " Punkte.");
                set(10 + i, new ItemBuilder(claimed ? Material.LIME_STAINED_GLASS_PANE : avail ? Material.CHEST : Material.PRISMARINE_SHARD)
                        .name("&b&lStufe " + (i + 1)).glow(avail).lore(lore).build(), e -> {
                    if (!avail || plugin.store().getInt(id, key, 0) == 1) return;
                    plugin.store().setInt(id, key, 1);
                    List<String> given = Rewards.give(plugin, viewer, t.getStringList("rewards"));
                    viewer.playSound(viewer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.3f);
                    viewer.sendMessage(Lang.tr(viewer, "§8[§bSplash§8] §7Belohnung erhalten:"));
                    for (String g : given) viewer.sendMessage("   §8» " + g);
                    refresh();
                });
            }

            // Tagesaufgaben (Reihe 3)
            List<Quest> quests = ev.todaysQuests();
            for (int i = 0; i < quests.size(); i++) {
                Quest q = quests.get(i);
                int cur = plugin.store().getInt(id, ev.qKey(q, "p"), 0);
                boolean done = cur >= q.target();
                boolean claimed = plugin.store().getInt(id, ev.qKey(q, "c"), 0) == 1;
                List<String> lore = new ArrayList<>();
                lore.add("&7Fortschritt: &f" + cur + "&8/&f" + q.target());
                lore.add("&7Bonus: &b+" + q.bonus() + " Punkte");
                lore.add(claimed ? "&7Bonus abgeholt." : done ? "&aKlicke für den Bonus!" : "&7Noch nicht geschafft.");
                set(20 + i * 2, new ItemBuilder(claimed ? Material.LIME_DYE : done ? Material.EMERALD : Material.MAP).name("&e&lTagesaufgabe: &f" + q.name()).glow(done && !claimed).lore(lore).build(), e -> {
                    if (!done || plugin.store().getInt(id, ev.qKey(q, "c"), 0) == 1) return;
                    plugin.store().setInt(id, ev.qKey(q, "c"), 1);
                    ev.addPoints(viewer, q.bonus(), "Tagesaufgabe");
                    refresh();
                });
            }

            // Rangliste (Reihe 4-5)
            int[] slots = {37, 38, 39, 40, 41};
            for (int i = 0; i < Math.min(5, rank.size()); i++) {
                org.bukkit.OfflinePlayer op = Bukkit.getOfflinePlayer(rank.get(i).getKey());
                set(slots[i], new ItemBuilder(Material.PLAYER_HEAD).head(op).name("&e#" + (i + 1) + " &f" + (op.getName() == null ? "?" : op.getName()))
                        .lore("&7Punkte: &b" + rank.get(i).getValue()).build());
            }
            if (rank.isEmpty()) set(39, new ItemBuilder(Material.BARRIER).name("&7Noch keine Punkte vergeben").build());
            set(36, new ItemBuilder(Material.GOLDEN_HELMET).name("&6&lTop 5").lore("&7Die besten Splasher.").build());
            set(49, new ItemBuilder(Material.BARRIER).name("&c&lSchließen").build(), e -> viewer.closeInventory());
        }
    }
}
