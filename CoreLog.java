package de.power.ext;

import de.power.Lang;
import de.power.Power;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.chat.hover.content.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Door;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * CoreProtect-Ersatz: protokolliert Blockabbau/-platzierung, Explosionen, Feuer, Kisteninhalte und Befehle
 * (Spieler, Zeit, Welt, Koordinaten) und bietet /co inspect, lookup, rollback, restore, history und near.
 */
public final class CoreLog implements Listener, TabExecutor {

    private static final int BREAK = 0, PLACE = 1, EXPLODE = 2, BURN = 3;
    private static final String AIR = "minecraft:air";
    private static final int PAGE = 10;

    private final Power pl;
    private final Db db;
    private final Queue<Object[]> queue = new ConcurrentLinkedQueue<>();
    private final Set<UUID> inspecting = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Snap> open = new ConcurrentHashMap<>();
    private final Map<UUID, List<Line>> lastResults = new ConcurrentHashMap<>();
    private final Set<String> ignoredCommands = new HashSet<>();

    private record Snap(Location loc, ItemStack[] contents) { }
    private record Line(String text, String world, int x, int y, int z) { }

    public CoreLog(Power pl, Db db) {
        this.pl = pl;
        this.db = db;
    }

    public static String[] schema() {
        return new String[]{
                "CREATE TABLE IF NOT EXISTS co_block(id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER, user TEXT, world TEXT, x INTEGER, y INTEGER, z INTEGER, action INTEGER, old_data TEXT, new_data TEXT, rolled INTEGER DEFAULT 0)",
                "CREATE INDEX IF NOT EXISTS idx_co_block_pos ON co_block(world,x,z,y,time)",
                "CREATE INDEX IF NOT EXISTS idx_co_block_user ON co_block(user,time)",
                "CREATE TABLE IF NOT EXISTS co_container(id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER, user TEXT, world TEXT, x INTEGER, y INTEGER, z INTEGER, action INTEGER, item TEXT, material TEXT, amount INTEGER, rolled INTEGER DEFAULT 0)",
                "CREATE INDEX IF NOT EXISTS idx_co_cont_pos ON co_container(world,x,z,y,time)",
                "CREATE INDEX IF NOT EXISTS idx_co_cont_user ON co_container(user,time)",
                "CREATE TABLE IF NOT EXISTS co_command(id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER, user TEXT, world TEXT, x INTEGER, y INTEGER, z INTEGER, command TEXT)",
                "CREATE INDEX IF NOT EXISTS idx_co_cmd_user ON co_command(user,time)",
                "CREATE INDEX IF NOT EXISTS idx_co_cmd_time ON co_command(time)"
        };
    }

    public void start() {
        List<String> ign = pl.getConfig().getStringList("co.ignore-commands");
        if (ign.isEmpty()) ign = List.of("login", "l", "register", "reg", "passwort", "password", "changepassword", "cp", "co", "coreprotect");
        for (String s : ign) ignoredCommands.add(s.toLowerCase(Locale.ROOT));
        Bukkit.getScheduler().runTaskTimer(pl, this::flush, 40L, 40L);
        int days = pl.getConfig().getInt("co.purge-days", 90);
        if (days > 0) purge(System.currentTimeMillis() - days * 86_400_000L, null);
    }

    /** Schreibt alle wartenden Eintraege (beim Stoppen synchron vor dem Schliessen der DB). */
    public void flush() {
        if (queue.isEmpty()) return;
        List<Object[]> batch = new ArrayList<>();
        Object[] o;
        while ((o = queue.poll()) != null) batch.add(o);
        db.run(c -> {
            boolean auto = c.getAutoCommit();
            c.setAutoCommit(false);
            try (PreparedStatement pb = c.prepareStatement("INSERT INTO co_block(time,user,world,x,y,z,action,old_data,new_data) VALUES(?,?,?,?,?,?,?,?,?)");
                 PreparedStatement pc = c.prepareStatement("INSERT INTO co_container(time,user,world,x,y,z,action,item,material,amount) VALUES(?,?,?,?,?,?,?,?,?,?)");
                 PreparedStatement pm = c.prepareStatement("INSERT INTO co_command(time,user,world,x,y,z,command) VALUES(?,?,?,?,?,?,?)")) {
                for (Object[] r : batch) {
                    PreparedStatement ps = switch ((String) r[0]) { case "B" -> pb; case "C" -> pc; default -> pm; };
                    for (int i = 1; i < r.length; i++) {
                        if (r[i] instanceof Integer n) ps.setInt(i, n);
                        else if (r[i] instanceof Long n) ps.setLong(i, n);
                        else ps.setString(i, (String) r[i]);
                    }
                    ps.addBatch();
                }
                pb.executeBatch(); pc.executeBatch(); pm.executeBatch();
                c.commit();
            } catch (Exception ex) {
                c.rollback();
                throw ex;
            } finally {
                c.setAutoCommit(auto);
            }
        });
    }

    public int queued() { return queue.size(); }

    // ------------------------------------------------------------------ Protokollieren

    private void logBlock(String user, Block b, int action, String oldData, String newData) {
        queue.add(new Object[]{"B", System.currentTimeMillis(), user, b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), action, oldData, newData});
    }

    private void logItem(String user, Location l, int action, ItemStack one, int amount) {
        if (l == null || l.getWorld() == null) return;
        queue.add(new Object[]{"C", System.currentTimeMillis(), user, l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ(),
                action, serialize(one), one.getType().name().toLowerCase(Locale.ROOT), amount});
    }

    private static String serialize(ItemStack one) {
        YamlConfiguration y = new YamlConfiguration();
        y.set("i", one);
        return y.saveToString();
    }

    private static ItemStack deserialize(String s) {
        try {
            YamlConfiguration y = new YamlConfiguration();
            y.loadFromString(s);
            return y.getItemStack("i");
        } catch (Exception e) {
            return null;
        }
    }

    /** Die zweite Haelfte von Tueren, hohen Pflanzen und Betten (damit Rollbacks vollstaendig sind). */
    private static Block otherHalf(Block b) {
        BlockData d = b.getBlockData();
        Block other = null;
        if (d instanceof Door door) {
            other = door.getHalf() == Bisected.Half.BOTTOM ? b.getRelative(0, 1, 0) : b.getRelative(0, -1, 0);
        } else if (d instanceof Bisected bi && isDoublePlant(b.getType())) {
            other = bi.getHalf() == Bisected.Half.BOTTOM ? b.getRelative(0, 1, 0) : b.getRelative(0, -1, 0);
        } else if (d instanceof Bed bed) {
            other = bed.getPart() == Bed.Part.HEAD ? b.getRelative(bed.getFacing().getOppositeFace()) : b.getRelative(bed.getFacing());
        }
        return other != null && other.getType() == b.getType() ? other : null;
    }

    private static boolean isDoublePlant(Material m) {
        String n = m.name();
        return n.equals("TALL_GRASS") || n.equals("LARGE_FERN") || n.equals("SUNFLOWER") || n.equals("LILAC") || n.equals("ROSE_BUSH")
                || n.equals("PEONY") || n.equals("TALL_SEAGRASS") || n.equals("PITCHER_PLANT");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        String user = e.getPlayer().getName();
        logBlock(user, b, BREAK, b.getBlockData().getAsString(), AIR);
        Block other = otherHalf(b);
        if (other != null) logBlock(user, other, BREAK, other.getBlockData().getAsString(), AIR);
        BlockState st = b.getState();
        if (st instanceof Container c) {
            for (ItemStack it : c.getSnapshotInventory().getContents()) {
                if (it == null || it.getType() == Material.AIR) continue;
                logItem(user, b.getLocation(), 0, one(it), it.getAmount());
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Block b = e.getBlockPlaced();
        String user = e.getPlayer().getName();
        logBlock(user, b, PLACE, e.getBlockReplacedState().getBlockData().getAsString(), b.getBlockData().getAsString());
        Block other = otherHalf(b);
        if (other != null) logBlock(user, other, PLACE, AIR, other.getBlockData().getAsString());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        Block b = e.getBlock();
        String n = e.getBucket().name();
        Material fluid = n.contains("LAVA") ? Material.LAVA : n.contains("POWDER") ? Material.POWDER_SNOW : Material.WATER;
        logBlock(e.getPlayer().getName(), b, PLACE, b.getBlockData().getAsString(), fluid.createBlockData().getAsString());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        Block b = e.getBlock();
        logBlock(e.getPlayer().getName(), b, BREAK, b.getBlockData().getAsString(), AIR);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        Entity en = e.getEntity();
        String user = "#" + en.getType().name().toLowerCase(Locale.ROOT);
        if (en instanceof TNTPrimed t && t.getSource() instanceof Player p) user = p.getName();
        for (Block b : e.blockList()) {
            if (b.getType() == Material.AIR) continue;
            logBlock(user, b, EXPLODE, b.getBlockData().getAsString(), AIR);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        for (Block b : e.blockList()) {
            if (b.getType() == Material.AIR) continue;
            logBlock("#explosion", b, EXPLODE, b.getBlockData().getAsString(), AIR);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        Block b = e.getBlock();
        logBlock("#fire", b, BURN, b.getBlockData().getAsString(), AIR);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        String msg = e.getMessage();
        String root = msg.length() > 1 ? msg.substring(1).split(" ")[0].toLowerCase(Locale.ROOT) : "";
        if (root.contains(":")) root = root.substring(root.indexOf(':') + 1);
        if (root.isEmpty() || ignoredCommands.contains(root)) return;
        Location l = e.getPlayer().getLocation();
        queue.add(new Object[]{"M", System.currentTimeMillis(), e.getPlayer().getName(), l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ(), msg});
    }

    // ---- Container
    private static ItemStack one(ItemStack it) {
        ItemStack c = it.clone();
        c.setAmount(1);
        return c;
    }

    private static Location containerLoc(Inventory inv) {
        InventoryHolder h = inv.getHolder();
        if (h instanceof DoubleChest dc) {
            InventoryHolder left = dc.getLeftSide();
            return left instanceof BlockState bs ? bs.getLocation() : null;
        }
        if (h instanceof BlockState bs && h instanceof Container) return bs.getLocation();
        return null;
    }

    private static Map<ItemStack, Integer> tally(ItemStack[] items) {
        Map<ItemStack, Integer> m = new HashMap<>();
        for (ItemStack it : items) {
            if (it == null || it.getType() == Material.AIR) continue;
            m.merge(one(it), it.getAmount(), Integer::sum);
        }
        return m;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent e) {
        Location l = containerLoc(e.getInventory());
        if (l == null) return;
        ItemStack[] copy = e.getInventory().getContents().clone();
        for (int i = 0; i < copy.length; i++) if (copy[i] != null) copy[i] = copy[i].clone();
        open.put(e.getPlayer().getUniqueId(), new Snap(l, copy));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent e) {
        Snap s = open.remove(e.getPlayer().getUniqueId());
        if (s == null) return;
        Map<ItemStack, Integer> before = tally(s.contents()), after = tally(e.getInventory().getContents());
        Set<ItemStack> all = new HashSet<>(before.keySet());
        all.addAll(after.keySet());
        String user = e.getPlayer().getName();
        for (ItemStack key : all) {
            int d = after.getOrDefault(key, 0) - before.getOrDefault(key, 0);
            if (d > 0) logItem(user, s.loc(), 1, key, d);
            else if (d < 0) logItem(user, s.loc(), 0, key, -d);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        inspecting.remove(e.getPlayer().getUniqueId());
        lastResults.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ Inspektor

    @EventHandler(priority = EventPriority.HIGH)
    public void onInspect(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (!inspecting.contains(p.getUniqueId()) || e.getHand() != EquipmentSlot.HAND) return;
        Action a = e.getAction();
        if ((a != Action.LEFT_CLICK_BLOCK && a != Action.RIGHT_CLICK_BLOCK) || e.getClickedBlock() == null) return;
        e.setCancelled(true);
        e.setUseInteractedBlock(Event.Result.DENY);
        e.setUseItemInHand(Event.Result.DENY);
        Block clicked = e.getClickedBlock();
        boolean container = clicked.getState() instanceof Container;
        Block target = a == Action.RIGHT_CLICK_BLOCK && !container ? clicked.getRelative(e.getBlockFace()) : clicked;
        if (container) inspectContainer(p, clicked);
        else inspectBlock(p, target);
    }

    private void inspectBlock(Player p, Block b) {
        String w = b.getWorld().getName();
        int x = b.getX(), y = b.getY(), z = b.getZ();
        db.query(c -> {
            List<Line> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT time,user,action,old_data,new_data,rolled FROM co_block WHERE world=? AND x=? AND y=? AND z=? ORDER BY time DESC LIMIT 30")) {
                ps.setString(1, w); ps.setInt(2, x); ps.setInt(3, y); ps.setInt(4, z);
                try (ResultSet r = ps.executeQuery()) {
                    while (r.next()) out.add(blockLine(r.getLong(1), r.getString(2), r.getInt(3), r.getString(4), r.getString(5), r.getInt(6) == 1, w, x, y, z, false));
                }
            }
            return out;
        }, lines -> showResults(p, "§3Block §7" + x + "/" + y + "/" + z, lines == null ? List.of() : lines));
    }

    private void inspectContainer(Player p, Block b) {
        List<Location> locs = containerLocations(b);
        db.query(c -> {
            List<Line> out = new ArrayList<>();
            for (Location l : locs) {
                try (PreparedStatement ps = c.prepareStatement("SELECT time,user,action,material,amount,rolled FROM co_container WHERE world=? AND x=? AND y=? AND z=? ORDER BY time DESC LIMIT 40")) {
                    ps.setString(1, l.getWorld().getName()); ps.setInt(2, l.getBlockX()); ps.setInt(3, l.getBlockY()); ps.setInt(4, l.getBlockZ());
                    try (ResultSet r = ps.executeQuery()) {
                        while (r.next()) out.add(itemLine(r.getLong(1), r.getString(2), r.getInt(3), r.getString(4), r.getInt(5), r.getInt(6) == 1,
                                l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ(), false));
                    }
                }
            }
            return out;
        }, lines -> showResults(p, "§3Behälter §7" + b.getX() + "/" + b.getY() + "/" + b.getZ(), lines == null ? List.of() : lines));
    }

    private static List<Location> containerLocations(Block b) {
        List<Location> locs = new ArrayList<>();
        locs.add(b.getLocation());
        if (b.getState() instanceof Chest chest && chest.getInventory().getHolder() instanceof DoubleChest dc) {
            if (dc.getLeftSide() instanceof BlockState l && !l.getLocation().equals(b.getLocation())) locs.add(l.getLocation());
            if (dc.getRightSide() instanceof BlockState r && !r.getLocation().equals(b.getLocation())) locs.add(r.getLocation());
        }
        return locs;
    }

    // ------------------------------------------------------------------ Zeilen formatieren

    private static String mat(String data) {
        if (data == null) return "?";
        String s = data.startsWith("minecraft:") ? data.substring(10) : data;
        int br = s.indexOf('[');
        return br > 0 ? s.substring(0, br) : s;
    }

    private static String ago(long t) {
        long ms = Math.max(0, System.currentTimeMillis() - t);
        return "vor " + Fmt.duration(ms < 1000 ? 1000 : ms);
    }

    private Line blockLine(long time, String user, int action, String oldData, String newData, boolean rolled, String w, int x, int y, int z, boolean withPos) {
        String verb, what;
        switch (action) {
            case PLACE -> { verb = "platzierte"; what = mat(newData); }
            case EXPLODE -> { verb = "sprengte"; what = mat(oldData); }
            case BURN -> { verb = "verbrannte"; what = mat(oldData); }
            default -> { verb = "baute ab"; what = mat(oldData); }
        }
        String text = "§7" + ago(time) + " §8- §3" + user + " §f" + verb + " §a" + what
                + (withPos ? " §8(" + x + "/" + y + "/" + z + "/" + w + ")" : "") + (rolled ? " §8[zurückgesetzt]" : "");
        return new Line(text, w, x, y, z);
    }

    private Line itemLine(long time, String user, int action, String material, int amount, boolean rolled, String w, int x, int y, int z, boolean withPos) {
        String text = "§7" + ago(time) + " §8- §3" + user + " §f" + (action == 1 ? "legte hinein" : "nahm heraus") + " §a" + amount + "x " + material
                + (withPos ? " §8(" + x + "/" + y + "/" + z + "/" + w + ")" : "") + (rolled ? " §8[zurückgesetzt]" : "");
        return new Line(text, w, x, y, z);
    }

    private void showResults(Player p, String title, List<Line> lines) {
        lastResults.put(p.getUniqueId(), lines);
        p.sendMessage("§8§m      §r §3§lCo §8» " + title + " §8§m      ");
        if (lines.isEmpty()) { p.sendMessage("§7Keine Einträge gefunden."); return; }
        sendPage(p, 1);
    }

    private void sendPage(Player p, int page) {
        List<Line> lines = lastResults.get(p.getUniqueId());
        if (lines == null || lines.isEmpty()) { p.sendMessage("§cKeine Ergebnisse gespeichert. Nutze zuerst §f/co lookup§c."); return; }
        int pages = (lines.size() + PAGE - 1) / PAGE;
        page = Math.max(1, Math.min(page, pages));
        for (int i = (page - 1) * PAGE; i < Math.min(lines.size(), page * PAGE); i++) {
            Line l = lines.get(i);
            TextComponent tc = new TextComponent(TextComponent.fromLegacyText(l.text()));
            tc.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/co tp " + l.world() + " " + l.x() + " " + l.y() + " " + l.z()));
            tc.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new Text("§7" + l.x() + "/" + l.y() + "/" + l.z() + " in " + l.world() + "\n§eKlicken zum Teleportieren")));
            p.spigot().sendMessage(tc);
        }
        p.sendMessage("§8Seite " + page + "/" + pages + " §7(" + lines.size() + " Einträge)" + (page < pages ? " §8- §f/co page " + (page + 1) : ""));
    }

    // ------------------------------------------------------------------ Filter

    private static final class Filter {
        Set<String> users = new HashSet<>();
        long since = System.currentTimeMillis() - 3 * 86_400_000L;
        boolean timeSet;
        int radius = -1;
        boolean global;
        Set<Integer> actions = new HashSet<>(List.of(BREAK, PLACE, EXPLODE, BURN));
        boolean blocks = true, containers, commands;
        List<String> include = new ArrayList<>(), exclude = new ArrayList<>();
    }

    private Filter parse(Player p, String[] args, int from, StringBuilder err, boolean needScope) {
        Filter f = new Filter();
        boolean actionGiven = false;
        for (int i = from; i < args.length; i++) {
            String a = args[i];
            int c = a.indexOf(':');
            if (c < 1) { err.append("Unbekannter Parameter: ").append(a); return null; }
            String k = a.substring(0, c).toLowerCase(Locale.ROOT), v = a.substring(c + 1);
            switch (k) {
                case "u", "user" -> { for (String u : v.split(",")) if (!u.isBlank()) f.users.add(u.toLowerCase(Locale.ROOT)); }
                case "t", "time" -> {
                    long ms = Fmt.parseDuration(v);
                    if (ms <= 0) { err.append("Ungültige Zeit: ").append(v).append(" (z.B. 30m, 12h, 3d, 1w)"); return null; }
                    f.since = System.currentTimeMillis() - ms;
                    f.timeSet = true;
                }
                case "r", "radius" -> {
                    if (v.equalsIgnoreCase("global")) f.global = true;
                    else if (Fmt.isNumber(v) && Integer.parseInt(v) > 0) f.radius = Integer.parseInt(v);
                    else { err.append("Ungültiger Radius: ").append(v); return null; }
                }
                case "a", "action" -> {
                    actionGiven = true;
                    f.actions.clear(); f.blocks = false; f.containers = false; f.commands = false;
                    for (String x : v.toLowerCase(Locale.ROOT).split(",")) {
                        switch (x) {
                            case "block" -> { f.blocks = true; f.actions.addAll(List.of(BREAK, PLACE, EXPLODE, BURN)); }
                            case "break", "remove" -> { f.blocks = true; f.actions.add(BREAK); }
                            case "place" -> { f.blocks = true; f.actions.add(PLACE); }
                            case "explode" -> { f.blocks = true; f.actions.add(EXPLODE); }
                            case "burn" -> { f.blocks = true; f.actions.add(BURN); }
                            case "container", "chest" -> f.containers = true;
                            case "command" -> f.commands = true;
                            case "all" -> { f.blocks = true; f.containers = true; f.commands = true; f.actions.addAll(List.of(BREAK, PLACE, EXPLODE, BURN)); }
                            default -> { err.append("Unbekannte Aktion: ").append(x).append(" (block, break, place, explode, container, command, all)"); return null; }
                        }
                    }
                }
                case "i", "include" -> { for (String m : v.toLowerCase(Locale.ROOT).split(",")) if (!m.isBlank()) f.include.add(m.trim()); }
                case "e", "exclude" -> { for (String m : v.toLowerCase(Locale.ROOT).split(",")) if (!m.isBlank()) f.exclude.add(m.trim()); }
                default -> { err.append("Unbekannter Parameter: ").append(k).append(":"); return null; }
            }
        }
        if (f.radius < 0 && !f.global && f.users.isEmpty()) {
            if (needScope) { err.append("Bitte gib mindestens einen Radius (r:10) oder Spieler (u:Name) an."); return null; }
            f.radius = 10;
        }
        int max = pl.getConfig().getInt("co.max-radius", 100);
        if (f.radius > max && !p.hasPermission("power.co.unlimited")) { err.append("Maximaler Radius: ").append(max); return null; }
        if (f.global && !p.hasPermission("power.co.unlimited")) { err.append("r:global ist nur mit power.co.unlimited erlaubt."); return null; }
        return f;
    }

    /** Baut "WHERE ..." fuer eine der drei Tabellen. */
    private static String where(Filter f, Player p, int kind, List<Object> params, boolean rolledState, boolean useRolled) {
        StringBuilder sb = new StringBuilder(" WHERE time>=?");
        params.add(f.since);
        if (f.radius > 0) {
            Location l = p.getLocation();
            sb.append(" AND world=? AND x BETWEEN ? AND ? AND y BETWEEN ? AND ? AND z BETWEEN ? AND ?");
            params.add(l.getWorld().getName());
            params.add(l.getBlockX() - f.radius); params.add(l.getBlockX() + f.radius);
            params.add(l.getBlockY() - f.radius); params.add(l.getBlockY() + f.radius);
            params.add(l.getBlockZ() - f.radius); params.add(l.getBlockZ() + f.radius);
        }
        if (!f.users.isEmpty()) {
            sb.append(" AND lower(user) IN (").append("?,".repeat(f.users.size()), 0, f.users.size() * 2 - 1).append(")");
            params.addAll(f.users);
        }
        if (kind == 0) {
            sb.append(" AND action IN (").append("?,".repeat(f.actions.size()), 0, f.actions.size() * 2 - 1).append(")");
            params.addAll(f.actions);
        }
        if (useRolled && kind != 2) { sb.append(" AND rolled=?"); params.add(rolledState ? 1 : 0); }
        String col = kind == 0 ? null : kind == 1 ? "lower(material)" : "lower(command)";
        if (!f.include.isEmpty()) {
            sb.append(" AND (");
            for (int i = 0; i < f.include.size(); i++) {
                if (i > 0) sb.append(" OR ");
                if (col == null) { sb.append("(lower(old_data) LIKE ? OR lower(new_data) LIKE ?)"); params.add("%" + f.include.get(i) + "%"); params.add("%" + f.include.get(i) + "%"); }
                else { sb.append(col).append(" LIKE ?"); params.add("%" + f.include.get(i) + "%"); }
            }
            sb.append(")");
        }
        for (String ex : f.exclude) {
            if (col == null) { sb.append(" AND NOT (lower(old_data) LIKE ? OR lower(new_data) LIKE ?)"); params.add("%" + ex + "%"); params.add("%" + ex + "%"); }
            else { sb.append(" AND ").append(col).append(" NOT LIKE ?"); params.add("%" + ex + "%"); }
        }
        return sb.toString();
    }

    private static void bind(PreparedStatement ps, List<Object> params) throws Exception {
        for (int i = 0; i < params.size(); i++) {
            Object o = params.get(i);
            if (o instanceof Integer n) ps.setInt(i + 1, n);
            else if (o instanceof Long n) ps.setLong(i + 1, n);
            else ps.setString(i + 1, String.valueOf(o));
        }
    }

    // ------------------------------------------------------------------ Lookup

    private record Timed(long time, Line line) { }

    private void lookup(Player p, Filter f, String title) {
        int limit = pl.getConfig().getInt("co.lookup-limit", 500);
        db.query(c -> {
            List<Timed> all = new ArrayList<>();
            if (f.blocks) {
                List<Object> params = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement("SELECT time,user,action,old_data,new_data,rolled,world,x,y,z FROM co_block" + where(f, p, 0, params, false, false) + " ORDER BY time DESC LIMIT " + limit)) {
                    bind(ps, params);
                    try (ResultSet r = ps.executeQuery()) {
                        while (r.next()) all.add(new Timed(r.getLong(1), blockLine(r.getLong(1), r.getString(2), r.getInt(3), r.getString(4), r.getString(5), r.getInt(6) == 1,
                                r.getString(7), r.getInt(8), r.getInt(9), r.getInt(10), true)));
                    }
                }
            }
            if (f.containers) {
                List<Object> params = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement("SELECT time,user,action,material,amount,rolled,world,x,y,z FROM co_container" + where(f, p, 1, params, false, false) + " ORDER BY time DESC LIMIT " + limit)) {
                    bind(ps, params);
                    try (ResultSet r = ps.executeQuery()) {
                        while (r.next()) all.add(new Timed(r.getLong(1), itemLine(r.getLong(1), r.getString(2), r.getInt(3), r.getString(4), r.getInt(5), r.getInt(6) == 1,
                                r.getString(7), r.getInt(8), r.getInt(9), r.getInt(10), true)));
                    }
                }
            }
            if (f.commands) {
                List<Object> params = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement("SELECT time,user,command,world,x,y,z FROM co_command" + where(f, p, 2, params, false, false) + " ORDER BY time DESC LIMIT " + limit)) {
                    bind(ps, params);
                    try (ResultSet r = ps.executeQuery()) {
                        while (r.next()) all.add(new Timed(r.getLong(1), new Line("§7" + ago(r.getLong(1)) + " §8- §3" + r.getString(2) + " §fbefahl §e" + r.getString(3)
                                + " §8(" + r.getInt(5) + "/" + r.getInt(6) + "/" + r.getInt(7) + "/" + r.getString(4) + ")", r.getString(4), r.getInt(5), r.getInt(6), r.getInt(7))));
                    }
                }
            }
            all.sort((a, b) -> Long.compare(b.time(), a.time()));
            List<Line> out = new ArrayList<>();
            for (Timed t : all) out.add(t.line());
            return out;
        }, lines -> showResults(p, title, lines == null ? List.of() : lines));
    }

    // ------------------------------------------------------------------ Rollback / Restore

    private record BlockJob(long id, String world, int x, int y, int z, String data) { }
    private record ItemJob(long id, String world, int x, int y, int z, int action, String item, int amount) { }

    private void rollback(Player p, Filter f, boolean rollback) {
        int limit = pl.getConfig().getInt("co.rollback-limit", 300000);
        UUID pid = p.getUniqueId();
        p.sendMessage("§3Co §8» §7Suche Einträge ...");
        db.query(c -> {
            List<BlockJob> blocks = new ArrayList<>();
            List<ItemJob> items = new ArrayList<>();
            if (f.blocks) {
                List<Object> params = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement("SELECT id,world,x,y,z,old_data,new_data FROM co_block" + where(f, p, 0, params, !rollback, true)
                        + " ORDER BY time " + (rollback ? "DESC" : "ASC") + " LIMIT " + limit)) {
                    bind(ps, params);
                    try (ResultSet r = ps.executeQuery()) {
                        while (r.next()) blocks.add(new BlockJob(r.getLong(1), r.getString(2), r.getInt(3), r.getInt(4), r.getInt(5), rollback ? r.getString(6) : r.getString(7)));
                    }
                }
            }
            if (f.containers) {
                List<Object> params = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement("SELECT id,world,x,y,z,action,item,amount FROM co_container" + where(f, p, 1, params, !rollback, true)
                        + " ORDER BY time " + (rollback ? "DESC" : "ASC") + " LIMIT " + limit)) {
                    bind(ps, params);
                    try (ResultSet r = ps.executeQuery()) {
                        while (r.next()) items.add(new ItemJob(r.getLong(1), r.getString(2), r.getInt(3), r.getInt(4), r.getInt(5), r.getInt(6), r.getString(7), r.getInt(8)));
                    }
                }
            }
            return new Object[]{blocks, items};
        }, res -> {
            Player online = Bukkit.getPlayer(pid);
            if (res == null) { if (online != null) online.sendMessage("§cDatenbankfehler beim Suchen."); return; }
            @SuppressWarnings("unchecked") List<BlockJob> blocks = (List<BlockJob>) res[0];
            @SuppressWarnings("unchecked") List<ItemJob> items = (List<ItemJob>) res[1];
            if (blocks.isEmpty() && items.isEmpty()) { if (online != null) online.sendMessage("§3Co §8» §7Nichts zu " + (rollback ? "tun (kein passender Eintrag)." : "tun.")); return; }
            if (online != null) online.sendMessage("§3Co §8» §7" + (rollback ? "Rollback" : "Restore") + " läuft: §f" + blocks.size() + " §7Blöcke, §f" + items.size() + " §7Item-Einträge ...");
            apply(pid, blocks, items, rollback);
        });
    }

    private void apply(UUID pid, List<BlockJob> blocks, List<ItemJob> items, boolean rollback) {
        int perTick = Math.max(50, pl.getConfig().getInt("co.blocks-per-tick", 400));
        final int[] index = {0};
        final int[] done = {0}, failed = {0}, itemsDone = {0};
        List<Long> doneBlocks = new ArrayList<>(), doneItems = new ArrayList<>();
        Bukkit.getScheduler().runTaskTimer(pl, task -> {
            int n = 0;
            while (index[0] < blocks.size() && n < perTick) {
                BlockJob j = blocks.get(index[0]++);
                n++;
                World w = Bukkit.getWorld(j.world());
                if (w == null || j.data() == null) { failed[0]++; continue; }
                try {
                    w.getBlockAt(j.x(), j.y(), j.z()).setBlockData(Bukkit.createBlockData(j.data()), false);
                    doneBlocks.add(j.id());
                    done[0]++;
                } catch (Exception ex) {
                    failed[0]++;
                }
            }
            if (index[0] < blocks.size()) return;
            task.cancel();
            // Item-Eintraege (Kisten) am Ende
            for (ItemJob j : items) {
                World w = Bukkit.getWorld(j.world());
                if (w == null) { failed[0]++; continue; }
                BlockState st = w.getBlockAt(j.x(), j.y(), j.z()).getState();
                ItemStack it = deserialize(j.item());
                if (!(st instanceof Container cont) || it == null) { failed[0]++; continue; }
                it.setAmount(j.amount());
                boolean add = (j.action() == 0) == rollback;   // entnommene Items beim Rollback zurueck, hineingelegte beim Restore zurueck
                Inventory inv = cont.getInventory();
                if (add) { if (!inv.addItem(it).isEmpty()) failed[0]++; else { doneItems.add(j.id()); itemsDone[0]++; } }
                else { if (!inv.removeItem(it).isEmpty()) failed[0]++; else { doneItems.add(j.id()); itemsDone[0]++; } }
            }
            int rolledValue = rollback ? 1 : 0;
            db.run(c -> {
                markRolled(c, "co_block", doneBlocks, rolledValue);
                markRolled(c, "co_container", doneItems, rolledValue);
            });
            Player online = Bukkit.getPlayer(pid);
            if (online != null) online.sendMessage("§3Co §8» §a" + (rollback ? "Rollback" : "Restore") + " fertig: §f" + done[0] + " §aBlöcke, §f" + itemsDone[0]
                    + " §aItem-Einträge" + (failed[0] > 0 ? " §8(§c" + failed[0] + " übersprungen§8)" : ""));
        }, 1L, 1L);
    }

    private static void markRolled(java.sql.Connection c, String table, List<Long> ids, int value) throws Exception {
        if (ids.isEmpty()) return;
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try (PreparedStatement ps = c.prepareStatement("UPDATE " + table + " SET rolled=? WHERE id=?")) {
            for (long id : ids) { ps.setInt(1, value); ps.setLong(2, id); ps.addBatch(); }
            ps.executeBatch();
            c.commit();
        } finally {
            c.setAutoCommit(auto);
        }
    }

    private void purge(long before, CommandSender notify) {
        db.run(c -> {
            int total = 0;
            for (String t : new String[]{"co_block", "co_container", "co_command"}) {
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + t + " WHERE time<?")) {
                    ps.setLong(1, before);
                    total += ps.executeUpdate();
                }
            }
            int fin = total;
            if (notify != null) Bukkit.getScheduler().runTask(pl, () -> notify.sendMessage("§3Co §8» §7" + fin + " alte Einträge gelöscht."));
        });
    }

    // ------------------------------------------------------------------ Befehl

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!(s instanceof Player p)) { s.sendMessage("Nur im Spiel nutzbar."); return true; }
        if (a.length == 0 || a[0].equalsIgnoreCase("help")) { help(p); return true; }
        String sub = a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "i", "inspect" -> {
                if (!need(p, "inspect")) return true;
                if (inspecting.remove(p.getUniqueId())) p.sendMessage("§3Co §8» §7Inspektor §cdeaktiviert§7.");
                else {
                    inspecting.add(p.getUniqueId());
                    p.sendMessage("§3Co §8» §7Inspektor §aaktiviert§7. §8Linksklick = Block, Rechtsklick = Block daneben bzw. Behälter.");
                }
            }
            case "l", "lookup" -> {
                if (!need(p, "lookup")) return true;
                StringBuilder err = new StringBuilder();
                Filter f = parse(p, a, 1, err, false);
                if (f == null) { p.sendMessage("§3Co §8» §c" + err); return true; }
                lookup(p, f, "§7Lookup");
            }
            case "rb", "rollback", "rs", "restore" -> {
                boolean rb = sub.startsWith("r") && (sub.equals("rb") || sub.equals("rollback"));
                if (!need(p, rb ? "rollback" : "restore")) return true;
                StringBuilder err = new StringBuilder();
                Filter f = parse(p, a, 1, err, true);
                if (f == null) { p.sendMessage("§3Co §8» §c" + err); return true; }
                boolean hasTime = false;
                for (int i = 1; i < a.length; i++) if (a[i].toLowerCase(Locale.ROOT).startsWith("t:")) hasTime = true;
                if (!hasTime) { p.sendMessage("§3Co §8» §cBitte gib eine Zeit an, z.B. §ft:3h§c."); return true; }
                rollback(p, f, rb);
            }
            case "h", "history" -> {
                if (!need(p, "lookup")) return true;
                if (a.length < 2) { p.sendMessage("§3Co §8» §cBenutzung: §f/co history <Spieler> [t:3d]"); return true; }
                List<String> args = new ArrayList<>(List.of("history", "u:" + a[1], "a:all", "r:global"));
                for (int i = 2; i < a.length; i++) args.add(a[i]);
                StringBuilder err = new StringBuilder();
                Filter f = parse(p, args.toArray(new String[0]), 1, err, false);
                if (f == null) { p.sendMessage("§3Co §8» §c" + err); return true; }
                lookup(p, f, "§7Verlauf von §f" + a[1]);
            }
            case "n", "near" -> {
                if (!need(p, "lookup")) return true;
                int r = a.length > 1 && Fmt.isNumber(a[1]) ? Integer.parseInt(a[1]) : 5;
                List<String> args = new ArrayList<>(List.of("near", "r:" + r, "t:1d", "a:block,container"));
                StringBuilder err = new StringBuilder();
                Filter f = parse(p, args.toArray(new String[0]), 1, err, false);
                if (f == null) { p.sendMessage("§3Co §8» §c" + err); return true; }
                lookup(p, f, "§7In der Nähe (r=" + r + ")");
            }
            case "page", "p" -> sendPage(p, a.length > 1 && Fmt.isNumber(a[1]) ? Integer.parseInt(a[1]) : 1);
            case "tp" -> {
                if (!need(p, "lookup") || a.length < 5) return true;
                World w = Bukkit.getWorld(a[1]);
                if (w == null || !Fmt.isNumber(a[2].replace("-", "")) ) { p.sendMessage("§cUngültiges Ziel."); return true; }
                try { p.teleport(new Location(w, Integer.parseInt(a[2]) + 0.5, Integer.parseInt(a[3]), Integer.parseInt(a[4]) + 0.5)); }
                catch (NumberFormatException ex) { p.sendMessage("§cUngültige Koordinaten."); }
            }
            case "purge" -> {
                if (!need(p, "purge")) return true;
                long ms = a.length > 1 && a[1].toLowerCase(Locale.ROOT).startsWith("t:") ? Fmt.parseDuration(a[1].substring(2)) : -1;
                if (ms < 7 * 86_400_000L) { p.sendMessage("§3Co §8» §cBenutzung: §f/co purge t:30d §8(mindestens 7 Tage)"); return true; }
                purge(System.currentTimeMillis() - ms, p);
            }
            case "status" -> p.sendMessage("§3Co §8» §7Warteschlange: §f" + queue.size() + " §8| §7Inspektor: " + (inspecting.contains(p.getUniqueId()) ? "§aan" : "§caus"));
            default -> help(p);
        }
        return true;
    }

    private boolean need(Player p, String node) {
        if (p.hasPermission("power.co." + node) || p.hasPermission("power.co.*")) return true;
        p.sendMessage("§cDazu hast du keine Rechte.");
        return false;
    }

    private void help(Player p) {
        p.sendMessage("§8§m      §r §3§lCo §7- Protokoll §8§m      ");
        p.sendMessage("§f/co inspect §7- Blöcke/Behälter per Klick prüfen");
        p.sendMessage("§f/co lookup u:<Name> t:<Zeit> r:<Radius> a:<Aktion> i:<Material> e:<Material>");
        p.sendMessage("§f/co rollback <wie lookup> §7- Änderungen zurücksetzen (t: Pflicht)");
        p.sendMessage("§f/co restore <wie lookup> §7- Zurückgesetztes wiederherstellen");
        p.sendMessage("§f/co history <Spieler> [t:3d] §7- Blöcke, Kisten und Befehle eines Spielers");
        p.sendMessage("§f/co near [Radius] §7- Aktionen in deiner Nähe");
        p.sendMessage("§8Aktionen: block, break, place, explode, burn, container, command, all");
        p.sendMessage("§8Zeit: 30m, 12h, 3d, 1w  |  Radius: r:10 oder r:global");
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) out.addAll(List.of("inspect", "lookup", "rollback", "restore", "history", "near", "page", "purge", "status", "help"));
        else if (a.length >= 2 && List.of("lookup", "rollback", "restore", "l", "rb", "rs").contains(a[0].toLowerCase(Locale.ROOT))) {
            out.addAll(List.of("u:", "t:1h", "t:3d", "r:10", "r:30", "a:block", "a:break", "a:place", "a:container", "a:command", "a:all", "i:", "e:"));
        } else if (a.length == 2 && (a[0].equalsIgnoreCase("history") || a[0].equalsIgnoreCase("h"))) {
            for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
        }
        String cur = a[a.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(x -> !x.toLowerCase(Locale.ROOT).startsWith(cur));
        return out;
    }
}
