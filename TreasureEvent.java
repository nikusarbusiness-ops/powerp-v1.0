package de.power.ext;


import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import de.power.Lang;
import de.power.Power;
import de.power.bat.gui.Menu;
import de.power.bat.utils.ItemBuilder;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.boss.BarColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * Treasure Hunt - aus dem eigenstaendigen Plugin ins Power-Plugin uebernommen und erweitert:
 * Event-Panel (Start/Stop/Zeitplan), Belohnungen direkt ueber Power-Eco/Keys, Rechtsklick-Ticket,
 * Top-Liste, Treasure Hour per Knopfdruck, Import der alten Datenbank, alles ueber die gemeinsame SQLite-DB.
 */
public final class TreasureEvent extends GameEvent implements Listener, TabExecutor {

    private enum Reward { MONEY, TOOL, SPAWNER, TICKET }

    private static final Set<String> COLS = Set.of("ores", "coal", "iron", "gold", "diamond", "emerald", "redstone", "lapis", "copper", "nether",
            "money_count", "money_total", "tools", "spawners", "tickets_found", "tickets_redeemed", "daily_claims");

    private final Db db;
    private YamlConfiguration cfg;
    private final Set<Material> ores = EnumSet.noneOf(Material.class);
    private final Set<String> placed = ConcurrentHashMap.newKeySet();
    private final NamespacedKey ticketKey;
    private final Random random = new Random();
    private int multiplier = 1;
    private long hourEnd = 0;

    public TreasureEvent(Power pl, EventManager mgr, Db db) {
        super(pl, mgr, "treasure");
        this.db = db;
        this.ticketKey = new NamespacedKey(pl, "power_ticket");
    }

    public static String[] schema() {
        return new String[]{
                "CREATE TABLE IF NOT EXISTS th_players(uuid TEXT PRIMARY KEY, ores INTEGER DEFAULT 0, coal INTEGER DEFAULT 0, iron INTEGER DEFAULT 0, gold INTEGER DEFAULT 0, diamond INTEGER DEFAULT 0, emerald INTEGER DEFAULT 0, "
                        + "redstone INTEGER DEFAULT 0, lapis INTEGER DEFAULT 0, copper INTEGER DEFAULT 0, nether INTEGER DEFAULT 0, money_count INTEGER DEFAULT 0, money_total INTEGER DEFAULT 0, tools INTEGER DEFAULT 0, "
                        + "spawners INTEGER DEFAULT 0, tickets_found INTEGER DEFAULT 0, tickets_redeemed INTEGER DEFAULT 0, daily_claims INTEGER DEFAULT 0, rarest TEXT DEFAULT 'NONE', last_found TEXT DEFAULT 'NONE', "
                        + "rank_until INTEGER DEFAULT 0, ticket_redeemed INTEGER DEFAULT 0, ticket_start INTEGER DEFAULT 0)",
                "CREATE TABLE IF NOT EXISTS th_placed(world TEXT, x INTEGER, y INTEGER, z INTEGER, PRIMARY KEY(world,x,y,z))",
                "CREATE TABLE IF NOT EXISTS th_claims(uuid TEXT, day INTEGER, PRIMARY KEY(uuid,day))"
        };
    }

    // ------------------------------------------------------------------ GameEvent

    @Override public String name() { return "&6&l✦ Treasure Hunt"; }
    @Override public Material icon() { return Material.DIAMOND_PICKAXE; }
    @Override public String command() { return "/treasure"; }
    @Override public BarColor barColor() { return multiplier > 1 ? BarColor.PURPLE : BarColor.YELLOW; }

    @Override
    public List<String> description() {
        return List.of("&7Baue Erze ab und finde Geld,", "&7PowerTools, Spawner und das", "&6&lPOWER TICKET&7!");
    }

    @Override
    public String barText() {
        String t = multiplier > 1 ? cfg.getString("bossbar.hour", "&6✦ TREASURE HOUR x%multiplier% ✦") : cfg.getString("bossbar.normal", "&6✦ TREASURE HUNT ✦");
        return t.replace("%multiplier%", String.valueOf(multiplier));
    }

    @Override
    public void onEnable() {
        reload();
        multiplier = Math.max(1, parseInt(data("hour_mult", "1")));
        try { hourEnd = Long.parseLong(data("hour_end", "0")); } catch (NumberFormatException e) { hourEnd = 0; }
        if (hourEnd > 0 && System.currentTimeMillis() >= hourEnd) { hourEnd = 0; multiplier = 1; }
        try {
            importOldDatabase();
            db.queryNow(c -> {
                try (PreparedStatement ps = c.prepareStatement("SELECT world,x,y,z FROM th_placed"); ResultSet r = ps.executeQuery()) {
                    while (r.next()) placed.add(r.getString(1) + ";" + r.getInt(2) + ";" + r.getInt(3) + ";" + r.getInt(4));
                }
                return null;
            });
        } catch (Exception e) {
            pl.getLogger().warning("TreasureHunt: Daten konnten nicht geladen werden: " + e.getMessage());
        }
    }

    private static int parseInt(String s) { try { return Integer.parseInt(s); } catch (NumberFormatException e) { return 1; } }

    @Override
    public void reload() {
        File f = new File(pl.getDataFolder(), "treasurehunt.yml");
        if (!f.exists()) pl.saveResource("treasurehunt.yml", false);
        cfg = YamlConfiguration.loadConfiguration(f);
        ores.clear();
        for (String s : cfg.getStringList("ores")) {
            Material m = Material.matchMaterial(s);
            if (m != null) ores.add(m);
            else pl.getLogger().warning("treasurehunt.yml: unbekanntes Erz " + s);
        }
    }

    /** Uebernimmt Daten des alten TreasureHunt-Plugins (plugins/TreasureHunt/treasurehunt.db), falls vorhanden und noch nichts importiert wurde. */
    private void importOldDatabase() throws Exception {
        File old = new File(pl.getDataFolder().getParentFile(), "TreasureHunt/treasurehunt.db");
        if (!old.exists()) return;
        db.queryNow(c -> {
            try (java.sql.Statement st = c.createStatement(); ResultSet r = st.executeQuery("SELECT COUNT(*) FROM th_players")) {
                if (r.next() && r.getInt(1) > 0) return null;
            }
            try (java.sql.Statement st = c.createStatement()) {
                st.execute("ATTACH DATABASE '" + old.getAbsolutePath().replace("'", "''") + "' AS oldth");
                try {
                    st.execute("INSERT OR IGNORE INTO th_players SELECT * FROM oldth.players");
                    st.execute("INSERT OR IGNORE INTO th_placed SELECT * FROM oldth.placed_blocks");
                    st.execute("INSERT OR IGNORE INTO th_claims SELECT * FROM oldth.claims");
                    pl.getLogger().info("TreasureHunt: Daten aus dem alten Plugin wurden übernommen.");
                } finally {
                    st.execute("DETACH DATABASE oldth");
                }
            } catch (Exception e) {
                pl.getLogger().warning("TreasureHunt: Import der alten Datenbank fehlgeschlagen: " + e.getMessage());
            }
            return null;
        });
    }

    @Override
    public void onStop() { endHour(false); }

    @Override
    public void onTick() {
        if (hourEnd > 0 && System.currentTimeMillis() >= hourEnd) endHour(true);
    }

    private void startHour(int mult, long ms) {
        multiplier = mult;
        hourEnd = System.currentTimeMillis() + ms;
        setData("hour_mult", String.valueOf(mult));
        setData("hour_end", String.valueOf(hourEnd));
        for (Player p : Bukkit.getOnlinePlayers())
            p.sendMessage(Lang.tr(p, "§8[§6Treasure§8] §6✦ TREASURE HOUR x" + mult + " §7ist aktiv! §7Deine Fundchancen sind jetzt vervielfacht! §8(" + Fmt.duration(ms) + ")"));
    }

    private void endHour(boolean announce) {
        boolean was = multiplier > 1;
        multiplier = 1;
        hourEnd = 0;
        setData("hour_mult", "1");
        setData("hour_end", "0");
        if (announce && was) for (Player p : Bukkit.getOnlinePlayers()) p.sendMessage(Lang.tr(p, "§8[§6Treasure§8] §7Die Treasure Hour ist vorbei."));
    }

    @Override
    public void extras(List<EventsMenu.Extra> list, Player viewer) {
        long[] durs = {1_800_000L, 3_600_000L, 3_600_000L};
        int[] mults = {2, 2, 3};
        String[] labels = {"x2 für 30 Minuten", "x2 für 1 Stunde", "x3 für 1 Stunde"};
        for (int i = 0; i < 3; i++) {
            int m = mults[i];
            long d = durs[i];
            list.add(new EventsMenu.Extra(new ItemBuilder(Material.EXPERIENCE_BOTTLE).name("&d&lTreasure Hour")
                    .lore("&7Startet eine Hour: &f" + labels[i], "&7Vervielfacht die Fundchancen.", "&8(nur wenn das Event läuft)").build(), c -> {
                if (!active) { viewer.sendMessage("§cDas Event läuft nicht."); return; }
                startHour(m, d);
                Bukkit.getScheduler().runTask(pl, () -> new EventsMenu(pl, mgr, viewer, this).open());
            }));
        }
        list.add(new EventsMenu.Extra(new ItemBuilder(Material.GLASS_BOTTLE).name("&c&lHour beenden")
                .lore("&7Aktuell: &f" + (multiplier > 1 ? "x" + multiplier : "keine")).build(), c -> {
            endHour(true);
            Bukkit.getScheduler().runTask(pl, () -> new EventsMenu(pl, mgr, viewer, this).open());
        }));
    }

    // ------------------------------------------------------------------ Datenbank

    private void addCounters(UUID id, Map<String, Long> deltas) {
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT OR IGNORE INTO th_players(uuid) VALUES(?)")) {
                ps.setString(1, id.toString());
                ps.executeUpdate();
            }
            StringBuilder sb = new StringBuilder();
            List<Long> vals = new ArrayList<>();
            for (Map.Entry<String, Long> e : deltas.entrySet()) {
                if (!COLS.contains(e.getKey())) continue;
                if (sb.length() > 0) sb.append(',');
                sb.append(e.getKey()).append('=').append(e.getKey()).append("+?");
                vals.add(e.getValue());
            }
            if (vals.isEmpty()) return;
            try (PreparedStatement ps = c.prepareStatement("UPDATE th_players SET " + sb + " WHERE uuid=?")) {
                int i = 1;
                for (long v : vals) ps.setLong(i++, v);
                ps.setString(i, id.toString());
                ps.executeUpdate();
            }
        });
    }

    private void setLast(UUID id, String val) {
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT OR IGNORE INTO th_players(uuid) VALUES(?)")) {
                ps.setString(1, id.toString());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE th_players SET last_found=?, rarest=CASE WHEN ?='POWER_TICKET' THEN 'POWER_TICKET' WHEN rarest='NONE' THEN ? ELSE rarest END WHERE uuid=?")) {
                ps.setString(1, val); ps.setString(2, val); ps.setString(3, val); ps.setString(4, id.toString());
                ps.executeUpdate();
            }
        });
    }

    private record Top(String name, long ores, long money) { }

    private record Data(long[] s, String last, String rarest, long rankUntil, long ticketStart, Set<Integer> claims, List<Top> top) { }

    private void load(UUID id, Consumer<Data> cb) {
        db.query(c -> {
            long[] a = new long[18];
            String last = "NONE", rarest = "NONE";
            long start = 0;
            try (PreparedStatement ps = c.prepareStatement("SELECT ores,coal,iron,gold,diamond,emerald,redstone,lapis,copper,nether,money_count,money_total,tools,spawners,tickets_found,tickets_redeemed,daily_claims,rank_until,last_found,rarest,ticket_start FROM th_players WHERE uuid=?")) {
                ps.setString(1, id.toString());
                try (ResultSet r = ps.executeQuery()) {
                    if (r.next()) {
                        for (int i = 0; i < 18; i++) a[i] = r.getLong(i + 1);
                        last = r.getString(19); rarest = r.getString(20); start = r.getLong(21);
                    }
                }
            }
            Set<Integer> claims = new HashSet<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT day FROM th_claims WHERE uuid=?")) {
                ps.setString(1, id.toString());
                try (ResultSet r = ps.executeQuery()) { while (r.next()) claims.add(r.getInt(1)); }
            }
            List<Top> top = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT uuid,ores,money_total FROM th_players WHERE ores>0 ORDER BY ores DESC LIMIT 10"); ResultSet r = ps.executeQuery()) {
                while (r.next()) {
                    String n;
                    try { n = Bukkit.getOfflinePlayer(UUID.fromString(r.getString(1))).getName(); } catch (Exception e) { n = null; }
                    top.add(new Top(n == null ? "?" : n, r.getLong(2), r.getLong(3)));
                }
            }
            return new Data(a, last, rarest, a[17], start, claims, top);
        }, d -> cb.accept(d == null ? new Data(new long[18], "NONE", "NONE", 0, 0, new HashSet<>(), new ArrayList<>()) : d));
    }

    // ------------------------------------------------------------------ Erze & Belohnungen

    private static String posKey(Block b) { return b.getWorld().getName() + ";" + b.getX() + ";" + b.getY() + ";" + b.getZ(); }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!cfg.getBoolean("prevent-placed-ore-farming", true) || !ores.contains(e.getBlockPlaced().getType())) return;
        Block b = e.getBlockPlaced();
        if (!placed.add(posKey(b))) return;
        String w = b.getWorld().getName();
        int x = b.getX(), y = b.getY(), z = b.getZ();
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT OR IGNORE INTO th_placed(world,x,y,z) VALUES(?,?,?,?)")) {
                ps.setString(1, w); ps.setInt(2, x); ps.setInt(3, y); ps.setInt(4, z);
                ps.executeUpdate();
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (!ores.contains(b.getType())) return;
        if (placed.remove(posKey(b))) {
            String w = b.getWorld().getName();
            int x = b.getX(), y = b.getY(), z = b.getZ();
            db.run(c -> {
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM th_placed WHERE world=? AND x=? AND y=? AND z=?")) {
                    ps.setString(1, w); ps.setInt(2, x); ps.setInt(3, y); ps.setInt(4, z);
                    ps.executeUpdate();
                }
            });
            return;   // selbst platziert: zaehlt nicht
        }
        if (!active) return;
        Player p = e.getPlayer();
        if (cfg.getBoolean("ignore-creative", true) && p.getGameMode() == GameMode.CREATIVE) return;
        Map<String, Long> d = new HashMap<>();
        d.put("ores", 1L);
        String n = b.getType().name();
        String col = n.equals("ANCIENT_DEBRIS") || n.startsWith("NETHER_") ? "nether" : n.contains("COAL") ? "coal" : n.contains("COPPER") ? "copper" : n.contains("IRON") ? "iron"
                : n.contains("GOLD") ? "gold" : n.contains("DIAMOND") ? "diamond" : n.contains("EMERALD") ? "emerald" : n.contains("REDSTONE") ? "redstone" : n.contains("LAPIS") ? "lapis" : null;
        if (col != null) d.put(col, 1L);
        addCounters(p.getUniqueId(), d);
        Reward r = roll();
        if (r != null) give(p, r);
    }

    private Reward roll() {
        Reward[] values = Reward.values();
        String[] keys = {"money", "powertool", "spawner", "ticket"};
        double[] prob = new double[values.length];
        List<Reward> guaranteed = new ArrayList<>();
        for (int i = 0; i < values.length; i++) {
            int denom = cfg.getInt("chances." + keys[i], 0);
            if (denom <= 0) continue;
            if (denom == 1) guaranteed.add(values[i]);
            else prob[i] = Math.min(1.0, (double) multiplier / denom);
        }
        if (!guaranteed.isEmpty()) return guaranteed.get(random.nextInt(guaranteed.size()));
        double total = Arrays.stream(prob).sum();
        if (total <= 0) return null;
        if (total > 1.0) { for (int i = 0; i < prob.length; i++) prob[i] /= total; }
        double roll = random.nextDouble(), edge = 0;
        for (int i = 0; i < prob.length; i++) { edge += prob[i]; if (roll < edge) return values[i]; }
        return null;
    }

    private void give(Player p, Reward reward) {
        UUID id = p.getUniqueId();
        switch (reward) {
            case MONEY -> {
                int min = cfg.getInt("money.min", 1000), max = cfg.getInt("money.max", 50000);
                int amount = ThreadLocalRandom.current().nextInt(Math.min(min, max), Math.max(min, max) + 1);
                if (cfg.getBoolean("money.use-eco", true)) pl.eco().deposit(id, amount);
                else if (!dispatch(cfg.getString("money.command"), p, "amount", String.valueOf(amount))) return;
                addCounters(id, Map.of("money_count", 1L, "money_total", (long) amount));
                animate(p, "money", "GELD GEFUNDEN!", "+" + amount + "$ gefunden!");
                setLast(id, "MONEY");
            }
            case TOOL -> {
                List<String> list = cfg.getStringList("powertools.items");
                if (list.isEmpty()) return;
                String tool = list.get(random.nextInt(list.size()));
                if (!dispatch(cfg.getString("powertools.command"), p, "tool", tool)) return;
                addCounters(id, Map.of("tools", 1L));
                animate(p, "powertool", "POWERTOOL GEFUNDEN!", "Du hast ein PowerTool gefunden: " + tool);
                setLast(id, "POWERTOOL");
            }
            case SPAWNER -> {
                List<String> list = cfg.getStringList("spawners.types");
                if (list.isEmpty()) return;
                String type = list.get(random.nextInt(list.size()));
                if (!dispatch(cfg.getString("spawners.command"), p, "type", type)) return;
                addCounters(id, Map.of("spawners", 1L));
                animate(p, "spawner", "EPISCHER FUND!", "Du hast einen " + type + "-Spawner gefunden!");
                setLast(id, "SPAWNER");
            }
            case TICKET -> {
                ItemStack item = createTicket();
                if (!p.getInventory().addItem(item).isEmpty()) p.getWorld().dropItemNaturally(p.getLocation(), item);
                addCounters(id, Map.of("tickets_found", 1L));
                animate(p, "ticket", "✦ LEGENDÄRER FUND! ✦", "Du hast ein POWER TICKET gefunden!");
                if (cfg.getBoolean("broadcast-legendary", true)) {
                    for (Player o : Bukkit.getOnlinePlayers())
                        o.sendMessage(Lang.tr(o, Fmt.color("&6✦ LEGENDÄRER FUND! &e" + p.getName() + " &6hat ein POWER TICKET gefunden!")));
                }
                setLast(id, "POWER_TICKET");
            }
        }
    }

    private boolean dispatch(String template, Player p, String key, String value) {
        if (template == null || template.isBlank()) {
            pl.getLogger().warning("TreasureHunt: Belohnungs-Befehl ist leer.");
            p.sendMessage(Lang.tr(p, "§cDie Belohnung konnte nicht ausgegeben werden. Bitte informiere das Team."));
            return false;
        }
        String cmd = template.replace("%player%", p.getName()).replace("%player_name%", p.getName()).replace("%" + key + "%", value)
                .replace("%group%", cfg.getString("ticket.rank-group", "power")).trim();
        if (cmd.startsWith("/")) cmd = cmd.substring(1);
        boolean ok = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
        if (!ok) {
            pl.getLogger().warning("TreasureHunt: Befehl fehlgeschlagen: /" + cmd);
            p.sendMessage(Lang.tr(p, "§cDie Belohnung konnte nicht ausgegeben werden. Prüfe den Konsolen-Fehler."));
        }
        return ok;
    }

    private void animate(Player p, String section, String title, String subtitle) {
        try { p.playSound(p.getLocation(), Sound.valueOf(cfg.getString("animations." + section + ".sound", "ENTITY_PLAYER_LEVELUP")), 1.2f, 1f); } catch (Exception ignored) { }
        try {
            p.getWorld().spawnParticle(Particle.valueOf(cfg.getString("animations." + section + ".particles", "HAPPY_VILLAGER")), p.getLocation().add(0, 1, 0),
                    section.equals("ticket") ? 100 : 35, .7, .8, .7, .1);
        } catch (Exception ignored) { }
        p.sendTitle(Fmt.color("&6&l" + Lang.tr(p, title)), Fmt.color("&e" + Lang.tr(p, subtitle)), 5, section.equals("money") ? 35 : 65, 15);
        p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(Fmt.color("&6" + Lang.tr(p, subtitle))));
    }

    // ------------------------------------------------------------------ Ticket

    private ItemStack createTicket() {
        Material mat = Material.matchMaterial(cfg.getString("ticket.material", "NETHER_STAR"));
        if (mat == null || !mat.isItem()) mat = Material.NETHER_STAR;
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(Fmt.color(cfg.getString("ticket.name", "&6&lPOWER TICKET")));
        List<String> lore = new ArrayList<>();
        for (String s : cfg.getStringList("ticket.lore")) lore.add(Fmt.color(s));
        meta.setLore(lore);
        meta.getPersistentDataContainer().set(ticketKey, PersistentDataType.STRING, UUID.randomUUID().toString());
        it.setItemMeta(meta);
        return it;
    }

    private boolean isTicket(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(ticketKey, PersistentDataType.STRING);
    }

    private int ticketCount(Player p) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents()) if (isTicket(it)) n += it.getAmount();
        return n;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onTicketUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (!isTicket(e.getItem())) return;
        e.setCancelled(true);
        e.setUseItemInHand(Event.Result.DENY);
        openMenu(e.getPlayer(), Mode.TICKET);
    }

    private void redeem(Player p) {
        load(p.getUniqueId(), d -> {
            if (d.rankUntil() > System.currentTimeMillis()) { p.sendMessage(Lang.tr(p, "§cDein Power-Rang läuft noch. Löse das Ticket danach ein.")); return; }
            ItemStack found = null;
            for (ItemStack it : p.getInventory().getContents()) if (isTicket(it)) { found = it; break; }
            if (found == null) { p.sendMessage(Lang.tr(p, "§cDu hast kein Power Ticket.")); return; }
            found.setAmount(found.getAmount() - 1);
            String cmd = cfg.getString("ticket.rank-command", "lp user %player% parent addtemp %group% 30d")
                    .replace("%player%", p.getName()).replace("%group%", cfg.getString("ticket.rank-group", "power")).trim();
            if (cmd.startsWith("/")) cmd = cmd.substring(1);
            if (!Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd)) {
                found.setAmount(found.getAmount() + 1);
                p.sendMessage(Lang.tr(p, "§cLuckPerms-Befehl fehlgeschlagen. Das Ticket wurde zurückgegeben."));
                return;
            }
            long now = System.currentTimeMillis();
            long until = now + 30L * 86_400_000L;
            db.run(c -> {
                try (PreparedStatement ps = c.prepareStatement("UPDATE th_players SET tickets_redeemed=tickets_redeemed+1, ticket_redeemed=1, rank_until=?, ticket_start=? WHERE uuid=?")) {
                    ps.setLong(1, until); ps.setLong(2, now); ps.setString(3, p.getUniqueId().toString());
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM th_claims WHERE uuid=?")) {
                    ps.setString(1, p.getUniqueId().toString());
                    ps.executeUpdate();
                }
            });
            p.sendMessage(Lang.tr(p, "§aPower Ticket eingelöst! 30 Tage Power-Rang freigeschaltet."));
            Bukkit.getScheduler().runTaskLater(pl, () -> openMenu(p, Mode.TICKET), 10L);
        });
    }

    private void claimDaily(Player p, int day) {
        UUID id = p.getUniqueId();
        db.query(c -> {
            long until = 0, start = 0;
            try (PreparedStatement ps = c.prepareStatement("SELECT rank_until,ticket_start FROM th_players WHERE uuid=?")) {
                ps.setString(1, id.toString());
                try (ResultSet r = ps.executeQuery()) { if (r.next()) { until = r.getLong(1); start = r.getLong(2); } }
            }
            long now = System.currentTimeMillis();
            if (until <= now || start <= 0) return 0;                                   // kein aktiver Rang
            int current = (int) Math.min(30, (now - start) / 86_400_000L + 1);
            if (day < 1 || day > current) return 2;                                      // noch nicht freigeschaltet
            try (PreparedStatement ps = c.prepareStatement("INSERT OR IGNORE INTO th_claims(uuid,day) VALUES(?,?)")) {
                ps.setString(1, id.toString()); ps.setInt(2, day);
                if (ps.executeUpdate() == 0) return 3;                                   // schon abgeholt
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE th_players SET daily_claims=daily_claims+1 WHERE uuid=?")) {
                ps.setString(1, id.toString());
                ps.executeUpdate();
            }
            return 1;
        }, res -> {
            if (res == null) return;
            switch (res) {
                case 1 -> {
                    List<String> rewards = cfg.getStringList("ticket.daily-rewards." + day);
                    if (rewards.isEmpty()) rewards = cfg.getStringList("ticket.daily-default");
                    List<String> shown = new ArrayList<>();
                    for (String r : rewards) {
                        String low = r.toLowerCase(Locale.ROOT);
                        if (low.startsWith("money:") || low.startsWith("blitz:") || low.startsWith("item:") || low.startsWith("key:") || low.startsWith("cmd:"))
                            shown.addAll(Rewards.give(pl, p, List.of(r)));
                        else {   // alter Stil: reiner Konsolenbefehl
                            String cmd = r.replace("%player%", p.getName()).replace("%player_name%", p.getName()).trim();
                            if (cmd.startsWith("/")) cmd = cmd.substring(1);
                            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
                        }
                    }
                    p.sendMessage(Lang.tr(p, "§aTag " + day + " abgeholt!"));
                    for (String s : shown) p.sendMessage("   §8» " + s);
                    openMenu(p, Mode.DAILY);
                }
                case 0 -> p.sendMessage(Lang.tr(p, "§cDu hast keinen aktiven Power-Rang."));
                case 2 -> p.sendMessage(Lang.tr(p, "§cDieser Tag ist noch nicht freigeschaltet."));
                default -> p.sendMessage(Lang.tr(p, "§cDiesen Tag hast du schon abgeholt."));
            }
        });
    }

    // ------------------------------------------------------------------ Menues

    private enum Mode { MAIN, REWARDS, TICKET, DAILY, TOP, STATS }

    @Override
    public void openMenu(Player p) { openMenu(p, Mode.MAIN); }

    private void openMenu(Player p, Mode mode) {
        load(p.getUniqueId(), d -> new TMenu(pl, p, this, mode, d).open());
    }

    private static String n(long x) { return String.format(Locale.US, "%,d", x); }

    private static final class TMenu extends Menu {
        private final TreasureEvent ev;
        private final Mode mode;
        private final Data d;

        TMenu(Power plugin, Player viewer, TreasureEvent ev, Mode mode, Data d) {
            super(plugin, viewer);
            this.ev = ev;
            this.mode = mode;
            this.d = d;
        }

        @Override protected String title() {
            return switch (mode) {
                case MAIN -> "&8✦ &6Treasure Hunt";
                case REWARDS -> "&8✦ &6Belohnungen";
                case TICKET -> "&8✦ &6Power Ticket";
                case DAILY -> "&8✦ &6Tägliche Belohnungen";
                case TOP -> "&8✦ &6Top Schatzsucher";
                case STATS -> "&8✦ &6Deine Fundstatistik";
            };
        }

        @Override protected int rows() { return mode == Mode.DAILY || mode == Mode.STATS ? 6 : 4; }

        private void go(Mode m) { Bukkit.getScheduler().runTask(plugin, () -> ev.openMenu(viewer, m)); }

        @Override
        protected void build() {
            decorate();
            switch (mode) {
                case MAIN -> {
                    set(10, new ItemBuilder(Material.BOOK).name("&e&lDeine Statistik").lore("&7Erze: &f" + n(d.s()[0]), "&7Geldfunde: &f" + n(d.s()[10]), "&eKlicke für Details.").build(), e -> go(Mode.STATS));
                    set(12, new ItemBuilder(Material.CHEST).name("&6&lBelohnungen").lore("&7Was kannst du finden?", "&7Aktuelle Chancen ansehen.").build(), e -> go(Mode.REWARDS));
                    set(14, new ItemBuilder(Material.NETHER_STAR).name("&d&lPower Ticket").lore("&7Tickets im Inventar: &f" + ev.ticketCount(viewer), "&eKlicke zum Verwalten.").build(), e -> go(Mode.TICKET));
                    set(16, new ItemBuilder(Material.GOLDEN_HELMET).name("&b&lTop Schatzsucher").lore("&7Die besten 10 Spieler.").build(), e -> go(Mode.TOP));
                    set(31, new ItemBuilder(Material.BARRIER).name("&c&lSchließen").build(), e -> viewer.closeInventory());
                    if (ev.multiplier > 1)
                        set(4, new ItemBuilder(Material.EXPERIENCE_BOTTLE).glow(true).name("&d&lTreasure Hour x" + ev.multiplier)
                                .lore("&7Noch: &f" + Fmt.duration(Math.max(0, ev.hourEnd - System.currentTimeMillis()))).build());
                }
                case STATS -> {
                    long[] s = d.s();
                    String[] names = {"Kohle", "Eisen", "Gold", "Diamant", "Smaragd", "Redstone", "Lapis", "Kupfer", "Nether"};
                    Material[] icons = {Material.COAL, Material.IRON_INGOT, Material.GOLD_INGOT, Material.DIAMOND, Material.EMERALD, Material.REDSTONE, Material.LAPIS_LAZULI, Material.COPPER_INGOT, Material.NETHERITE_SCRAP};
                    int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20};
                    set(4, new ItemBuilder(Material.DIAMOND_PICKAXE).name("&e&lErze gesamt").lore("&f" + n(s[0])).build());
                    for (int i = 0; i < names.length; i++) set(slots[i], new ItemBuilder(icons[i]).name("&7" + names[i]).lore("&f" + n(s[i + 1])).build());
                    set(28, new ItemBuilder(Material.GOLD_INGOT).name("&6&lGeld").lore("&7Funde: &f" + n(s[10]), "&7Summe: &e" + n(s[11]) + "$").build());
                    set(29, new ItemBuilder(Material.NETHERITE_PICKAXE).name("&b&lPowerTools").lore("&f" + n(s[12])).build());
                    set(30, new ItemBuilder(Material.SPAWNER).name("&5&lSpawner").lore("&f" + n(s[13])).build());
                    set(31, new ItemBuilder(Material.NETHER_STAR).name("&d&lTickets").lore("&7Gefunden: &f" + n(s[14]), "&7Eingelöst: &f" + n(s[15])).build());
                    set(32, new ItemBuilder(Material.CLOCK).name("&a&lTäglich abgeholt").lore("&f" + n(s[16])).build());
                    set(33, new ItemBuilder(Material.AMETHYST_SHARD).name("&d&lLetzter Fund").lore("&f" + d.last(), "&7Seltenster: &f" + d.rarest()).build());
                    back(45, () -> new TMenu(plugin, viewer, ev, Mode.MAIN, d));
                }
                case REWARDS -> {
                    String m = ev.multiplier > 1 ? " &d(x" + ev.multiplier + ")" : "";
                    set(10, chance(Material.GOLD_INGOT, "&6&lGeld", "money", m, "&7" + ev.cfg.getInt("money.min", 1000) + "$ - " + ev.cfg.getInt("money.max", 50000) + "$"));
                    set(12, chance(Material.NETHERITE_PICKAXE, "&b&lPowerTool", "powertool", m, "&7Hammer, Spitzhacke, Axt, Schaufel"));
                    set(14, chance(Material.SPAWNER, "&5&lSpawner", "spawner", m, "&7Zufälliger Mob-Spawner"));
                    set(16, chance(Material.NETHER_STAR, "&d&lPower Ticket", "ticket", m, "&730 Tage Power-Rang"));
                    back(27, () -> new TMenu(plugin, viewer, ev, Mode.MAIN, d));
                }
                case TICKET -> {
                    boolean has = ev.ticketCount(viewer) > 0;
                    boolean rankActive = d.rankUntil() > System.currentTimeMillis();
                    set(11, new ItemBuilder(Material.NETHER_STAR).name("&d&lPower Tickets").lore("&7Im Inventar: &f" + ev.ticketCount(viewer),
                            "&7Gefunden: &f" + n(d.s()[14]), "&7Eingelöst: &f" + n(d.s()[15]), "&8Tipp: Rechtsklick mit dem Ticket öffnet dieses Menü.").build());
                    set(13, new ItemBuilder(rankActive ? Material.EMERALD_BLOCK : Material.GRAY_DYE).name("&a&lPower-Rang")
                            .lore(rankActive ? "&7Läuft noch: &f" + Fmt.duration(d.rankUntil() - System.currentTimeMillis()) : "&7Kein aktiver Power-Rang.").build());
                    set(15, new ItemBuilder(has && !rankActive ? Material.LIME_CONCRETE : Material.RED_CONCRETE).name("&a&lTicket einlösen")
                            .lore(rankActive ? "&cDein Rang läuft noch." : has ? "&eKlicke, um 30 Tage Power-Rang zu erhalten." : "&cDu hast kein Ticket.").build(),
                            e -> { if (has && !rankActive) ev.redeem(viewer); });
                    set(22, new ItemBuilder(Material.CHEST_MINECART).name("&6&lTägliche Belohnungen").lore("&7Nur mit aktivem Power-Rang.").build(), e -> go(Mode.DAILY));
                    back(27, () -> new TMenu(plugin, viewer, ev, Mode.MAIN, d));
                }
                case DAILY -> {
                    long now = System.currentTimeMillis();
                    boolean rankActive = d.rankUntil() > now && d.ticketStart() > 0;
                    int current = rankActive ? (int) Math.min(30, (now - d.ticketStart()) / 86_400_000L + 1) : 0;
                    for (int i = 0; i < 30; i++) {
                        int day = i + 1;
                        int slot = (1 + i / 7) * 9 + 1 + (i % 7);
                        if (slot >= 45) break;
                        boolean claimed = d.claims().contains(day);
                        boolean avail = rankActive && day <= current && !claimed;
                        List<String> rw = new ArrayList<>();
                        List<String> specs = ev.cfg.getStringList("ticket.daily-rewards." + day);
                        for (String line : Rewards.describe(plugin, specs)) rw.add(" &8» " + line);
                        List<String> lore = new ArrayList<>(rw);
                        lore.add(claimed ? "&7Bereits abgeholt." : avail ? "&aKlicke zum Abholen!" : rankActive ? "&cNoch nicht freigeschaltet." : "&cKein aktiver Rang.");
                        set(slot, new ItemBuilder(claimed ? Material.LIME_STAINED_GLASS_PANE : avail ? Material.CHEST : Material.RED_STAINED_GLASS_PANE)
                                .name("&6&lTag " + day).amount(day).glow(avail).lore(lore).build(), e -> { if (avail) ev.claimDaily(viewer, day); });
                    }
                    back(45, () -> new TMenu(plugin, viewer, ev, Mode.TICKET, d));
                }
                case TOP -> {
                    int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21};
                    for (int i = 0; i < d.top().size() && i < slots.length; i++) {
                        Top t = d.top().get(i);
                        set(slots[i], new ItemBuilder(i == 0 ? Material.GOLD_BLOCK : i == 1 ? Material.IRON_BLOCK : i == 2 ? Material.COPPER_BLOCK : Material.PAPER)
                                .name("&e#" + (i + 1) + " &f" + t.name()).lore("&7Erze: &f" + n(t.ores()), "&7Geldfunde: &e" + n(t.money()) + "$").build());
                    }
                    if (d.top().isEmpty()) set(13, new ItemBuilder(Material.BARRIER).name("&7Noch keine Einträge").build());
                    back(27, () -> new TMenu(plugin, viewer, ev, Mode.MAIN, d));
                }
            }
        }

        private ItemStack chance(Material m, String name, String key, String mult, String line) {
            int denom = ev.cfg.getInt("chances." + key, 0);
            String c = denom <= 0 ? "&cdeaktiviert" : denom == 1 ? "&agarantiert" : "&f1 zu " + n(denom) + mult;
            return new ItemBuilder(m).name(name).lore("&7Chance pro Erz: " + c, line).build();
        }
    }

    // ------------------------------------------------------------------ Befehle

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String name = cmd.getName().toLowerCase(Locale.ROOT);
        if (name.equals("treasurehunt")) return admin(s, a);
        if (!(s instanceof Player p)) { s.sendMessage("Nur im Spiel nutzbar."); return true; }
        if (name.equals("powerticket")) { openMenu(p, Mode.TICKET); return true; }
        if (!active && !p.hasPermission("power.events.admin")) {
            p.sendMessage(Lang.tr(p, "§8[§6Treasure§8] §7Treasure Hunt ist gerade nicht aktiv."));
            return true;
        }
        if (a.length > 0) {
            switch (a[0].toLowerCase(Locale.ROOT)) {
                case "stats" -> { openMenu(p, Mode.STATS); return true; }
                case "rewards" -> { openMenu(p, Mode.REWARDS); return true; }
                case "top" -> { openMenu(p, Mode.TOP); return true; }
                case "daily" -> { openMenu(p, Mode.DAILY); return true; }
                default -> { }
            }
        }
        openMenu(p, Mode.MAIN);
        return true;
    }

    private boolean admin(CommandSender s, String[] a) {
        if (!s.hasPermission("power.events.admin") && !s.hasPermission("treasurehunt.admin")) { s.sendMessage("§cDazu hast du keine Rechte."); return true; }
        if (a.length == 0) { s.sendMessage("§6/treasurehunt §7start [Dauer] | stop | reload | status | stats | hour <2|3> <30m|1h> | hour stop"); return true; }
        switch (a[0].toLowerCase(Locale.ROOT)) {
            case "start" -> {
                if (active) { s.sendMessage("§cDas Event läuft bereits."); return true; }
                long dur = a.length > 1 ? Fmt.parseDuration(a[1]) : duration;
                mgr.startEvent(this, Math.max(0, dur));
            }
            case "stop" -> { if (active) mgr.stopEvent(this); else s.sendMessage("§cDas Event läuft nicht."); }
            case "reload" -> { reload(); s.sendMessage("§aTreasureHunt-Konfiguration neu geladen."); }
            case "status" -> s.sendMessage("§6TreasureHunt: " + (active ? "§aAktiv" : "§cInaktiv") + " §7| Hour: x" + multiplier);
            case "stats" -> db.query(c -> {
                long[] t = new long[4];
                try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*),COALESCE(SUM(ores),0),COALESCE(SUM(money_total),0),COALESCE(SUM(tickets_found),0) FROM th_players"); ResultSet r = ps.executeQuery()) {
                    if (r.next()) for (int i = 0; i < 4; i++) t[i] = r.getLong(i + 1);
                }
                return t;
            }, t -> { if (t != null) s.sendMessage("§6Gesamt: §7Spieler §f" + t[0] + " §7| Erze §f" + n(t[1]) + " §7| Geld §e" + n(t[2]) + "$ §7| Tickets §d" + t[3]); });
            case "hour" -> {
                if (a.length > 1 && a[1].equalsIgnoreCase("stop")) { endHour(true); return true; }
                if (!active) { s.sendMessage("§cDas Event läuft nicht."); return true; }
                if (a.length < 3) { s.sendMessage("§c/treasurehunt hour <2|3> <30m|1h>"); return true; }
                long ms = Fmt.parseDuration(a[2]);
                int m = Fmt.isNumber(a[1]) ? Integer.parseInt(a[1]) : 0;
                if ((m != 2 && m != 3) || ms <= 0 || ms > cfg.getLong("hour.max-duration-seconds", 86400) * 1000L) { s.sendMessage("§cUngültiger Multiplikator oder Zeitraum."); return true; }
                startHour(m, ms);
            }
            default -> s.sendMessage("§cUnbekannter Unterbefehl.");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        String name = cmd.getName().toLowerCase(Locale.ROOT);
        if (name.equals("treasure") && a.length == 1) out.addAll(List.of("stats", "rewards", "top", "daily"));
        if (name.equals("treasurehunt")) {
            if (a.length == 1) out.addAll(List.of("start", "stop", "reload", "status", "stats", "hour"));
            else if (a.length == 2 && a[0].equalsIgnoreCase("hour")) out.addAll(List.of("2", "3", "stop"));
            else if (a.length == 3 && a[0].equalsIgnoreCase("hour")) out.addAll(List.of("30m", "1h", "2h"));
        }
        String cur = a.length == 0 ? "" : a[a.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(x -> !x.startsWith(cur));
        return out;
    }
}
