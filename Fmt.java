package de.power.ext;

import org.bukkit.ChatColor;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Text-Helfer: Farbcodes, Hex-Farben, Regenbogen/Verlauf sowie Dauer- und Datumsformate. */
public final class Fmt {

    private static final Pattern RAINBOW = Pattern.compile("<rainbow>(.*?)</rainbow>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern GRADIENT = Pattern.compile("<gradient:#?([0-9a-fA-F]{6}):#?([0-9a-fA-F]{6})>(.*?)</gradient>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern HEX = Pattern.compile("&#([0-9a-fA-F]{6})");
    private static final Pattern CODES = Pattern.compile("(?i)[&§][0-9a-fk-orx]");
    private static final Pattern FORMAT_CODES = Pattern.compile("(?i)&([k-o])");
    private static final Pattern DURATION_PART = Pattern.compile("(\\d+)(mo|[smhdwy])");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private Fmt() { }

    // ------------------------------------------------------------------ Farben

    /** &-Codes, &#rrggbb, &lt;rainbow&gt;...&lt;/rainbow&gt; und &lt;gradient:#a:#b&gt;...&lt;/gradient&gt; in Minecraft-Text umwandeln. */
    public static String color(String s) {
        if (s == null) return "";
        Matcher m = RAINBOW.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String inner = m.group(1);
            m.appendReplacement(sb, Matcher.quoteReplacement(rainbow(stripCodes(inner), 0, formatsOf(inner))));
        }
        m.appendTail(sb);
        s = sb.toString();
        m = GRADIENT.matcher(s);
        sb = new StringBuilder();
        while (m.find()) {
            String inner = m.group(3);
            m.appendReplacement(sb, Matcher.quoteReplacement(
                    gradient(stripCodes(inner), Integer.parseInt(m.group(1), 16), Integer.parseInt(m.group(2), 16), formatsOf(inner))));
        }
        m.appendTail(sb);
        s = sb.toString();
        m = HEX.matcher(s);
        sb = new StringBuilder();
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(hex(Integer.parseInt(m.group(1), 16))));
        m.appendTail(sb);
        return ChatColor.translateAlternateColorCodes('&', sb.toString());
    }

    public static String stripCodes(String s) {
        return s == null ? "" : CODES.matcher(s).replaceAll("");
    }

    /** Entfernt alle Farben/Formate inkl. Hex und Tags (reiner Text). */
    public static String plain(String s) {
        if (s == null) return "";
        String t = RAINBOW.matcher(s).replaceAll("$1");
        t = GRADIENT.matcher(t).replaceAll("$3");
        t = HEX.matcher(t).replaceAll("");
        return stripCodes(t);
    }

    private static String formatsOf(String inner) {
        StringBuilder f = new StringBuilder();
        Matcher m = FORMAT_CODES.matcher(inner);
        while (m.find()) f.append('§').append(Character.toLowerCase(m.group(1).charAt(0)));
        return f.toString();
    }

    /** §x§r§r§g§g§b§b fuer eine RGB-Farbe. */
    public static String hex(int rgb) {
        String h = String.format("%06x", rgb & 0xFFFFFF);
        StringBuilder sb = new StringBuilder("§x");
        for (char c : h.toCharArray()) sb.append('§').append(c);
        return sb.toString();
    }

    private static int hsv(double h, double s, double v) {
        h = h - Math.floor(h);
        double c = v * s, x = c * (1 - Math.abs((h * 6) % 2 - 1)), m = v - c, r, g, b;
        int sec = (int) (h * 6);
        switch (sec) {
            case 0 -> { r = c; g = x; b = 0; }
            case 1 -> { r = x; g = c; b = 0; }
            case 2 -> { r = 0; g = c; b = x; }
            case 3 -> { r = 0; g = x; b = c; }
            case 4 -> { r = x; g = 0; b = c; }
            default -> { r = c; g = 0; b = x; }
        }
        return ((int) Math.round((r + m) * 255) << 16) | ((int) Math.round((g + m) * 255) << 8) | (int) Math.round((b + m) * 255);
    }

    /** Regenbogen-Text; phase 0..1 verschiebt die Farben (fuer Animationen). formats z.B. "§l" fuer fett. */
    public static String rainbow(String text, double phase, String formats) {
        StringBuilder sb = new StringBuilder();
        int n = Math.max(1, text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ' ') { sb.append(c); continue; }
            sb.append(hex(hsv(phase + (double) i / n, 0.85, 1.0))).append(formats == null ? "" : formats).append(c);
        }
        return sb.toString();
    }

    public static String gradient(String text, int from, int to, String formats) {
        StringBuilder sb = new StringBuilder();
        int n = Math.max(1, text.length() - 1);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            double t = (double) i / n;
            int r = (int) Math.round(((from >> 16) & 255) * (1 - t) + ((to >> 16) & 255) * t);
            int g = (int) Math.round(((from >> 8) & 255) * (1 - t) + ((to >> 8) & 255) * t);
            int b = (int) Math.round((from & 255) * (1 - t) + (to & 255) * t);
            if (c == ' ') { sb.append(c); continue; }
            sb.append(hex((r << 16) | (g << 8) | b)).append(formats == null ? "" : formats).append(c);
        }
        return sb.toString();
    }

    /** Macht schon eingefaerbten Text (mit §-Codes) fett - auch ueber Farbwechsel hinweg. */
    public static String boldify(String colored) {
        if (colored == null || colored.isEmpty()) return "";
        String t = colored.replaceAll("(?i)(§x(?:§[0-9a-f]){6}|§[0-9a-f])", "$1§l");
        return "§l" + t;
    }

    // ------------------------------------------------------------------ Dauer & Datum

    /** "30m", "1h30m", "7d", "2w", "1mo", "1y" -> Millisekunden; -1 bei ungueltiger Eingabe. */
    public static long parseDuration(String in) {
        if (in == null) return -1;
        String s = in.trim().toLowerCase();
        if (s.isEmpty()) return -1;
        Matcher m = DURATION_PART.matcher(s);
        long total = 0;
        int end = 0;
        while (m.find()) {
            if (m.start() != end) return -1;
            end = m.end();
            long n = Long.parseLong(m.group(1));
            total += n * switch (m.group(2)) {
                case "s" -> 1000L;
                case "m" -> 60_000L;
                case "h" -> 3_600_000L;
                case "d" -> 86_400_000L;
                case "w" -> 604_800_000L;
                case "mo" -> 2_592_000_000L;
                default -> 31_536_000_000L;
            };
        }
        return end == s.length() && total > 0 ? total : -1;
    }

    /** Laenge als "2d 3h" (maximal zwei Einheiten). */
    public static String duration(long ms) {
        if (ms <= 0) return "0s";
        long s = ms / 1000;
        long d = s / 86400, h = (s % 86400) / 3600, m = (s % 3600) / 60, sec = s % 60;
        StringBuilder sb = new StringBuilder();
        int parts = 0;
        if (d > 0) { sb.append(d).append("d "); parts++; }
        if (h > 0 && parts < 2) { sb.append(h).append("h "); parts++; }
        if (m > 0 && parts < 2) { sb.append(m).append("m "); parts++; }
        if (sec > 0 && parts < 2 && d == 0) { sb.append(sec).append("s "); }
        return sb.toString().trim();
    }

    public static String date(long ms) { return DATE.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())); }
    public static String time(long ms) { return TIME.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())); }
    public static String dateTime(long ms) { return DATETIME.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())); }

    /** Ob die Zeichenkette nur aus Ziffern besteht. */
    public static boolean isNumber(String s) {
        if (s == null || s.isEmpty() || s.length() > 12) return false;
        for (char c : s.toCharArray()) if (c < '0' || c > '9') return false;
        return true;
    }
}
