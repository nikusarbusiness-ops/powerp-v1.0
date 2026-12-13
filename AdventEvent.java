package de.power.ext;

import de.power.Lang;
import de.power.Power;
import de.power.bat.gui.Menu;
import de.power.bat.utils.ItemBuilder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.boss.BarColor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * Adventskalender mit 24 Tuerchen. Der Kalender hat einen frei waehlbaren Namen (z.B. "2026"), jeder Name hat
 * seinen eigenen Fortschritt. Tuerchen n oeffnet sich n-1 Tage nach dem Start des Events.
 */
public final class AdventEvent extends GameEvent {

    private static final ZoneId ZONE = ZoneId.systemDefault();
    private YamlConfiguration cfg;

    public AdventEvent(Power pl, EventManager mgr) {
        super(pl, mgr, "advent");
    }

    @Override public String name() { return "&c&l🎄 Adventskalender &f" + calendarName(); }
    @Override public Material icon() { return Material.CANDLE; }
    @Override public String command() { return "/advent"; }
    @Override public BarColor barColor() { return BarColor.RED; }

    @Override
    public List<String> description() {
        return List.of("&7Jeden Tag ein neues Türchen!", "&7Insgesamt &f24 Türchen &7mit Belohnungen.", "&7Kalender: &f" + calendarName());
    }

    @Override
    public String barText() {
        int today = unlockedDoors();
        return "&c🎄 ADVENTSKALENDER " + calendarName() + " &8| &fHeute: Türchen &e" + Math.min(24, today) + " &8| &7/advent";
    }

    public String calendarName() {
        return data("name", String.valueOf(LocalDate.now(ZONE).getYear()));
    }

    public void setCalendarName(String name) {
        setData("name", name);
        mgr.save();
    }

    @Override
    public void onEnable() { reload(); }

    @Override
    public void reload() {
        File f = new File(pl.getDataFolder(), "advent.yml");
        if (!f.exists()) pl.saveResource("advent.yml", false);
        cfg = YamlConfiguration.loadConfiguration(f);
    }

    /** Anzahl der Tage seit dem Start (Tuerchen 1 = Starttag). */
    private int unlockedDoors() {
        if (!active || startedAt <= 0) return 0;
        LocalDate start = Instant.ofEpochMilli(startedAt).atZone(ZONE).toLocalDate();
        long days = java.time.temporal.ChronoUnit.DAYS.between(start, LocalDate.now(ZONE));
        return (int) Math.max(0, Math.min(24, days + 1));
    }

    private LocalDate unlockDate(int door) {
        return Instant.ofEpochMilli(startedAt).atZone(ZONE).toLocalDate().plusDays(door - 1L);
    }

    private String key() { return "advent." + calendarName().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_"); }

    private Set<Integer> opened(UUID id) {
        Set<Integer> out = new TreeSet<>();
        String csv = pl.store().getString(id, key(), "");
        if (csv.isEmpty()) return out;
        for (String s : csv.split(",")) if (Fmt.isNumber(s)) out.add(Integer.parseInt(s));
        return out;
    }

    private void markOpened(UUID id, Set<Integer> set) {
        StringBuilder sb = new StringBuilder();
        for (int n : set) { if (sb.length() > 0) sb.append(','); sb.append(n); }
        pl.store().setString(id, key(), sb.toString());
    }

    private List<String> rewards(int door) {
        List<String> l = cfg.getStringList("doors." + door);
        return l;
    }

    @Override
    public void openMenu(Player p) {
        if (!active) { notActive(p); return; }
        new AdventMenu(pl, p, this).open();
    }

    /** Fuer /advent: nur wenn das Event aktiv ist. */
    public void notActive(Player p) {
        String msg = "§8[§cAdvent§8] §7Der Adventskalender ist gerade nicht aktiv.";
        if (scheduled > 0) msg += " §7Start: §f" + Fmt.dateTime(scheduled);
        p.sendMessage(Lang.tr(p, msg));
    }

    @Override
    public void onJoin(Player p) {
        int unlocked = unlockedDoors();
        if (unlocked <= 0) return;
        Set<Integer> done = opened(p.getUniqueId());
        boolean catchUp = cfg.getBoolean("catch-up", true);
        int open = 0;
        for (int d = 1; d <= unlocked; d++) if (!done.contains(d) && (catchUp || d == unlocked)) open++;
        if (open > 0) p.sendMessage(Lang.tr(p, "§8[§cAdvent§8] §7Du hast §e" + open + " §7ungeöffnete(s) Türchen! §f/advent"));
    }

    @Override
    public void extras(List<EventsMenu.Extra> list, Player viewer) {
        list.add(new EventsMenu.Extra(new ItemBuilder(Material.NAME_TAG).name("&c&lKalender-Name")
                .lore("&7Aktuell: &f" + calendarName(), "&7Jeder Name hat einen eigenen Fortschritt", "&7(neuer Name = neuer Kalender für alle).", "&eKlicke, um einen Namen einzugeben.").build(),
                c -> pl.getChatInput().requestText(viewer, "&eWie soll der Kalender heißen? (z.B. &f2026&e)",
                        text -> {
                            String clean = Fmt.plain(text);
                            if (clean.length() > 20 || clean.isBlank()) viewer.sendMessage("§cUngültiger Name (max. 20 Zeichen).");
                            else { setCalendarName(clean); viewer.sendMessage("§aKalender heißt jetzt §f" + clean); }
                            Bukkit.getScheduler().runTask(pl, () -> new EventsMenu(pl, mgr, viewer, this).open());
                        }, () -> new EventsMenu(pl, mgr, viewer, this).open())));
        list.add(new EventsMenu.Extra(new ItemBuilder(Material.WRITABLE_BOOK).name("&e&lBelohnungen")
                .lore("&7Die Belohnungen stehen in der Datei", "&fplugins/Power/advent.yml", "&7Nach dem Ändern: &f/power reload").build(), c -> { }));
    }

    // ------------------------------------------------------------------ Menue

    private static final class AdventMenu extends Menu {
        private final AdventEvent ev;

        AdventMenu(Power plugin, Player viewer, AdventEvent ev) {
            super(plugin, viewer);
            this.ev = ev;
        }

        @Override protected String title() { return "&8🎄 &cAdventskalender &8» &f" + ev.calendarName(); }
        @Override protected int rows() { return 6; }

        @Override
        protected void build() {
            decorate();
            UUID id = viewer.getUniqueId();
            Set<Integer> done = ev.opened(id);
            int unlocked = ev.unlockedDoors();
            boolean catchUp = ev.cfg.getBoolean("catch-up", true);
            for (int i = 0; i < 24; i++) {
                int door = i + 1;
                int slot = (1 + i / 6) * 9 + 1 + (i % 6);
                boolean opened = done.contains(door);
                boolean unlockedNow = door <= unlocked && (catchUp || door == unlocked);
                List<String> lore = new ArrayList<>();
                Material m;
                String name;
                if (opened) {
                    m = Material.LIME_STAINED_GLASS_PANE; name = "&a&lTürchen " + door; lore.add("&7Bereits geöffnet.");
                } else if (unlockedNow) {
                    m = Material.CHEST; name = "&e&lTürchen " + door; lore.add("&aBereit zum Öffnen!");
                    for (String r : Rewards.describe(plugin, ev.rewards(door))) lore.add(" &8» " + r);
                    lore.add(" "); lore.add("&eKlicke zum Öffnen.");
                } else if (door <= unlocked) {
                    m = Material.BARRIER; name = "&7Türchen " + door; lore.add("&cVerpasst.");
                } else {
                    m = Material.RED_STAINED_GLASS_PANE; name = "&c&lTürchen " + door;
                    lore.add("&7Öffnet am &f" + String.format("%02d.%02d.", ev.unlockDate(door).getDayOfMonth(), ev.unlockDate(door).getMonthValue()));
                    if (door == 24) lore.add("&6Das Hauptgeschenk wartet!");
                }
                set(slot, new ItemBuilder(m).name(name).amount(door).glow(unlockedNow && !opened).lore(lore).build(), click -> openDoor(door));
            }
            set(16, new ItemBuilder(Material.PAPER).name("&c&lAdventskalender &f" + ev.calendarName())
                    .lore("&7Geöffnet: &f" + done.size() + "&8/&f24", "&7Heute offen: &f" + unlocked + " Türchen",
                            ev.endAt > 0 ? "&7Endet in: &f" + Fmt.duration(ev.remaining()) : "&7Läuft unbegrenzt").build());
            set(49, new ItemBuilder(Material.BARRIER).name("&c&lSchließen").build(), e -> viewer.closeInventory());
        }

        private void openDoor(int door) {
            if (!ev.active) { ev.notActive(viewer); viewer.closeInventory(); return; }
            UUID id = viewer.getUniqueId();
            Set<Integer> done = ev.opened(id);
            int unlocked = ev.unlockedDoors();
            boolean catchUp = ev.cfg.getBoolean("catch-up", true);
            if (done.contains(door)) return;
            if (door > unlocked || (!catchUp && door != unlocked)) {
                viewer.sendMessage(Lang.tr(viewer, "§8[§cAdvent§8] §cDieses Türchen kannst du jetzt nicht öffnen."));
                return;
            }
            done.add(door);
            ev.markOpened(id, done);   // zuerst speichern, damit nichts doppelt vergeben wird
            List<String> given = Rewards.give(plugin, viewer, ev.rewards(door));
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);
            viewer.sendMessage(Lang.tr(viewer, "§8[§cAdvent§8] §7Türchen §e" + door + " §7geöffnet!"));
            for (String g : given) viewer.sendMessage("   §8» " + g);
            if (door == 24) Bukkit.broadcastMessage("§8[§cAdvent§8] §e" + viewer.getName() + " §7hat das letzte Türchen geöffnet! §6Frohe Weihnachten!");
            refresh();
        }
    }
}
