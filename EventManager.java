package de.power.ext;

import de.power.Lang;
import de.power.Power;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Event-Panel: starten, stoppen, planen (Startzeit/Endzeit/Dauer) und bearbeiten. */
public final class EventManager implements Listener, TabExecutor {

    private final Power pl;
    private final BossBars bars;
    private final Map<String, GameEvent> events = new LinkedHashMap<>();
    private final File file;
    private YamlConfiguration state;
    private boolean dirty;

    public EventManager(Power pl, BossBars bars) {
        this.pl = pl;
        this.bars = bars;
        this.file = new File(pl.getDataFolder(), "events.yml");
    }

    public void register(GameEvent ev) { events.put(ev.id, ev); }

    public Collection<GameEvent> all() { return events.values(); }

    public GameEvent get(String id) { return events.get(id.toLowerCase(Locale.ROOT)); }

    public boolean isActive(String id) { GameEvent e = get(id); return e != null && e.active; }

    public BossBars bars() { return bars; }

    // ------------------------------------------------------------------ Start / Stop

    public void start() {
        state = YamlConfiguration.loadConfiguration(file);
        for (GameEvent ev : events.values()) {
            String p = "events." + ev.id + ".";
            ev.active = state.getBoolean(p + "active");
            ev.startedAt = state.getLong(p + "started");
            ev.endAt = state.getLong(p + "end");
            ev.scheduled = state.getLong(p + "scheduled");
            ev.duration = state.getLong(p + "duration");
            try { ev.onEnable(); } catch (Throwable t) { pl.getLogger().log(java.util.logging.Level.SEVERE, "Event " + ev.id + " konnte nicht gestartet werden", t); }
        }
        Bukkit.getScheduler().runTaskTimer(pl, this::tick, 40L, 20L);
        Bukkit.getScheduler().runTaskTimer(pl, () -> { if (dirty) save(); }, 20L * 30, 20L * 30);
    }

    public void stop() {
        for (GameEvent ev : events.values()) {
            try { ev.onDisable(); } catch (Throwable t) { pl.getLogger().log(java.util.logging.Level.WARNING, "Event " + ev.id, t); }
        }
        save();
    }

    public void save() {
        if (state == null) return;
        for (GameEvent ev : events.values()) {
            String p = "events." + ev.id + ".";
            state.set(p + "active", ev.active);
            state.set(p + "started", ev.startedAt);
            state.set(p + "end", ev.endAt);
            state.set(p + "scheduled", ev.scheduled);
            state.set(p + "duration", ev.duration);
        }
        try { state.save(file); dirty = false; } catch (IOException e) { pl.getLogger().warning("events.yml konnte nicht gespeichert werden: " + e.getMessage()); }
    }

    public void markDirty() { dirty = true; }

    public String data(String id, String key, String def) {
        return state == null ? def : state.getString("events." + id + ".data." + key, def);
    }

    public void setData(String id, String key, String value) {
        if (state == null) return;
        state.set("events." + id + ".data." + key, value);
        dirty = true;
    }

    /** @param durationMs 0 = unbegrenzt */
    public void startEvent(GameEvent ev, long durationMs) {
        if (ev.active) return;
        long now = System.currentTimeMillis();
        ev.active = true;
        ev.startedAt = now;
        ev.endAt = durationMs > 0 ? now + durationMs : 0;
        ev.scheduled = 0;
        ev.duration = durationMs;
        try { ev.onStart(); } catch (Throwable t) { pl.getLogger().log(java.util.logging.Level.SEVERE, "Event " + ev.id + " onStart", t); }
        announce(ev, true);
        save();
    }

    public void stopEvent(GameEvent ev) {
        if (!ev.active) return;
        ev.active = false;
        ev.endAt = 0;
        try { ev.onStop(); } catch (Throwable t) { pl.getLogger().log(java.util.logging.Level.SEVERE, "Event " + ev.id + " onStop", t); }
        BossBars.Bar b = bars.get("event-" + ev.id);
        if (b != null) bars.hide(b);
        announce(ev, false);
        save();
    }

    private void announce(GameEvent ev, boolean started) {
        if (!pl.getConfig().getBoolean("events.announce", true)) return;
        String name = Fmt.color(ev.name());
        for (Player p : Bukkit.getOnlinePlayers()) {
            String line = started
                    ? "§8[§6Event§8] §e" + name + " §7hat begonnen!" + (ev.endAt > 0 ? " §8(§7" + Fmt.duration(ev.endAt - System.currentTimeMillis()) + "§8)" : "") + " §7Öffnen mit §f" + ev.command()
                    : "§8[§6Event§8] §e" + name + " §7ist beendet. Danke fürs Mitmachen!";
            p.sendMessage(Lang.tr(p, line));
            if (started) p.sendTitle(name, Lang.tr(p, "§7" + (ev.command().isEmpty() ? "" : ev.command())), 10, 50, 20);
        }
    }

    // ------------------------------------------------------------------ Takt

    private void tick() {
        long now = System.currentTimeMillis();
        for (GameEvent ev : events.values()) {
            try {
                if (!ev.active && ev.scheduled > 0 && now >= ev.scheduled) startEvent(ev, ev.duration);
                else if (ev.active && ev.endAt > 0 && now >= ev.endAt) stopEvent(ev);
                if (ev.active) ev.onTick();
                updateBar(ev);
            } catch (Throwable t) {
                pl.getLogger().log(java.util.logging.Level.WARNING, "Event-Takt " + ev.id, t);
            }
        }
    }

    private void updateBar(GameEvent ev) {
        String text = ev.active ? ev.barText() : "";
        BossBars.Bar b = bars.get("event-" + ev.id);
        if (text == null || text.isEmpty() || !ev.active) {
            if (b != null && b.visible) bars.hide(b);
            return;
        }
        boolean fresh = b == null;
        if (b == null) b = bars.temp("event-" + ev.id);
        long rem = ev.remaining();
        b.text = text + (rem >= 0 ? " &8| &f" + Fmt.duration(rem) : "");
        b.color = ev.barColor();
        b.bold = true;
        b.rainbow = pl.getConfig().getBoolean("events.rainbow-bars", true);
        b.progress = ev.endAt > 0 && ev.endAt > ev.startedAt ? Math.max(0, Math.min(1, (double) rem / (ev.endAt - ev.startedAt))) : 1.0;
        if (!b.visible || fresh) bars.show(b);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        for (GameEvent ev : events.values()) {
            if (!ev.active) continue;
            Bukkit.getScheduler().runTaskLater(pl, () -> { if (e.getPlayer().isOnline()) ev.onJoin(e.getPlayer()); }, 60L);
        }
    }

    // ------------------------------------------------------------------ Zeiteingabe

    private static final ZoneId ZONE = ZoneId.systemDefault();

    /** "in 2h", "+30m", "18:00", "24.12.2026 18:00", "2026-12-24 18:00", "24.12. 18:00" -> Zeitpunkt; -1 = ungueltig. */
    public static long parseWhen(String in) {
        if (in == null) return -1;
        String s = in.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("in ")) s = s.substring(3).trim();
        if (s.startsWith("+")) s = s.substring(1);
        long rel = Fmt.parseDuration(s);
        if (rel > 0) return System.currentTimeMillis() + rel;
        try {
            if (s.matches("\\d{1,2}:\\d{2}")) {
                LocalTime t = LocalTime.parse(s.length() == 4 ? "0" + s : s);
                LocalDateTime dt = LocalDate.now(ZONE).atTime(t);
                if (dt.atZone(ZONE).toInstant().toEpochMilli() <= System.currentTimeMillis()) dt = dt.plusDays(1);
                return dt.atZone(ZONE).toInstant().toEpochMilli();
            }
            for (String pattern : new String[]{"dd.MM.yyyy HH:mm", "yyyy-MM-dd HH:mm", "d.M.yyyy H:mm"}) {
                try { return LocalDateTime.parse(s, DateTimeFormatter.ofPattern(pattern)).atZone(ZONE).toInstant().toEpochMilli(); }
                catch (Exception ignored) { }
            }
            if (s.matches("\\d{1,2}\\.\\d{1,2}\\.? \\d{1,2}:\\d{2}")) {
                String[] parts = s.split(" ");
                String[] d = parts[0].replaceAll("\\.$", "").split("\\.");
                LocalTime t = LocalTime.parse(parts[1].length() == 4 ? "0" + parts[1] : parts[1]);
                LocalDateTime dt = LocalDate.of(LocalDate.now(ZONE).getYear(), Integer.parseInt(d[1]), Integer.parseInt(d[0])).atTime(t);
                return dt.atZone(ZONE).toInstant().toEpochMilli();
            }
        } catch (Exception ignored) { }
        return -1;
    }

    // ------------------------------------------------------------------ Befehl

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        boolean admin = s.hasPermission("power.events.admin");
        if (a.length == 0) {
            if (s instanceof Player p) new EventsMenu(pl, this, p, null).open();
            else list(s);
            return true;
        }
        String sub = a[0].toLowerCase(Locale.ROOT);
        if (sub.equals("list")) { list(s); return true; }
        if (!admin) { s.sendMessage(Lang.tr(s, "§8[§6Event§8] §cDazu hast du keine Rechte.")); return true; }
        if (a.length < 2) { s.sendMessage("§8[§6Event§8] §7/events <start|stop|schedule> <Event> ..."); return true; }
        GameEvent ev = get(a[1]);
        if (ev == null) { s.sendMessage("§8[§6Event§8] §cUnbekanntes Event. §7Verfügbar: §f" + String.join(", ", events.keySet())); return true; }
        switch (sub) {
            case "start" -> {
                long dur = a.length > 2 ? Fmt.parseDuration(a[2]) : ev.duration;
                if (a.length > 2 && dur <= 0 && !a[2].equalsIgnoreCase("unbegrenzt")) { s.sendMessage("§8[§6Event§8] §cUngültige Dauer (z.B. 7d, 12h)."); return true; }
                if (ev.active) { s.sendMessage("§8[§6Event§8] §cDas Event läuft bereits."); return true; }
                startEvent(ev, Math.max(0, dur));
                s.sendMessage("§8[§6Event§8] §a" + Fmt.plain(ev.name()) + " gestartet.");
            }
            case "stop" -> {
                if (!ev.active) { s.sendMessage("§8[§6Event§8] §cDas Event läuft nicht."); return true; }
                stopEvent(ev);
                s.sendMessage("§8[§6Event§8] §7" + Fmt.plain(ev.name()) + " gestoppt.");
            }
            case "schedule" -> {
                if (a.length < 3) { s.sendMessage("§8[§6Event§8] §c/events schedule <Event> <wann> [Dauer]  §7(wann: 18:00, 24.12.2026 18:00, in 2h)"); return true; }
                int end = a.length;
                long dur = ev.duration;
                if (a.length > 3 && Fmt.parseDuration(a[a.length - 1]) > 0 && !a[a.length - 1].contains(":")) { dur = Fmt.parseDuration(a[a.length - 1]); end = a.length - 1; }
                long when = parseWhen(String.join(" ", Arrays.copyOfRange(a, 2, end)));
                if (when <= System.currentTimeMillis()) { s.sendMessage("§8[§6Event§8] §cUngültige oder vergangene Zeit."); return true; }
                ev.scheduled = when; ev.duration = dur; save();
                s.sendMessage("§8[§6Event§8] §7Start geplant für §f" + Fmt.dateTime(when) + (dur > 0 ? " §7(Dauer " + Fmt.duration(dur) + ")" : ""));
            }
            default -> s.sendMessage("§8[§6Event§8] §7/events <start|stop|schedule|list>");
        }
        return true;
    }

    private void list(CommandSender s) {
        s.sendMessage(Lang.tr(s, "§8§m      §r §6§lEvents §8§m      "));
        for (GameEvent ev : events.values()) {
            String st = ev.active ? "§aaktiv" + (ev.endAt > 0 ? " §8(noch " + Fmt.duration(ev.remaining()) + ")" : "")
                    : ev.scheduled > 0 ? "§egeplant §8(" + Fmt.dateTime(ev.scheduled) + ")" : "§7inaktiv";
            s.sendMessage(Lang.tr(s, "§e" + Fmt.plain(ev.name()) + " §8- " + st + " §8- §7" + ev.command()));
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) out.addAll(List.of("list", "start", "stop", "schedule"));
        else if (a.length == 2) out.addAll(events.keySet());
        else if (a.length == 3 && a[0].equalsIgnoreCase("start")) out.addAll(List.of("1d", "7d", "14d", "24d", "30d", "unbegrenzt"));
        String cur = a[a.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(x -> !x.toLowerCase(Locale.ROOT).startsWith(cur));
        return out;
    }

    /** Hilfsfunktion fuer Menues. */
    public ConfigurationSection stateSection(String id) { return state == null ? null : state.getConfigurationSection("events." + id); }
}
