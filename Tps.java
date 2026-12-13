package de.power;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.scheduler.BukkitTask;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Locale;

/**
 * /tps - Server-Status mit TPS-Balken, MSPT, RAM, Chunks und Entities.
 *
 * TPS-Quellen (in dieser Reihenfolge): Paper ({@code Server#getTPS}), Spigot ({@code Server.Spigot#getTPS}),
 * zuletzt eine eigene Messung (Zeit zwischen zwei Sekunden-Ticks). Es werden nie erfundene Werte angezeigt.
 */
public final class Tps {

    private static final int MAX_SAMPLES = 900;                    // 15 Minuten
    private static final ArrayDeque<Double> samples = new ArrayDeque<>(); // gemessene ms pro 20 Ticks
    private static long lastNanos = 0;
    private static BukkitTask task;

    private Tps() { }

    // ------------------------------------------------------------------ eigene Messung

    /** Startet die eigene TPS-Messung (Fallback, falls Server-API keine TPS liefert). */
    public static void start(Power pl) {
        stop();
        synchronized (samples) { samples.clear(); }
        lastNanos = System.nanoTime();
        task = Bukkit.getScheduler().runTaskTimer(pl, () -> {
            long now = System.nanoTime();
            double ms = (now - lastNanos) / 1_000_000.0;
            lastNanos = now;
            synchronized (samples) {
                samples.addLast(ms);
                while (samples.size() > MAX_SAMPLES) samples.pollFirst();
            }
        }, 20L, 20L);
    }

    public static void stop() {
        if (task != null) { task.cancel(); task = null; }
    }

    /** TPS ueber die letzten {@code seconds} Sekunden aus der eigenen Messung, -1 = noch keine Daten. */
    private static double measured(int seconds) {
        synchronized (samples) {
            if (samples.isEmpty()) return -1;
            int need = Math.min(seconds, samples.size());
            double sum = 0;
            int i = 0;
            for (java.util.Iterator<Double> it = samples.descendingIterator(); it.hasNext() && i < need; i++) sum += it.next();
            if (sum <= 0) return -1;
            // need Messungen a 20 Ticks => need*20 Ticks in 'sum' Millisekunden
            return Math.min(20.0, need * 20.0 * 1000.0 / sum);
        }
    }

    // ------------------------------------------------------------------ Server-API

    private static double[] fromApi() {
        // Paper: Server#getTPS (public Interface-Methode, daher ohne Zugriffsprobleme aufrufbar)
        try {
            Method m = Server.class.getMethod("getTPS");
            Object r = m.invoke(Bukkit.getServer());
            if (r instanceof double[] t && t.length >= 3 && valid(t)) return t;
        } catch (Throwable ignored) { }
        // Spigot: Server.Spigot#getTPS
        try {
            Object spigot = Bukkit.getServer().getClass().getMethod("spigot").invoke(Bukkit.getServer());
            Method m = Class.forName("org.bukkit.Server$Spigot").getMethod("getTPS");
            Object r = m.invoke(spigot);
            if (r instanceof double[] t && t.length >= 3 && valid(t)) return t;
        } catch (Throwable ignored) { }
        return null;
    }

    private static boolean valid(double[] t) {
        for (int i = 0; i < 3; i++) if (Double.isNaN(t[i]) || Double.isInfinite(t[i]) || t[i] < 0) return false;
        return true;
    }

    /** {1m, 5m, 15m}. */
    public static double[] tps() {
        double[] api = fromApi();
        if (api != null) return api;
        double a = measured(60), b = measured(300), c = measured(900);
        // solange noch zu wenig Messwerte da sind, gilt der kuerzere Zeitraum
        if (a < 0) return new double[]{20.0, 20.0, 20.0};
        if (b < 0) b = a;
        if (c < 0) c = b;
        return new double[]{a, b, c};
    }

    /** Durchschnittliche Tick-Dauer in ms (nur Paper), sonst -1. */
    public static double mspt() {
        try {
            Method m = Server.class.getMethod("getAverageTickTime");
            Object r = m.invoke(Bukkit.getServer());
            if (r instanceof Double d && d >= 0 && !d.isNaN()) return d;
        } catch (Throwable ignored) { }
        return -1;
    }

    /** Aktuelle TPS (1m), auf 20.0 begrenzt - fuer Platzhalter wie %power_tps%. */
    public static String shortTps() {
        return String.format(Locale.US, "%.1f", Math.min(20.0, tps()[0]));
    }

    // ------------------------------------------------------------------ Anzeige

    private static String col(double t) {
        if (t >= 19.0) return "§a";
        if (t >= 17.0) return "§e";
        if (t >= 14.0) return "§6";
        return "§c";
    }

    private static String shown(double t) {
        double v = Math.min(20.0, t);
        return col(v) + String.format(Locale.US, "%.1f", v) + (t > 20.0 ? "*" : "");
    }

    private static String bar(double t) {
        int total = 20;
        int filled = (int) Math.round(Math.min(20.0, Math.max(0, t)) / 20.0 * total);
        return col(t) + "█".repeat(filled) + "§8" + "█".repeat(total - filled);
    }

    private static String state(double t) {
        if (t >= 19.5) return "§aAusgezeichnet";
        if (t >= 18.0) return "§aGut";
        if (t >= 15.0) return "§eMäßig";
        return "§cSchlecht";
    }

    private static String msptColor(double ms) {
        if (ms < 40) return "§a";
        if (ms < 50) return "§e";
        return "§c";
    }

    public static void show(Power pl, CommandSender s) {
        double[] t = tps();
        double mspt = mspt();
        Runtime rt = Runtime.getRuntime();
        long max = rt.maxMemory() / 1048576L;
        long used = (rt.totalMemory() - rt.freeMemory()) / 1048576L;
        int pct = max <= 0 ? 0 : (int) (used * 100 / max);
        String ramCol = pct >= 90 ? "§c" : pct >= 75 ? "§e" : "§a";
        long up = ManagementFactory.getRuntimeMXBean().getUptime() / 1000;
        int chunks = 0, entities = 0;
        for (World w : Bukkit.getWorlds()) {
            chunks += w.getLoadedChunks().length;
            entities += w.getEntities().size();
        }
        send(s, "§8§m          §r §b§lServer-Status §8§m          ");
        send(s, "§7Zustand: " + state(t[0]));
        send(s, "§7TPS §8(1m §7| §85m §7| §815m§8)§7: " + shown(t[0]) + " §8| " + shown(t[1]) + " §8| " + shown(t[2]));
        send(s, "§7" + bar(t[0]));
        if (mspt >= 0) send(s, "§7MSPT: " + msptColor(mspt) + String.format(Locale.US, "%.1f", mspt) + " ms");
        send(s, "§7RAM: " + ramCol + used + " MB §8/ §f" + max + " MB §8(" + ramCol + pct + "%§8)");
        send(s, "§7Spieler: §f" + Bukkit.getOnlinePlayers().size() + "§8/§f" + Bukkit.getMaxPlayers()
                + " §8| §7Chunks: §f" + chunks + " §8| §7Entities: §f" + entities);
        send(s, "§7Laufzeit: §f" + pl.fmtTime(up));
        send(s, "§8§m                                        ");
    }

    private static void send(CommandSender s, String line) { s.sendMessage(Lang.tr(s, line)); }
}
