package de.power.ext;

import de.power.Lang;
import de.power.Power;
import org.bukkit.Bukkit;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * Bossbar-Maker: eigene Bossbars mit Farbcodes, Hex, fettem Text, Regenbogen-Animation, Farbwechsel und Timer.
 * Wird auch von den Events (Advent, Treasure Hunt, Sommer Splash) fuer deren Leisten benutzt.
 */
public final class BossBars implements Listener, TabExecutor {

    private static final BarColor[] CYCLE = {BarColor.RED, BarColor.YELLOW, BarColor.GREEN, BarColor.BLUE, BarColor.PURPLE, BarColor.PINK, BarColor.WHITE};

    public static final class Bar {
        public final String id;
        public String text = "&6Neue Bossbar";
        public BarColor color = BarColor.YELLOW;
        public BarStyle style = BarStyle.SOLID;
        public double progress = 1.0;
        public boolean bold, rainbow, cycle, visible, temp;
        public String permission = "";
        long endAt, duration;
        BossBar bukkit;

        Bar(String id) { this.id = id; }
    }

    private final Power pl;
    private final Map<String, Bar> bars = new LinkedHashMap<>();
    private final File file;
    private double phase = 0;
    private int tick = 0;

    public BossBars(Power pl) {
        this.pl = pl;
        this.file = new File(pl.getDataFolder(), "bossbars.yml");
    }

    // ------------------------------------------------------------------ Laden / Speichern

    public void start() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = y.getConfigurationSection("bars");
        if (sec != null) {
            for (String id : sec.getKeys(false)) {
                ConfigurationSection s = sec.getConfigurationSection(id);
                if (s == null) continue;
                Bar b = new Bar(id);
                b.text = s.getString("text", b.text);
                b.color = parse(BarColor.class, s.getString("color"), BarColor.YELLOW);
                b.style = parse(BarStyle.class, s.getString("style"), BarStyle.SOLID);
                b.progress = Math.max(0, Math.min(1, s.getDouble("progress", 1.0)));
                b.bold = s.getBoolean("bold");
                b.rainbow = s.getBoolean("rainbow");
                b.cycle = s.getBoolean("cycle");
                b.visible = s.getBoolean("visible");
                b.permission = s.getString("permission", "");
                bars.put(id.toLowerCase(Locale.ROOT), b);
            }
        }
        Bukkit.getScheduler().runTaskTimer(pl, this::animate, 4L, 2L);
        for (Bar b : bars.values()) if (b.visible) refreshViewers(b);
    }

    public void stop() {
        save();
        for (Bar b : bars.values()) if (b.bukkit != null) { b.bukkit.removeAll(); b.bukkit = null; }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Bar b : bars.values()) {
            if (b.temp) continue;
            String p = "bars." + b.id + ".";
            y.set(p + "text", b.text);
            y.set(p + "color", b.color.name());
            y.set(p + "style", b.style.name());
            y.set(p + "progress", b.progress);
            y.set(p + "bold", b.bold);
            y.set(p + "rainbow", b.rainbow);
            y.set(p + "cycle", b.cycle);
            y.set(p + "visible", b.visible);
            y.set(p + "permission", b.permission);
        }
        try { y.save(file); } catch (IOException e) { pl.getLogger().warning("bossbars.yml konnte nicht gespeichert werden: " + e.getMessage()); }
    }

    private static <E extends Enum<E>> E parse(Class<E> c, String s, E def) {
        if (s == null) return def;
        try { return Enum.valueOf(c, s.toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException e) { return def; }
    }

    // ------------------------------------------------------------------ API

    public Collection<Bar> all() { return bars.values(); }

    public Bar get(String id) { return bars.get(id.toLowerCase(Locale.ROOT)); }

    public Bar create(String id, boolean temp) {
        Bar b = new Bar(id.toLowerCase(Locale.ROOT));
        b.temp = temp;
        bars.put(b.id, b);
        return b;
    }

    /** Temporaere Leiste (z.B. fuer ein Event) holen oder anlegen. */
    public Bar temp(String id) {
        Bar b = get(id);
        return b != null ? b : create(id, true);
    }

    public void show(Bar b) { b.visible = true; refreshViewers(b); }

    public void hide(Bar b) { b.visible = false; refreshViewers(b); }

    public void delete(String id) {
        Bar b = bars.remove(id.toLowerCase(Locale.ROOT));
        if (b != null && b.bukkit != null) { b.bukkit.removeAll(); b.bukkit = null; }
    }

    /** Setzt einen Countdown: der Balken wird kleiner und die Leiste verschwindet danach. */
    public void timer(Bar b, long ms) {
        b.duration = ms;
        b.endAt = ms > 0 ? System.currentTimeMillis() + ms : 0;
        b.progress = 1.0;
    }

    private boolean canSee(Bar b, Player p) {
        return b.permission == null || b.permission.isBlank() || p.hasPermission(b.permission);
    }

    /** Bossbar-Objekt anlegen/entfernen und die Zuschauer abgleichen. */
    public void refreshViewers(Bar b) {
        if (!b.visible) {
            if (b.bukkit != null) { b.bukkit.removeAll(); b.bukkit.setVisible(false); b.bukkit = null; }
            return;
        }
        if (b.bukkit == null) b.bukkit = Bukkit.createBossBar("", b.color, b.style);
        b.bukkit.setVisible(true);
        for (Player p : Bukkit.getOnlinePlayers()) {
            boolean should = canSee(b, p);
            if (should && !b.bukkit.getPlayers().contains(p)) b.bukkit.addPlayer(p);
            else if (!should && b.bukkit.getPlayers().contains(p)) b.bukkit.removePlayer(p);
        }
        render(b);
    }

    private void render(Bar b) {
        if (b.bukkit == null) return;
        String title;
        if (b.rainbow) title = Fmt.rainbow(Fmt.plain(b.text), phase, b.bold || b.text.toLowerCase(Locale.ROOT).contains("&l") ? "§l" : "");
        else {
            title = Fmt.color(b.text);
            if (b.bold) title = Fmt.boldify(title);
        }
        b.bukkit.setTitle(title);
        b.bukkit.setProgress(Math.max(0, Math.min(1, b.progress)));
        b.bukkit.setStyle(b.style);
        b.bukkit.setColor(b.cycle ? CYCLE[((int) (phase * CYCLE.length * 3)) % CYCLE.length] : b.color);
    }

    private void animate() {
        phase = (phase + 0.015) % 1.0;
        tick++;
        long now = System.currentTimeMillis();
        for (Iterator<Bar> it = bars.values().iterator(); it.hasNext(); ) {
            Bar b = it.next();
            if (!b.visible || b.bukkit == null) continue;
            if (b.endAt > 0) {
                long left = b.endAt - now;
                if (left <= 0) {
                    b.endAt = 0; b.visible = false;
                    if (b.bukkit != null) { b.bukkit.removeAll(); b.bukkit = null; }
                    if (b.temp) it.remove();
                    continue;
                }
                b.progress = Math.max(0, Math.min(1, (double) left / Math.max(1, b.duration)));
            }
            // Nur animierte Leisten jedes Mal neu zeichnen, statische alle ~2 Sekunden
            if (b.rainbow || b.cycle || b.endAt > 0 || tick % 20 == 0) render(b);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Bukkit.getScheduler().runTaskLater(pl, () -> {
            for (Bar b : bars.values()) if (b.visible && b.bukkit != null && canSee(b, e.getPlayer())) b.bukkit.addPlayer(e.getPlayer());
            for (Bar b : bars.values()) if (b.visible && b.bukkit == null) refreshViewers(b);
        }, 20L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        for (Bar b : bars.values()) if (b.bukkit != null) b.bukkit.removePlayer(e.getPlayer());
    }

    // ------------------------------------------------------------------ Befehl

    private void say(CommandSender s, String text) { s.sendMessage(Lang.tr(s, "§8[§dBossbar§8] §7" + text)); }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("power.bossbar")) { say(s, "§cDazu hast du keine Rechte."); return true; }
        if (a.length == 0 || a[0].equalsIgnoreCase("gui") || a[0].equalsIgnoreCase("menu")) {
            if (s instanceof Player p) new BossBarMenu(pl, this, p, null).open();
            else help(s);
            return true;
        }
        String sub = a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "list" -> {
                if (bars.isEmpty()) { say(s, "Es gibt noch keine Bossbars. §f/bossbar create <Name> <Text>"); return true; }
                for (Bar b : bars.values()) say(s, "§f" + b.id + " §8- " + (b.visible ? "§aan" : "§caus") + " §8- §r" + Fmt.color(b.text));
            }
            case "create" -> {
                if (a.length < 3) { say(s, "§cBenutzung: §f/bossbar create <Name> <Text>"); return true; }
                if (!a[1].matches("[A-Za-z0-9_-]{1,24}")) { say(s, "§cName: nur Buchstaben, Zahlen, _ und - (max. 24)."); return true; }
                if (get(a[1]) != null) { say(s, "§cEs gibt schon eine Bossbar mit diesem Namen."); return true; }
                Bar b = create(a[1], false);
                b.text = String.join(" ", Arrays.copyOfRange(a, 2, a.length));
                save();
                say(s, "Bossbar §f" + b.id + " §7erstellt. Anzeigen mit §f/bossbar show " + b.id + "§7 oder Editor: §f/bossbar");
            }
            case "quick" -> {
                if (a.length < 3) { say(s, "§cBenutzung: §f/bossbar quick <Dauer> <Text>  §7(z.B. 30s, 5m)"); return true; }
                long ms = Fmt.parseDuration(a[1]);
                if (ms <= 0) { say(s, "§cUngültige Dauer."); return true; }
                Bar b = create("quick-" + System.currentTimeMillis() % 100000, true);
                b.text = "<rainbow>" + String.join(" ", Arrays.copyOfRange(a, 2, a.length)) + "</rainbow>";
                b.rainbow = true; b.bold = true; b.cycle = true;
                timer(b, ms);
                show(b);
                say(s, "Bossbar für " + Fmt.duration(ms) + " gestartet.");
            }
            default -> {
                if (a.length < 2) { help(s); return true; }
                Bar b = get(a[1]);
                if (b == null) { say(s, "§cKeine Bossbar mit dem Namen §f" + a[1] + "§c."); return true; }
                if (!edit(s, sub, b, a)) help(s);
                else save();
            }
        }
        return true;
    }

    private boolean edit(CommandSender s, String sub, Bar b, String[] a) {
        switch (sub) {
            case "delete" -> { delete(b.id); say(s, "Bossbar gelöscht."); }
            case "show" -> { show(b); say(s, "Bossbar wird allen angezeigt."); }
            case "hide" -> { hide(b); say(s, "Bossbar versteckt."); }
            case "text" -> {
                if (a.length < 3) return false;
                b.text = String.join(" ", Arrays.copyOfRange(a, 2, a.length));
                refreshViewers(b); say(s, "Text gesetzt: §r" + Fmt.color(b.text));
            }
            case "color" -> {
                if (a.length < 3) return false;
                try { b.color = BarColor.valueOf(a[2].toUpperCase(Locale.ROOT)); refreshViewers(b); say(s, "Farbe gesetzt."); }
                catch (IllegalArgumentException e) { say(s, "§cFarben: PINK, BLUE, RED, GREEN, YELLOW, PURPLE, WHITE"); }
            }
            case "style" -> {
                if (a.length < 3) return false;
                try { b.style = BarStyle.valueOf(a[2].toUpperCase(Locale.ROOT)); refreshViewers(b); say(s, "Stil gesetzt."); }
                catch (IllegalArgumentException e) { say(s, "§cStile: SOLID, SEGMENTED_6, SEGMENTED_10, SEGMENTED_12, SEGMENTED_20"); }
            }
            case "progress" -> {
                if (a.length < 3 || !Fmt.isNumber(a[2])) return false;
                b.progress = Math.min(100, Integer.parseInt(a[2])) / 100.0; b.endAt = 0; refreshViewers(b); say(s, "Fortschritt gesetzt.");
            }
            case "bold" -> { b.bold = toggle(a, 2, b.bold); refreshViewers(b); say(s, "Fett: " + (b.bold ? "§aan" : "§caus")); }
            case "rainbow" -> { b.rainbow = toggle(a, 2, b.rainbow); refreshViewers(b); say(s, "Regenbogen-Text: " + (b.rainbow ? "§aan" : "§caus")); }
            case "cycle" -> { b.cycle = toggle(a, 2, b.cycle); refreshViewers(b); say(s, "Farbwechsel des Balkens: " + (b.cycle ? "§aan" : "§caus")); }
            case "timer" -> {
                if (a.length < 3) return false;
                long ms = Fmt.parseDuration(a[2]);
                if (ms <= 0) { say(s, "§cUngültige Dauer."); return true; }
                timer(b, ms); show(b); say(s, "Timer gestartet: " + Fmt.duration(ms));
            }
            case "permission" -> {
                if (a.length < 3) return false;
                b.permission = a[2].equalsIgnoreCase("none") ? "" : a[2];
                refreshViewers(b); say(s, "Sichtbar für: " + (b.permission.isEmpty() ? "alle" : b.permission));
            }
            default -> { return false; }
        }
        return true;
    }

    private static boolean toggle(String[] a, int idx, boolean cur) {
        if (a.length > idx) {
            if (a[idx].equalsIgnoreCase("on") || a[idx].equalsIgnoreCase("an")) return true;
            if (a[idx].equalsIgnoreCase("off") || a[idx].equalsIgnoreCase("aus")) return false;
        }
        return !cur;
    }

    private void help(CommandSender s) {
        s.sendMessage("§8§m      §r §d§lBossbar-Maker §8§m      ");
        s.sendMessage("§f/bossbar §7- Editor (GUI)");
        s.sendMessage("§f/bossbar create <Name> <Text> §7- Text mit &-Codes, &#ff8800, <rainbow>..</rainbow>, <gradient:#ff0000:#0000ff>..</gradient>");
        s.sendMessage("§f/bossbar text|color|style|progress|bold|rainbow|cycle|timer|permission <Name> ...");
        s.sendMessage("§f/bossbar show|hide|delete <Name> §7| §f/bossbar list");
        s.sendMessage("§f/bossbar quick <Dauer> <Text> §7- sofort eine fette Regenbogen-Bossbar für alle");
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) out.addAll(List.of("gui", "list", "create", "quick", "text", "color", "style", "progress", "bold", "rainbow", "cycle", "timer", "permission", "show", "hide", "delete"));
        else if (a.length == 2 && !List.of("create", "quick", "list", "gui").contains(a[0].toLowerCase(Locale.ROOT))) for (Bar b : bars.values()) out.add(b.id);
        else if (a.length == 3) {
            switch (a[0].toLowerCase(Locale.ROOT)) {
                case "color" -> { for (BarColor c : BarColor.values()) out.add(c.name().toLowerCase(Locale.ROOT)); }
                case "style" -> { for (BarStyle c : BarStyle.values()) out.add(c.name().toLowerCase(Locale.ROOT)); }
                case "bold", "rainbow", "cycle" -> out.addAll(List.of("on", "off"));
                case "timer" -> out.addAll(List.of("30s", "5m", "1h"));
                case "progress" -> out.addAll(List.of("0", "50", "100"));
                default -> { }
            }
        }
        String cur = a[a.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(x -> !x.toLowerCase(Locale.ROOT).startsWith(cur));
        return out;
    }
}
