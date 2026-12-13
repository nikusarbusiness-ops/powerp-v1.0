package de.power.ext;

import de.power.Power;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Belohnungen als kurze Texte, damit alles in den Config-Dateien frei einstellbar ist:
 * <pre>
 *  money:500            Geld (PowerEco)
 *  blitz:5              Blitze
 *  item:DIAMOND:3       Items
 *  key:normal:2         ExcellentCrates-Key (ueber den KeyAll-Befehl)
 *  cmd:say Hi %player%  beliebiger Konsolenbefehl (optional Anzeigetext: cmd:befehl|Anzeige)
 * </pre>
 */
public final class Rewards {

    private Rewards() { }

    /** Gibt alle Belohnungen aus und liefert die lesbare Liste fuer die Nachricht. */
    public static List<String> give(Power pl, Player p, List<String> specs) {
        List<String> shown = new ArrayList<>();
        for (String raw : specs) {
            if (raw == null || raw.isBlank()) continue;
            String spec = raw.trim();
            String lower = spec.toLowerCase(Locale.ROOT);
            try {
                if (lower.startsWith("money:")) {
                    double v = Double.parseDouble(spec.substring(6).trim());
                    pl.eco().deposit(p.getUniqueId(), v);
                    shown.add("§6" + pl.eco().format(v));
                } else if (lower.startsWith("blitz:")) {
                    int v = Integer.parseInt(spec.substring(6).trim());
                    pl.addBlitze(p.getUniqueId(), v);
                    shown.add("§e" + v + " ⚡ Blitze");
                } else if (lower.startsWith("item:")) {
                    String[] parts = spec.substring(5).split(":");
                    Material m = Material.matchMaterial(parts[0].trim());
                    int amount = parts.length > 1 ? Integer.parseInt(parts[1].trim()) : 1;
                    if (m == null || !m.isItem()) { pl.getLogger().warning("Belohnung: unbekanntes Item '" + parts[0] + "'"); continue; }
                    while (amount > 0) {
                        int n = Math.min(amount, m.getMaxStackSize());
                        de.power.eco.U.give(p, new ItemStack(m, n));
                        amount -= n;
                    }
                    shown.add("§b" + (parts.length > 1 ? parts[1].trim() : "1") + "x " + nice(m.name()));
                } else if (lower.startsWith("key:")) {
                    String[] parts = spec.substring(4).split(":");
                    int amount = parts.length > 1 ? Integer.parseInt(parts[1].trim()) : 1;
                    if (pl.giveKey(p, parts[0].trim(), amount)) shown.add("§d" + amount + "x Key §f" + parts[0].trim());
                    else shown.add("§c(Key " + parts[0].trim() + " konnte nicht vergeben werden)");
                } else if (lower.startsWith("cmd:")) {
                    String body = spec.substring(4);
                    String display = null;
                    int bar = body.lastIndexOf('|');
                    if (bar > 0) { display = body.substring(bar + 1).trim(); body = body.substring(0, bar); }
                    body = body.replace("%player%", p.getName()).trim();
                    if (body.startsWith("/")) body = body.substring(1);
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), body);
                    if (display != null && !display.isEmpty()) shown.add("§f" + display);
                } else {
                    pl.getLogger().warning("Unbekannte Belohnung: '" + spec + "' (erlaubt: money:, blitz:, item:, key:, cmd:)");
                }
            } catch (NumberFormatException ex) {
                pl.getLogger().warning("Ungueltige Zahl in Belohnung '" + spec + "'");
            }
        }
        return shown;
    }

    /** Kurzbeschreibung fuer GUIs (ohne auszugeben). */
    public static List<String> describe(Power pl, List<String> specs) {
        List<String> out = new ArrayList<>();
        for (String raw : specs) {
            if (raw == null || raw.isBlank()) continue;
            String spec = raw.trim();
            String lower = spec.toLowerCase(Locale.ROOT);
            try {
                if (lower.startsWith("money:")) out.add("§6" + pl.eco().format(Double.parseDouble(spec.substring(6).trim())));
                else if (lower.startsWith("blitz:")) out.add("§e" + spec.substring(6).trim() + " ⚡ Blitze");
                else if (lower.startsWith("item:")) {
                    String[] parts = spec.substring(5).split(":");
                    out.add("§b" + (parts.length > 1 ? parts[1].trim() : "1") + "x " + nice(parts[0].trim()));
                } else if (lower.startsWith("key:")) {
                    String[] parts = spec.substring(4).split(":");
                    out.add("§d" + (parts.length > 1 ? parts[1].trim() : "1") + "x Key §f" + parts[0].trim());
                } else if (lower.startsWith("cmd:")) {
                    int bar = spec.lastIndexOf('|');
                    out.add("§f" + (bar > 0 ? spec.substring(bar + 1).trim() : "Überraschung"));
                }
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    private static String nice(String name) {
        String[] w = name.toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (String s : w) if (!s.isEmpty()) sb.append(Character.toUpperCase(s.charAt(0))).append(s.substring(1)).append(' ');
        return sb.toString().trim();
    }
}
