package de.power.ext;

import de.power.Lang;
import de.power.Power;
import de.power.bat.gui.Menu;
import de.power.bat.utils.ItemBuilder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** Belohnungen fuer Spielzeit-Meilensteine (frei anpassbar in der Datei oder im Spiel). */
public final class PlaytimeRewards implements TabExecutor {

    private final Power pl;
    private final File file;
    private YamlConfiguration cfg;
    private final Set<UUID> notified = new HashSet<>();

    public PlaytimeRewards(Power pl) {
        this.pl = pl;
        this.file = new File(pl.getDataFolder(), "playtimerewards.yml");
    }

    public void start() {
        reload();
        long interval = Math.max(10, cfg.getInt("check-interval", 60)) * 20L;
        Bukkit.getScheduler().runTaskTimer(pl, this::check, interval, interval);
    }

    public void reload() {
        if (!file.exists()) pl.saveResource("playtimerewards.yml", false);
        cfg = YamlConfiguration.loadConfiguration(file);
    }

    private void save() {
        try { cfg.save(file); } catch (IOException e) { pl.getLogger().warning("playtimerewards.yml konnte nicht gespeichert werden: " + e.getMessage()); }
    }

    /** Meilensteine (Stunden), aufsteigend. */
    private List<Integer> hours() {
        List<Integer> out = new ArrayList<>();
        ConfigurationSection sec = cfg.getConfigurationSection("rewards");
        if (sec != null) for (String k : sec.getKeys(false)) if (Fmt.isNumber(k)) out.add(Integer.parseInt(k));
        Collections.sort(out);
        return out;
    }

    private Set<Integer> claimed(UUID id) {
        Set<Integer> out = new HashSet<>();
        String csv = pl.store().getString(id, "ptr.claimed", "");
        if (!csv.isEmpty()) for (String s : csv.split(",")) if (Fmt.isNumber(s)) out.add(Integer.parseInt(s));
        return out;
    }

    private void saveClaimed(UUID id, Set<Integer> set) {
        StringBuilder sb = new StringBuilder();
        for (int h : new TreeSet<>(set)) { if (sb.length() > 0) sb.append(','); sb.append(h); }
        pl.store().setString(id, "ptr.claimed", sb.toString());
    }

    private long hoursPlayed(UUID id) { return pl.playtimeSeconds(id) / 3600; }

    private List<String> specs(int hour) { return cfg.getStringList("rewards." + hour + ".rewards"); }

    private boolean claim(Player p, int hour) {
        UUID id = p.getUniqueId();
        Set<Integer> done = claimed(id);
        if (done.contains(hour) || hoursPlayed(id) < hour || !hours().contains(hour)) return false;
        done.add(hour);
        saveClaimed(id, done);   // zuerst speichern -> nie doppelt
        List<String> given = Rewards.give(pl, p, specs(hour));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.1f);
        p.sendMessage(Lang.tr(p, "§8[§6Spielzeit§8] §7Belohnung für §e" + cfg.getString("rewards." + hour + ".name", hour + " Stunden") + " §7erhalten:"));
        for (String g : given) p.sendMessage("   §8» " + g);
        return true;
    }

    private void check() {
        boolean auto = cfg.getBoolean("auto-claim", false);
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            long played = hoursPlayed(id);
            Set<Integer> done = claimed(id);
            int open = 0;
            for (int h : hours()) {
                if (h > played || done.contains(h)) continue;
                if (auto) claim(p, h); else open++;
            }
            if (open > 0 && notified.add(id)) {
                p.sendMessage(Lang.tr(p, "§8[§6Spielzeit§8] §7Du hast §e" + open + " §7Spielzeit-Belohnung(en) zum Abholen! §f/playtimerewards"));
            }
        }
    }

    public void forget(UUID id) { notified.remove(id); }

    // ------------------------------------------------------------------ Menue

    private static final class PtrMenu extends Menu {
        private final PlaytimeRewards pr;

        PtrMenu(Power plugin, Player viewer, PlaytimeRewards pr) {
            super(plugin, viewer);
            this.pr = pr;
        }

        @Override protected String title() { return "&8✦ &6Spielzeit-Belohnungen"; }
        @Override protected int rows() { return Math.min(6, 3 + (pr.hours().size() + 6) / 7); }

        @Override
        protected void build() {
            decorate();
            UUID id = viewer.getUniqueId();
            long played = pr.hoursPlayed(id);
            Set<Integer> done = pr.claimed(id);
            List<Integer> slots = innerSlots();
            List<Integer> hours = pr.hours();
            for (int i = 0; i < Math.min(hours.size(), slots.size()); i++) {
                int h = hours.get(i);
                boolean claimed = done.contains(h), avail = !claimed && played >= h;
                Material icon = Material.matchMaterial(pr.cfg.getString("rewards." + h + ".icon", "CLOCK"));
                if (icon == null || !icon.isItem()) icon = Material.CLOCK;
                List<String> lore = new ArrayList<>();
                lore.add("&7Benötigt: &f" + h + " Stunden Spielzeit");
                for (String r : Rewards.describe(plugin, pr.specs(h))) lore.add(" &8» " + r);
                lore.add(claimed ? "&7Bereits abgeholt." : avail ? "&aKlicke zum Abholen!" : "&cNoch " + (h - played) + " Stunde(n).");
                set(slots.get(i), new ItemBuilder(claimed ? Material.LIME_STAINED_GLASS_PANE : avail ? icon : Material.GRAY_STAINED_GLASS_PANE)
                        .name("&6&l" + pr.cfg.getString("rewards." + h + ".name", h + " Stunden")).glow(avail).lore(lore).build(),
                        e -> { if (pr.claim(viewer, h)) refresh(); });
            }
            set(rows() * 9 - 5, new ItemBuilder(Material.CLOCK).name("&e&lDeine Spielzeit").lore("&f" + Fmt.duration(plugin.playtimeSeconds(id) * 1000L)).build());
            set(rows() * 9 - 1, new ItemBuilder(Material.BARRIER).name("&c&lSchließen").build(), e -> viewer.closeInventory());
        }
    }

    // ------------------------------------------------------------------ Befehl

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length > 0 && a[0].equalsIgnoreCase("admin")) return admin(s, a);
        if (!(s instanceof Player p)) { s.sendMessage("Nur im Spiel nutzbar."); return true; }
        new PtrMenu(pl, p, this).open();
        return true;
    }

    private boolean admin(CommandSender s, String[] a) {
        if (!s.hasPermission("power.playtimerewards.admin")) { s.sendMessage("§cDazu hast du keine Rechte."); return true; }
        String prefix = "§8[§6Spielzeit§8] §7";
        if (a.length < 2) {
            s.sendMessage(prefix + "§f/ptr admin list §7| §fadd <Stunden> <Belohnung> §7| §fremove <Stunden> [Nr] §7| §fname <Stunden> <Text> §7| §ficon <Stunden> <Material> §7| §freset <Spieler> §7| §freload");
            return true;
        }
        switch (a[1].toLowerCase(Locale.ROOT)) {
            case "list" -> {
                for (int h : hours()) s.sendMessage(prefix + "§e" + h + "h §8- §f" + cfg.getString("rewards." + h + ".name", "") + " §8: §7" + String.join("§8, §7", specs(h)));
            }
            case "add" -> {
                if (a.length < 4 || !Fmt.isNumber(a[2]) || Integer.parseInt(a[2]) < 1) { s.sendMessage(prefix + "§c/ptr admin add <Stunden> <Belohnung>  §7(z.B. money:5000, key:normal:2, item:DIAMOND:3)"); return true; }
                int h = Integer.parseInt(a[2]);
                String spec = String.join(" ", Arrays.copyOfRange(a, 3, a.length));
                List<String> list = new ArrayList<>(specs(h));
                list.add(spec);
                cfg.set("rewards." + h + ".rewards", list);
                if (!cfg.isSet("rewards." + h + ".name")) cfg.set("rewards." + h + ".name", h + " Stunden");
                if (!cfg.isSet("rewards." + h + ".icon")) cfg.set("rewards." + h + ".icon", "CLOCK");
                save();
                s.sendMessage(prefix + "Belohnung hinzugefügt bei §e" + h + "h§7: §f" + spec);
            }
            case "remove" -> {
                if (a.length < 3 || !Fmt.isNumber(a[2])) { s.sendMessage(prefix + "§c/ptr admin remove <Stunden> [Nr]"); return true; }
                int h = Integer.parseInt(a[2]);
                if (!hours().contains(h)) { s.sendMessage(prefix + "§cKein Meilenstein bei " + h + " Stunden."); return true; }
                if (a.length > 3 && Fmt.isNumber(a[3])) {
                    List<String> list = new ArrayList<>(specs(h));
                    int idx = Integer.parseInt(a[3]) - 1;
                    if (idx < 0 || idx >= list.size()) { s.sendMessage(prefix + "§cUngültige Nummer (1-" + list.size() + ")."); return true; }
                    list.remove(idx);
                    cfg.set("rewards." + h + ".rewards", list);
                } else cfg.set("rewards." + h, null);
                save();
                s.sendMessage(prefix + "Entfernt.");
            }
            case "name" -> {
                if (a.length < 4 || !Fmt.isNumber(a[2]) || !hours().contains(Integer.parseInt(a[2]))) { s.sendMessage(prefix + "§c/ptr admin name <Stunden> <Text>"); return true; }
                cfg.set("rewards." + a[2] + ".name", String.join(" ", Arrays.copyOfRange(a, 3, a.length)));
                save();
                s.sendMessage(prefix + "Name gesetzt.");
            }
            case "icon" -> {
                if (a.length < 4 || !Fmt.isNumber(a[2]) || !hours().contains(Integer.parseInt(a[2]))) { s.sendMessage(prefix + "§c/ptr admin icon <Stunden> <Material>"); return true; }
                Material m = Material.matchMaterial(a[3]);
                if (m == null || !m.isItem()) { s.sendMessage(prefix + "§cUnbekanntes Material."); return true; }
                cfg.set("rewards." + a[2] + ".icon", m.name());
                save();
                s.sendMessage(prefix + "Icon gesetzt.");
            }
            case "reset" -> {
                if (a.length < 3) { s.sendMessage(prefix + "§c/ptr admin reset <Spieler>"); return true; }
                @SuppressWarnings("deprecation") org.bukkit.OfflinePlayer op = Bukkit.getOfflinePlayer(a[2]);
                if (!op.hasPlayedBefore() && !op.isOnline()) { s.sendMessage(prefix + "§cSpieler unbekannt."); return true; }
                pl.store().setString(op.getUniqueId(), "ptr.claimed", "");
                forget(op.getUniqueId());
                s.sendMessage(prefix + "Abgeholte Belohnungen von §f" + a[2] + " §7zurückgesetzt.");
            }
            case "reload" -> { reload(); s.sendMessage(prefix + "Neu geladen."); }
            default -> s.sendMessage(prefix + "§cUnbekannter Unterbefehl.");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1 && s.hasPermission("power.playtimerewards.admin")) out.add("admin");
        else if (a.length == 2 && a[0].equalsIgnoreCase("admin")) out.addAll(List.of("list", "add", "remove", "name", "icon", "reset", "reload"));
        else if (a.length == 3 && a[0].equalsIgnoreCase("admin") && List.of("add", "remove", "name", "icon").contains(a[1].toLowerCase(Locale.ROOT))) for (int h : hours()) out.add(String.valueOf(h));
        else if (a.length == 3 && a[0].equalsIgnoreCase("admin") && a[1].equalsIgnoreCase("reset")) for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
        String cur = a.length == 0 ? "" : a[a.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(x -> !x.toLowerCase(Locale.ROOT).startsWith(cur));
        return out;
    }
}
