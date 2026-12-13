package de.power.ext;

import de.power.Lang;
import de.power.Power;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Bans, Mutes, Kicks, Historie und IP-basierte Erkennung moeglicher Zweitaccounts.
 *
 * Wichtig: Gleiche IP-Adressen fuehren NIE automatisch zu einem Ban - sie werden nur angezeigt.
 * IP-Adressen selbst werden nirgends angezeigt, nur die Accounts, die sich eine Adresse teilen.
 */
public final class PunishManager implements Listener {

    public static final String BAN = "BAN", MUTE = "MUTE", KICK = "KICK";

    public record Punishment(long id, UUID uuid, String name, String type, String reason, String modName,
                             long created, long expires, boolean active, String removedBy, long removedAt) {
        public boolean permanent() { return expires <= 0; }
        public boolean expired() { return expires > 0 && System.currentTimeMillis() >= expires; }
    }

    public record Alt(UUID uuid, String name, long lastSeen) { }

    private final Power pl;
    private final Db db;
    private final Map<UUID, Punishment> bans = new ConcurrentHashMap<>();
    private final Map<UUID, Punishment> mutes = new ConcurrentHashMap<>();
    private final Map<String, UUID> nameIndex = new ConcurrentHashMap<>();
    private final Map<UUID, String> names = new ConcurrentHashMap<>();

    public PunishManager(Power pl, Db db) {
        this.pl = pl;
        this.db = db;
    }

    public static String[] schema() {
        return new String[]{
                "CREATE TABLE IF NOT EXISTS punishments(id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT NOT NULL, name TEXT, type TEXT NOT NULL, reason TEXT, "
                        + "mod_name TEXT, created INTEGER, expires INTEGER DEFAULT 0, active INTEGER DEFAULT 1, removed_by TEXT, removed_at INTEGER DEFAULT 0, removed_reason TEXT)",
                "CREATE INDEX IF NOT EXISTS idx_pun_uuid ON punishments(uuid)",
                "CREATE TABLE IF NOT EXISTS pl_players(uuid TEXT PRIMARY KEY, name TEXT, first_seen INTEGER, last_seen INTEGER)",
                "CREATE INDEX IF NOT EXISTS idx_pl_name ON pl_players(name COLLATE NOCASE)",
                "CREATE TABLE IF NOT EXISTS pl_ips(uuid TEXT NOT NULL, ip TEXT NOT NULL, first INTEGER, last INTEGER, PRIMARY KEY(uuid, ip))",
                "CREATE INDEX IF NOT EXISTS idx_ips_ip ON pl_ips(ip)"
        };
    }

    /** Laedt aktive Strafen und die Namensliste (beim Start, blockierend). */
    public void load() throws Exception {
        db.queryNow(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT id,uuid,name,type,reason,mod_name,created,expires,active,removed_by,removed_at FROM punishments WHERE active=1 AND type IN ('BAN','MUTE')");
                 ResultSet r = ps.executeQuery()) {
                while (r.next()) {
                    Punishment p = read(r);
                    if (p.expired()) continue;
                    (BAN.equals(p.type()) ? bans : mutes).put(p.uuid(), p);
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT uuid,name FROM pl_players"); ResultSet r = ps.executeQuery()) {
                while (r.next()) {
                    try {
                        UUID id = UUID.fromString(r.getString(1));
                        String n = r.getString(2);
                        if (n != null) { names.put(id, n); nameIndex.put(n.toLowerCase(Locale.ROOT), id); }
                    } catch (IllegalArgumentException ignored) { }
                }
            }
            return null;
        });
    }

    private static Punishment read(ResultSet r) throws Exception {
        return new Punishment(r.getLong(1), UUID.fromString(r.getString(2)), r.getString(3), r.getString(4), r.getString(5),
                r.getString(6), r.getLong(7), r.getLong(8), r.getInt(9) == 1, r.getString(10), r.getLong(11));
    }

    // ------------------------------------------------------------------ Spieler finden

    public UUID resolve(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online.getUniqueId();
        UUID id = nameIndex.get(name.toLowerCase(Locale.ROOT));
        if (id != null) return id;
        @SuppressWarnings("deprecation") OfflinePlayer off = Bukkit.getOfflinePlayer(name);
        return off.hasPlayedBefore() ? off.getUniqueId() : null;
    }

    public String nameOf(UUID id) {
        String n = names.get(id);
        if (n != null) return n;
        Player p = Bukkit.getPlayer(id);
        if (p != null) return p.getName();
        OfflinePlayer off = Bukkit.getOfflinePlayer(id);
        return off.getName() != null ? off.getName() : id.toString().substring(0, 8);
    }

    public Collection<String> knownNames() { return names.values(); }

    // ------------------------------------------------------------------ Strafen verhaengen

    /** @param durationMs 0 = dauerhaft */
    public void punish(CommandSender mod, UUID target, String type, String reason, long durationMs) {
        String name = nameOf(target);
        long now = System.currentTimeMillis();
        long expires = durationMs > 0 ? now + durationMs : 0;
        boolean active = !KICK.equals(type);
        Punishment p = new Punishment(0, target, name, type, reason, mod.getName(), now, expires, active, null, 0);
        if (BAN.equals(type)) bans.put(target, p);
        else if (MUTE.equals(type)) mutes.put(target, p);
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO punishments(uuid,name,type,reason,mod_name,created,expires,active) VALUES(?,?,?,?,?,?,?,?)")) {
                ps.setString(1, target.toString()); ps.setString(2, name); ps.setString(3, type); ps.setString(4, reason);
                ps.setString(5, mod.getName()); ps.setLong(6, now); ps.setLong(7, expires); ps.setInt(8, active ? 1 : 0);
                ps.executeUpdate();
            }
        });
        Player online = Bukkit.getPlayer(target);
        if (online != null) {
            if (BAN.equals(type) || KICK.equals(type)) {
                String screen = BAN.equals(type) ? banScreen(p) : kickScreen(p);
                Bukkit.getScheduler().runTask(pl, () -> online.kickPlayer(screen));
            } else if (MUTE.equals(type)) {
                online.sendMessage(Lang.tr(online, "§8[§cMute§8] §cDu wurdest stummgeschaltet. §7Grund: §f" + reason
                        + (expires > 0 ? " §8(§7" + Fmt.duration(durationMs) + "§8)" : " §8(§7dauerhaft§8)")));
            }
        }
        // Team informieren
        String line = "§8[§cMod§8] §e" + mod.getName() + " §7hat §f" + name + " §7" + verb(type, expires > 0) + "§7. §8(§7" + reason + "§8)";
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff.hasPermission("power.mod.notify") && !staff.equals(mod)) staff.sendMessage(Lang.tr(staff, line));
        }
        Bukkit.getConsoleSender().sendMessage(line);
    }

    private static String verb(String type, boolean temp) {
        return switch (type) {
            case BAN -> temp ? "temporär gebannt" : "permanent gebannt";
            case MUTE -> temp ? "temporär gemutet" : "permanent gemutet";
            default -> "gekickt";
        };
    }

    /** @return true, wenn etwas aufgehoben wurde */
    public boolean lift(CommandSender mod, UUID target, String type) {
        Map<UUID, Punishment> map = BAN.equals(type) ? bans : mutes;
        Punishment old = map.remove(target);
        long now = System.currentTimeMillis();
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE punishments SET active=0, removed_by=?, removed_at=? WHERE uuid=? AND type=? AND active=1")) {
                ps.setString(1, mod.getName()); ps.setLong(2, now); ps.setString(3, target.toString()); ps.setString(4, type);
                ps.executeUpdate();
            }
        });
        if (old != null && MUTE.equals(type)) {
            Player online = Bukkit.getPlayer(target);
            if (online != null) online.sendMessage(Lang.tr(online, "§8[§aMute§8] §aDu wurdest wieder entmutet."));
        }
        return old != null;
    }

    public Punishment activeBan(UUID id) {
        Punishment p = bans.get(id);
        if (p != null && p.expired()) { bans.remove(id); expireInDb(id, BAN); return null; }
        return p;
    }

    public Punishment activeMute(UUID id) {
        Punishment p = mutes.get(id);
        if (p != null && p.expired()) { mutes.remove(id); expireInDb(id, MUTE); return null; }
        return p;
    }

    private void expireInDb(UUID id, String type) {
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE punishments SET active=0, removed_by='(abgelaufen)', removed_at=? WHERE uuid=? AND type=? AND active=1 AND expires>0 AND expires<=?")) {
                ps.setLong(1, System.currentTimeMillis()); ps.setString(2, id.toString()); ps.setString(3, type); ps.setLong(4, System.currentTimeMillis());
                ps.executeUpdate();
            }
        });
    }

    // ------------------------------------------------------------------ Abfragen

    public void history(UUID id, Consumer<List<Punishment>> cb) {
        db.query(c -> {
            List<Punishment> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT id,uuid,name,type,reason,mod_name,created,expires,active,removed_by,removed_at FROM punishments WHERE uuid=? ORDER BY id DESC")) {
                ps.setString(1, id.toString());
                try (ResultSet r = ps.executeQuery()) { while (r.next()) out.add(read(r)); }
            }
            return out;
        }, res -> cb.accept(res == null ? List.of() : res));
    }

    /** {erster Login, letzter Login} in Millisekunden (0, wenn unbekannt). */
    public void seen(UUID id, Consumer<long[]> cb) {
        db.query(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT first_seen,last_seen FROM pl_players WHERE uuid=?")) {
                ps.setString(1, id.toString());
                try (ResultSet r = ps.executeQuery()) { if (r.next()) return new long[]{r.getLong(1), r.getLong(2)}; }
            }
            return new long[]{0, 0};
        }, res -> cb.accept(res == null ? new long[]{0, 0} : res));
    }

    /** Accounts, die sich mindestens eine IP-Adresse mit {@code id} geteilt haben. */
    public void alts(UUID id, Consumer<List<Alt>> cb) {
        db.query(c -> altsOf(c, id), res -> cb.accept(res == null ? List.of() : res));
    }

    private static List<Alt> altsOf(java.sql.Connection c, UUID id) throws Exception {
        List<Alt> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT p.uuid, p.name, MAX(p.last_seen) FROM pl_ips a JOIN pl_ips b ON a.ip=b.ip AND b.uuid<>a.uuid "
                + "JOIN pl_players p ON p.uuid=b.uuid WHERE a.uuid=? GROUP BY p.uuid ORDER BY MAX(p.last_seen) DESC")) {
            ps.setString(1, id.toString());
            try (ResultSet r = ps.executeQuery()) {
                while (r.next()) out.add(new Alt(UUID.fromString(r.getString(1)), r.getString(2), r.getLong(3)));
            }
        }
        return out;
    }

    /** Alle Gruppen von Accounts, die zusammenhaengen (gleiche IP), nach Groesse sortiert. */
    public void altGroups(Consumer<List<List<Alt>>> cb) {
        db.query(c -> {
            Map<String, String> parent = new HashMap<>();
            Map<String, Alt> info = new HashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT ip, GROUP_CONCAT(uuid) FROM pl_ips GROUP BY ip HAVING COUNT(DISTINCT uuid)>1");
                 ResultSet r = ps.executeQuery()) {
                while (r.next()) {
                    String[] ids = r.getString(2).split(",");
                    for (String x : ids) parent.putIfAbsent(x, x);
                    for (int i = 1; i < ids.length; i++) union(parent, ids[0], ids[i]);
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT uuid,name,last_seen FROM pl_players"); ResultSet r = ps.executeQuery()) {
                while (r.next()) if (parent.containsKey(r.getString(1)))
                    info.put(r.getString(1), new Alt(UUID.fromString(r.getString(1)), r.getString(2), r.getLong(3)));
            }
            Map<String, List<Alt>> groups = new HashMap<>();
            for (String id : parent.keySet()) {
                Alt a = info.get(id);
                if (a == null) continue;
                groups.computeIfAbsent(find(parent, id), k -> new ArrayList<>()).add(a);
            }
            List<List<Alt>> out = new ArrayList<>();
            for (List<Alt> g : groups.values()) {
                if (g.size() < 2) continue;
                g.sort(Comparator.comparingLong(Alt::lastSeen).reversed());
                out.add(g);
            }
            out.sort((a, b) -> b.size() - a.size());
            return out;
        }, res -> cb.accept(res == null ? List.of() : res));
    }

    private static String find(Map<String, String> p, String x) {
        while (!p.get(x).equals(x)) { p.put(x, p.get(p.get(x))); x = p.get(x); }
        return x;
    }

    private static void union(Map<String, String> p, String a, String b) {
        String ra = find(p, a), rb = find(p, b);
        if (!ra.equals(rb)) p.put(ra, rb);
    }

    // ------------------------------------------------------------------ Texte

    public String banScreen(Punishment p) {
        List<String> lines = pl.getConfig().getStringList("punish.ban-screen");
        if (lines.isEmpty()) lines = List.of("&c&lDu wurdest gebannt!", "", "&7Grund: &f%reason%", "&7Dauer: &f%duration%", "&7Gebannt von: &f%by%", "", "&8Einspruch: &7%appeal%");
        String duration = p.permanent() ? "permanent" : "bis " + Fmt.dateTime(p.expires()) + " (noch " + Fmt.duration(p.expires() - System.currentTimeMillis()) + ")";
        StringBuilder sb = new StringBuilder();
        for (String l : lines) {
            sb.append(Fmt.color(l.replace("%reason%", p.reason()).replace("%duration%", duration).replace("%by%", p.modName())
                    .replace("%appeal%", pl.getConfig().getString("punish.appeal", "Discord des Servers")))).append('\n');
        }
        return sb.toString().trim();
    }

    private String kickScreen(Punishment p) {
        return Fmt.color("&c&lDu wurdest gekickt!\n\n&7Grund: &f" + p.reason() + "\n&7Von: &f" + p.modName());
    }

    // ------------------------------------------------------------------ Events

    @EventHandler(priority = EventPriority.NORMAL)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        UUID id = e.getUniqueId();
        String ip = e.getAddress() == null ? null : e.getAddress().getHostAddress();
        recordLogin(id, e.getName(), ip);
        Punishment ban = activeBan(id);
        if (ban != null) e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, banScreen(ban));
    }

    private void recordLogin(UUID id, String name, String ip) {
        names.put(id, name);
        nameIndex.put(name.toLowerCase(Locale.ROOT), id);
        long now = System.currentTimeMillis();
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO pl_players(uuid,name,first_seen,last_seen) VALUES(?,?,?,?) "
                    + "ON CONFLICT(uuid) DO UPDATE SET name=excluded.name, last_seen=excluded.last_seen")) {
                ps.setString(1, id.toString()); ps.setString(2, name); ps.setLong(3, now); ps.setLong(4, now);
                ps.executeUpdate();
            }
            if (ip != null) {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO pl_ips(uuid,ip,first,last) VALUES(?,?,?,?) ON CONFLICT(uuid,ip) DO UPDATE SET last=excluded.last")) {
                    ps.setString(1, id.toString()); ps.setString(2, ip); ps.setLong(3, now); ps.setLong(4, now);
                    ps.executeUpdate();
                }
            }
        });
    }

    /** Letzter Zeitpunkt wird beim Verlassen aktualisiert (fuer "zuletzt online"). */
    public void touch(UUID id) {
        long now = System.currentTimeMillis();
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE pl_players SET last_seen=? WHERE uuid=?")) {
                ps.setLong(1, now); ps.setString(2, id.toString());
                ps.executeUpdate();
            }
        });
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (!pl.getConfig().getBoolean("punish.alt-alert", true)) return;
        Player joined = e.getPlayer();
        // kurz warten, bis der Login-Eintrag geschrieben ist
        Bukkit.getScheduler().runTaskLater(pl, () -> alts(joined.getUniqueId(), list -> {
            if (list.isEmpty()) return;
            StringBuilder sb = new StringBuilder();
            for (Alt a : list) {
                if (sb.length() > 0) sb.append("§7, ");
                sb.append(activeBan(a.uuid()) != null ? "§c" : "§f").append(a.name());
            }
            String msg = "§8[§eAlt§8] §f" + joined.getName() + " §7teilt sich eine IP mit: " + sb + " §8(nur ein Hinweis, kein Beweis)";
            for (Player staff : Bukkit.getOnlinePlayers()) {
                if (staff.hasPermission("power.mod.notify")) staff.sendMessage(Lang.tr(staff, msg));
            }
        }), 40L);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent e) {
        Punishment m = activeMute(e.getPlayer().getUniqueId());
        if (m == null) return;
        e.setCancelled(true);
        e.getPlayer().sendMessage(Lang.tr(e.getPlayer(), "§8[§cMute§8] §cDu bist stummgeschaltet. §7Grund: §f" + m.reason()
                + (m.permanent() ? " §8(§7dauerhaft§8)" : " §8(§7noch " + Fmt.duration(m.expires() - System.currentTimeMillis()) + "§8)")));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Punishment m = activeMute(e.getPlayer().getUniqueId());
        if (m == null) return;
        String cmd = e.getMessage().substring(1).toLowerCase(Locale.ROOT).trim();
        if (cmd.startsWith("minecraft:")) cmd = cmd.substring(10);
        for (String blocked : pl.getConfig().getStringList("punish.mute-blocked-commands")) {
            String b = blocked.toLowerCase(Locale.ROOT).trim();
            if (cmd.equals(b) || cmd.startsWith(b + " ")) {
                e.setCancelled(true);
                e.getPlayer().sendMessage(Lang.tr(e.getPlayer(), "§8[§cMute§8] §cDu bist stummgeschaltet und kannst diesen Befehl nicht nutzen."));
                return;
            }
        }
    }
}
