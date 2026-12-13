package de.power.ext;


import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import de.power.Lang;
import de.power.Power;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** Automatische Ankuendigungen (mehrsprachig) und manuelle Durchsagen mit /announce. */
public final class Announcer implements TabExecutor {

    private final Power pl;
    private final File file;
    private YamlConfiguration cfg;
    private final List<Map<String, String>> messages = new ArrayList<>();
    private int index = 0;
    private int seconds = 0;
    private final Random random = new Random();

    public Announcer(Power pl) {
        this.pl = pl;
        this.file = new File(pl.getDataFolder(), "announcements.yml");
    }

    public void start() {
        reload();
        Bukkit.getScheduler().runTaskTimer(pl, this::tick, 20L, 20L);
    }

    public void reload() {
        if (!file.exists()) pl.saveResource("announcements.yml", false);
        cfg = YamlConfiguration.loadConfiguration(file);
        messages.clear();
        List<?> raw = cfg.getList("messages", new ArrayList<>());
        for (Object o : raw) {
            Map<String, String> m = new LinkedHashMap<>();
            if (o instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> e : map.entrySet()) m.put(String.valueOf(e.getKey()).toLowerCase(Locale.ROOT), String.valueOf(e.getValue()));
            } else if (o != null) m.put("de", String.valueOf(o));
            if (!m.isEmpty()) messages.add(m);
        }
    }

    private void save() {
        cfg.set("messages", messages);
        try { cfg.save(file); } catch (IOException e) { pl.getLogger().warning("announcements.yml konnte nicht gespeichert werden: " + e.getMessage()); }
    }

    private void tick() {
        if (!cfg.getBoolean("enabled", true) || messages.isEmpty()) return;
        if (Bukkit.getOnlinePlayers().isEmpty()) return;
        if (++seconds < Math.max(10, cfg.getInt("interval", 300))) return;
        seconds = 0;
        sendNext();
    }

    private void sendNext() {
        if (messages.isEmpty()) return;
        Map<String, String> m;
        if (cfg.getBoolean("random", false)) m = messages.get(random.nextInt(messages.size()));
        else { if (index >= messages.size()) index = 0; m = messages.get(index++); }
        String prefix = cfg.getString("prefix", "&8[&6Power&8] &r");
        Sound sound = null;
        String sn = cfg.getString("sound", "");
        if (sn != null && !sn.isBlank()) { try { sound = Sound.valueOf(sn.toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException ignored) { } }
        boolean bar = cfg.getBoolean("actionbar", false);
        for (Player p : Bukkit.getOnlinePlayers()) {
            String body = text(m, p);
            p.sendMessage(Fmt.color(prefix + body));
            if (bar) p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(Fmt.color(body)));
            if (sound != null) p.playSound(p.getLocation(), sound, 0.5f, 1.4f);
        }
    }

    /** Text in der Sprache des Spielers; fehlt sie, wird der deutsche Text (ggf. per Phrasen) uebersetzt. */
    private String text(Map<String, String> m, Player p) {
        String lang = Lang.code(p);
        String t = m.get(lang);
        if (t != null) return t;
        String de = m.getOrDefault("de", m.values().iterator().next());
        return Lang.tr(p, de.replace('&', '§')).replace('§', '&');
    }

    private void say(CommandSender s, String text) { s.sendMessage("§8[§6Ankündigung§8] §7" + text); }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("power.announce")) { say(s, "§cDazu hast du keine Rechte."); return true; }
        if (a.length == 0) { help(s); return true; }
        String sub = a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "title" -> {
                if (a.length < 2) { say(s, "§c/announce title <Text>"); return true; }
                String t = String.join(" ", Arrays.copyOfRange(a, 1, a.length));
                for (Player p : Bukkit.getOnlinePlayers()) p.sendTitle(Fmt.color(t), "", 10, 70, 20);
            }
            case "list" -> {
                say(s, "Ankündigungen: " + (cfg.getBoolean("enabled", true) ? "§aan" : "§caus") + " §8| §7alle §f" + cfg.getInt("interval", 300) + "s §8| §7" + (cfg.getBoolean("random", false) ? "zufällig" : "der Reihe nach"));
                int i = 1;
                for (Map<String, String> m : messages) s.sendMessage("§e" + (i++) + " §8» §r" + Fmt.color(m.getOrDefault("de", m.values().iterator().next())));
            }
            case "add" -> {
                if (a.length < 2) { say(s, "§c/announce add <Text>"); return true; }
                Map<String, String> m = new LinkedHashMap<>();
                m.put("de", String.join(" ", Arrays.copyOfRange(a, 1, a.length)));
                messages.add(m);
                save();
                say(s, "Hinzugefügt als Nr. §f" + messages.size());
            }
            case "remove" -> {
                if (a.length < 2 || !Fmt.isNumber(a[1]) || Integer.parseInt(a[1]) < 1 || Integer.parseInt(a[1]) > messages.size()) { say(s, "§c/announce remove <Nr>"); return true; }
                messages.remove(Integer.parseInt(a[1]) - 1);
                save();
                say(s, "Entfernt.");
            }
            case "interval" -> {
                long ms = a.length > 1 ? Fmt.parseDuration(a[1]) : -1;
                if (ms < 10_000) { say(s, "§c/announce interval <Dauer>  §7(mindestens 10s, z.B. 5m)"); return true; }
                cfg.set("interval", (int) (ms / 1000)); save(); seconds = 0;
                say(s, "Intervall: §f" + Fmt.duration(ms));
            }
            case "toggle" -> { cfg.set("enabled", !cfg.getBoolean("enabled", true)); save(); say(s, "Automatische Ankündigungen: " + (cfg.getBoolean("enabled") ? "§aan" : "§caus")); }
            case "random" -> { cfg.set("random", !cfg.getBoolean("random", false)); save(); say(s, "Zufällige Reihenfolge: " + (cfg.getBoolean("random") ? "§aan" : "§caus")); }
            case "now" -> sendNext();
            case "reload" -> { reload(); say(s, "Neu geladen."); }
            case "say" -> {
                if (a.length < 2) { say(s, "§c/announce say <Text>"); return true; }
                broadcast(String.join(" ", Arrays.copyOfRange(a, 1, a.length)));
            }
            default -> broadcast(String.join(" ", a));
        }
        return true;
    }

    private void broadcast(String text) {
        String prefix = cfg.getString("prefix", "&8[&6Power&8] &r");
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.sendMessage(Fmt.color(prefix + text));
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.2f);
        }
        Bukkit.getConsoleSender().sendMessage(Fmt.color(prefix + text));
    }

    private void help(CommandSender s) {
        s.sendMessage("§8§m      §r §6§lAnkündigungen §8§m      ");
        s.sendMessage("§f/announce <Text> §7- sofort an alle (Farben: &, &#ff8800, <rainbow>)");
        s.sendMessage("§f/announce title <Text> §7- als großer Titel");
        s.sendMessage("§f/announce list | add <Text> | remove <Nr> | interval <Dauer> | toggle | random | now | reload");
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) out.addAll(List.of("say", "title", "list", "add", "remove", "interval", "toggle", "random", "now", "reload"));
        else if (a.length == 2 && a[0].equalsIgnoreCase("interval")) out.addAll(List.of("1m", "5m", "10m", "30m"));
        String cur = a[a.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(x -> !x.toLowerCase(Locale.ROOT).startsWith(cur));
        return out;
    }
}
