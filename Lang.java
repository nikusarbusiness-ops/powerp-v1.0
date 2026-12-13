package de.power;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Sprachsystem. Der Quelltext des Plugins ist deutsch; fuer jede andere Sprache liegt in
 * plugins/Power/lang/&lt;code&gt;.yml ein Woerterbuch (phrases: deutsch -> Zielsprache) und
 * die Nachrichten des Clan-/Freunde-Systems (messages:). Fehlt ein Eintrag, bleibt der deutsche Text.
 */
public final class Lang {

    public static final String SOURCE = "de";

    /** Im JAR mitgelieferte Sprachen. Sie sind immer verfuegbar - auch wenn die alte config.yml nur "de, en" auflistet. */
    public static final List<String> BUILTIN = List.of("de", "en", "es", "it");

    public static final class Info {
        public final String code;
        public final String name;
        public final Material icon;
        final YamlConfiguration messages;
        final Map<Character, List<String[]>> index = new HashMap<>();
        int phraseCount;

        Info(String code, String name, Material icon, YamlConfiguration messages) {
            this.code = code;
            this.name = name;
            this.icon = icon;
            this.messages = messages;
        }
    }

    private static Power pl;
    private static final Map<String, Info> langs = new LinkedHashMap<>();
    private static String defaultLang = SOURCE;

    private Lang() { }

    public static void init(Power plugin) {
        pl = plugin;
        reload();
    }

    private static YamlConfiguration bundled(String code) {
        try (InputStream in = pl.getResource("lang/" + code + ".yml")) {
            if (in == null) return null;
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    public static void reload() {
        langs.clear();
        defaultLang = pl.getConfig().getString("language.default", SOURCE).toLowerCase(Locale.ROOT);
        File dir = new File(pl.getDataFolder(), "lang");
        if (!dir.exists()) dir.mkdirs();
        for (String c : BUILTIN) {
            File f = new File(dir, c + ".yml");
            if (!f.exists() && pl.getResource("lang/" + c + ".yml") != null) pl.saveResource("lang/" + c + ".yml", false);
        }
        // Reihenfolge: mitgelieferte Sprachen, dann die in der config aufgelisteten, dann weitere Dateien im lang-Ordner
        LinkedHashSet<String> codes = new LinkedHashSet<>(BUILTIN);
        for (String raw : pl.getConfig().getStringList("language.available")) {
            if (raw != null && !raw.isBlank()) codes.add(raw.trim().toLowerCase(Locale.ROOT));
        }
        File[] files = dir.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files != null) {
            Arrays.sort(files);
            for (File f : files) {
                String n = f.getName();
                codes.add(n.substring(0, n.length() - 4).toLowerCase(Locale.ROOT));
            }
        }
        for (String off : pl.getConfig().getStringList("language.disabled")) {
            if (off != null) codes.remove(off.trim().toLowerCase(Locale.ROOT));
        }
        codes.add(SOURCE);
        for (String code : codes) {
            YamlConfiguration user = null;
            File f = new File(dir, code + ".yml");
            if (f.exists()) {
                try { user = YamlConfiguration.loadConfiguration(f); }
                catch (Exception ex) { pl.getLogger().warning("Sprachdatei lang/" + code + ".yml ist fehlerhaft: " + ex.getMessage()); }
            }
            YamlConfiguration base = bundled(code);
            if (user == null && base == null) {
                pl.getLogger().warning("Sprachdatei lang/" + code + ".yml nicht gefunden - Sprache wird uebersprungen.");
                continue;
            }
            YamlConfiguration main = user != null ? user : base;
            String name = main.getString("name", base != null ? base.getString("name", code) : code);
            Material icon = Material.matchMaterial(main.getString("icon", base != null ? base.getString("icon", "PAPER") : "PAPER"));
            if (icon == null || !icon.isItem()) icon = Material.PAPER;
            // Nachrichten: mitgelieferte Datei als Grundlage, Datei auf der Platte ueberschreibt
            YamlConfiguration messages = new YamlConfiguration();
            copySection(base, "messages", messages);
            copySection(user, "messages", messages);
            Info info = new Info(code, name, icon, messages);
            if (!code.equals(SOURCE)) {
                Map<String, String> phrases = new HashMap<>();
                readPhrases(base, phrases);
                readPhrases(user, phrases);
                build(info, phrases);
            }
            langs.put(code, info);
        }
        if (!langs.containsKey(SOURCE)) langs.put(SOURCE, new Info(SOURCE, "Deutsch", Material.PAPER, new YamlConfiguration()));
        if (!langs.containsKey(defaultLang)) defaultLang = SOURCE;
    }

    private static void copySection(YamlConfiguration from, String section, YamlConfiguration to) {
        if (from == null) return;
        ConfigurationSection s = from.getConfigurationSection(section);
        if (s == null) return;
        for (String key : s.getKeys(true)) {
            if (s.isConfigurationSection(key)) continue;
            to.set(key, s.get(key));
        }
    }

    private static void readPhrases(YamlConfiguration y, Map<String, String> out) {
        if (y == null) return;
        ConfigurationSection s = y.getConfigurationSection("phrases");
        if (s == null) return;
        for (String key : s.getKeys(false)) {
            String v = s.getString(key);
            if (v != null && !key.isEmpty()) out.put(key.replace('§', '&'), v);
        }
    }

    private static void build(Info info, Map<String, String> phrases) {
        List<String[]> all = new ArrayList<>();
        for (Map.Entry<String, String> e : phrases.entrySet()) all.add(new String[]{e.getKey(), e.getValue()});
        all.sort((a, b) -> Integer.compare(b[0].length(), a[0].length()));
        for (String[] e : all) info.index.computeIfAbsent(e[0].charAt(0), k -> new ArrayList<>()).add(e);
        info.phraseCount = all.size();
    }

    // ------------------------------------------------------------------ Abfragen

    public static Collection<Info> available() { return langs.values(); }

    public static boolean exists(String code) { return code != null && langs.containsKey(code.toLowerCase(Locale.ROOT)); }

    public static Info info(String code) { return langs.get(code); }

    public static String defaultCode() { return defaultLang; }

    /** Sprache eines Spielers (Konsole = Standardsprache). */
    public static String code(CommandSender s) {
        if (s instanceof Player p) return code(p.getUniqueId());
        return SOURCE;
    }

    public static String code(UUID id) {
        String c = pl.store().getString(id, "lang", null);
        if (c != null && langs.containsKey(c)) return c;
        return defaultLang;
    }

    public static boolean hasChosen(UUID id) { return pl.store().has(id, "lang"); }

    public static void set(UUID id, String code) {
        if (langs.containsKey(code)) pl.store().setString(id, "lang", code);
    }

    // ------------------------------------------------------------------ Uebersetzen

    public static String tr(CommandSender s, String text) { return tr(code(s), text); }

    public static String tr(UUID id, String text) { return tr(code(id), text); }

    /** Uebersetzt einen deutschen Text (mit Farbcodes) in die Sprache. Unbekannte Teile bleiben unveraendert. */
    public static String tr(String lang, String text) {
        if (text == null || text.isEmpty() || SOURCE.equals(lang)) return text;
        Info info = langs.get(lang);
        if (info == null || info.index.isEmpty()) return text;
        String t = text.indexOf('§') >= 0 ? text.replace('§', '&') : text;
        int n = t.length();
        StringBuilder sb = null;
        int last = 0;
        int i = 0;
        while (i < n) {
            List<String[]> cand = info.index.get(t.charAt(i));
            boolean hit = false;
            if (cand != null) {
                for (String[] e : cand) {
                    if (t.startsWith(e[0], i)) {
                        if (sb == null) sb = new StringBuilder(n + 16);
                        sb.append(t, last, i).append(e[1]);
                        i += e[0].length();
                        last = i;
                        hit = true;
                        break;
                    }
                }
            }
            if (!hit) i++;
        }
        if (sb == null) return text;
        sb.append(t, last, n);
        return restoreCodes(sb.toString());
    }

    /** Macht aus &-Farbcodes wieder §-Codes. Ein woertliches "&" (z.B. "News & Features") bleibt unveraendert. */
    private static String restoreCodes(String s) {
        int len = s.length();
        if (s.indexOf('&') < 0) return s;
        StringBuilder out = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if (c == '&' && i + 1 < len && "0123456789abcdefklmnorxABCDEFKLMNORX".indexOf(s.charAt(i + 1)) >= 0) out.append('§');
            else out.append(c);
        }
        return out.toString();
    }

    public static List<String> tr(String lang, List<String> lines) {
        if (SOURCE.equals(lang)) return lines;
        List<String> out = new ArrayList<>(lines.size());
        for (String line : lines) out.add(tr(lang, line));
        return out;
    }

    public static List<String> tr(CommandSender s, List<String> lines) {
        String l = code(s);
        if (SOURCE.equals(l)) return lines;
        List<String> out = new ArrayList<>(lines.size());
        for (String line : lines) out.add(tr(l, line));
        return out;
    }

    public static ItemStack tr(CommandSender s, ItemStack it) {
        String l = code(s);
        if (SOURCE.equals(l) || it == null || it.getType() == Material.AIR) return it;
        ItemMeta m = it.getItemMeta();
        if (m == null) return it;
        if (m.hasDisplayName()) m.setDisplayName(tr(l, m.getDisplayName()));
        if (m.hasLore() && m.getLore() != null) m.setLore(tr(l, m.getLore()));
        it.setItemMeta(m);
        return it;
    }

    /** Uebersetzt alle Items eines Inventars fuer den Spieler. */
    public static void translate(Inventory inv, Player p) {
        if (inv == null || SOURCE.equals(code(p))) return;
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            if (it == null || it.getType() == Material.AIR) continue;
            inv.setItem(i, tr(p, it));
        }
    }

    /** Inventar uebersetzen und oeffnen. */
    public static void open(Player p, Inventory inv) {
        translate(inv, p);
        p.openInventory(inv);
    }

    // ------------------------------------------------------------------ Nachrichten (messages-Bereich der Sprachdatei)

    /** Rohtext einer Nachricht in der Sprache oder null (dann gilt der deutsche Text aus messages.yml). */
    public static String message(String lang, String key) {
        if (SOURCE.equals(lang)) return null;
        Info info = langs.get(lang);
        if (info == null) return null;
        return info.messages.getString(key);
    }

    public static List<String> messageList(String lang, String key) {
        if (SOURCE.equals(lang)) return null;
        Info info = langs.get(lang);
        if (info == null || !info.messages.isList(key)) return null;
        return info.messages.getStringList(key);
    }

    /** Text aus dem messages-Bereich der Sprache mit Platzhalter %n%; fehlt er, gilt der deutsche Standardtext. */
    public static String withNumber(String lang, String key, long n, String germanDefault) {
        String v = SOURCE.equals(lang) ? null : message(lang, key);
        return (v != null ? v : germanDefault).replace("%n%", String.valueOf(n));
    }

    /** Relative Zeitangabe ("vor 5 Min.") in der Sprache des Empfaengers. */
    public static String ago(String lang, long millis) {
        long seconds = Math.max(0, (System.currentTimeMillis() - millis) / 1000L);
        if (seconds < 60) return withNumber(lang, "time.just-now", 0, "gerade eben");
        long minutes = seconds / 60;
        if (minutes < 60) return withNumber(lang, "time.minutes-ago", minutes, "vor %n% Min.");
        long hours = minutes / 60;
        if (hours < 24) return withNumber(lang, "time.hours-ago", hours, "vor %n% Std.");
        return withNumber(lang, "time.days-ago", hours / 24, "vor %n% Tag(en)");
    }

    public static int phraseCount(String code) {
        Info i = langs.get(code);
        return i == null ? 0 : i.phraseCount;
    }

    /** Nur fuer Logs/Tests. */
    public static void logStatus() {
        for (Info i : langs.values()) pl.getLogger().info("Sprache " + i.code + " (" + i.name + "): " + i.phraseCount + " Phrasen.");
        Bukkit.getLogger().fine("Lang geladen.");
    }
}
