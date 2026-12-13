package de.power.ext;

import de.power.Power;
import de.power.bat.gui.Menu;
import de.power.bat.utils.ItemBuilder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** /events: Uebersicht aller Events und (fuer das Team) Editor mit Start/Stop, Dauer, Start- und Endzeit. */
public final class EventsMenu extends Menu {

    public record Extra(ItemStack item, Consumer<InventoryClickEvent> action) { }

    private final EventManager mgr;
    private final GameEvent ev;   // null = Liste

    public EventsMenu(Power plugin, EventManager mgr, Player viewer, GameEvent ev) {
        super(plugin, viewer);
        this.mgr = mgr;
        this.ev = ev;
    }

    private boolean admin() { return viewer.hasPermission("power.events.admin"); }

    @Override protected String title() { return ev == null ? "&8✦ &6Events" : "&8✦ &6Event &8» &e" + Fmt.plain(ev.name()); }
    @Override protected int rows() { return ev == null ? 5 : 6; }

    private void reopen(GameEvent e) {
        Bukkit.getScheduler().runTask(plugin, () -> new EventsMenu(plugin, mgr, viewer, e).open());
    }

    @Override
    protected void build() {
        decorate();
        if (ev == null) buildList(); else buildEditor();
    }

    private String status(GameEvent e) {
        if (e.active) return "&aAktiv" + (e.endAt > 0 ? " &8(&7noch " + Fmt.duration(e.remaining()) + "&8)" : " &8(&7unbegrenzt&8)");
        if (e.scheduled > 0) return "&eGeplant &8(&7" + Fmt.dateTime(e.scheduled) + "&8)";
        return "&7Inaktiv";
    }

    private void buildList() {
        int[] slots = {11, 13, 15, 20, 22, 24};
        int i = 0;
        for (GameEvent e : mgr.all()) {
            if (i >= slots.length) break;
            List<String> lore = new ArrayList<>(e.description());
            lore.add(" ");
            lore.add("&7Status: " + status(e));
            if (e.active && !e.command().isEmpty()) lore.add("&7Befehl: &f" + e.command());
            lore.add(" ");
            lore.add(admin() ? "&eKlicke zum Bearbeiten." : (e.active ? "&eKlicke zum Öffnen." : "&8Aktuell nicht aktiv."));
            if (admin() && e.active) lore.add("&eShift+Klick: &7Event öffnen");
            set(slots[i++], new ItemBuilder(e.icon()).name(e.name()).glow(e.active).lore(lore).build(), click -> {
                if (admin() && !click.isShiftClick()) reopen(e);
                else if (e.active) Bukkit.getScheduler().runTask(plugin, () -> e.openMenu(viewer));
                else viewer.sendMessage(de.power.Lang.tr(viewer, "§8[§6Event§8] §7Dieses Event ist gerade nicht aktiv."));
            });
        }
        set(40, new ItemBuilder(Material.BARRIER).name("&c&lSchließen").build(), e -> viewer.closeInventory());
    }

    private void adjustDuration(long delta) {
        long now = System.currentTimeMillis();
        if (ev.active) {
            long end = ev.endAt == 0 ? now + Math.max(delta, 0) : ev.endAt + delta;
            ev.endAt = Math.max(now + 60_000L, end);
            ev.duration = ev.endAt - ev.startedAt;
        } else {
            ev.duration = Math.max(0, ev.duration + delta);
        }
        mgr.save();
        reopen(ev);
    }

    private void buildEditor() {
        if (!admin()) { buildList(); return; }
        GameEvent e = ev;
        List<String> info = new ArrayList<>();
        info.add("&7Status: " + status(e));
        if (e.active) info.add("&7Gestartet: &f" + Fmt.dateTime(e.startedAt));
        if (e.active && e.endAt > 0) info.add("&7Endet: &f" + Fmt.dateTime(e.endAt));
        info.add("&7Geplante Dauer: &f" + (e.duration > 0 ? Fmt.duration(e.duration) : "unbegrenzt"));
        if (e.scheduled > 0) info.add("&7Start geplant: &f" + Fmt.dateTime(e.scheduled));
        set(4, new ItemBuilder(e.icon()).name(e.name()).glow(e.active).lore(info).build());

        if (e.active) {
            set(10, new ItemBuilder(Material.RED_CONCRETE).name("&c&lEvent stoppen").lore("&7Beendet das Event sofort.").build(),
                    c -> { mgr.stopEvent(e); reopen(e); });
        } else {
            set(10, new ItemBuilder(Material.LIME_CONCRETE).name("&a&lEvent starten")
                    .lore("&7Startet sofort mit der geplanten Dauer:", "&f" + (e.duration > 0 ? Fmt.duration(e.duration) : "unbegrenzt")).build(),
                    c -> { mgr.startEvent(e, e.duration); reopen(e); });
        }

        // Dauer anpassen
        long[] deltas = {-86_400_000L, -3_600_000L, -600_000L, 600_000L, 3_600_000L, 86_400_000L};
        String[] names = {"&c-1 Tag", "&c-1 Stunde", "&c-10 Minuten", "&a+10 Minuten", "&a+1 Stunde", "&a+1 Tag"};
        int[] slots = {19, 20, 21, 23, 24, 25};
        for (int i = 0; i < deltas.length; i++) {
            long d = deltas[i];
            set(slots[i], new ItemBuilder(d < 0 ? Material.RED_STAINED_GLASS_PANE : Material.LIME_STAINED_GLASS_PANE).name(names[i])
                    .lore("&7Ändert die " + (e.active ? "Restzeit" : "geplante Dauer") + ".").build(), c -> adjustDuration(d));
        }
        set(22, new ItemBuilder(Material.CLOCK).name("&6&lDauer")
                .lore("&7" + (e.active ? "Restzeit: &f" + (e.endAt > 0 ? Fmt.duration(e.remaining()) : "unbegrenzt") : "Geplant: &f" + (e.duration > 0 ? Fmt.duration(e.duration) : "unbegrenzt")),
                        "&eKlicke: Dauer per Chat eingeben (z.B. 7d, 12h).").build(),
                c -> plugin.getChatInput().requestText(viewer, "&eGib die &6Dauer &ean (z.B. &f7d&e, &f12h&e, &f1d12h&e) oder &funbegrenzt&e.",
                        text -> {
                            if (text.equalsIgnoreCase("unbegrenzt")) { if (e.active) e.endAt = 0; e.duration = 0; mgr.save(); }
                            else {
                                long ms = Fmt.parseDuration(text);
                                if (ms <= 0) viewer.sendMessage("§cUngültige Dauer.");
                                else if (e.active) { e.endAt = System.currentTimeMillis() + ms; e.duration = e.endAt - e.startedAt; mgr.save(); }
                                else { e.duration = ms; mgr.save(); }
                            }
                            reopen(e);
                        }, () -> reopen(e)));

        set(28, new ItemBuilder(Material.COMPASS).name("&b&lStartzeit setzen")
                .lore("&7Plant den automatischen Start.", "&7Beispiele: &f18:00&7, &f24.12.2026 18:00&7, &fin 2h", "&eKlicke und schreibe die Zeit in den Chat.").build(),
                c -> plugin.getChatInput().requestText(viewer, "&eWann soll das Event &6starten&e? (z.B. &f18:00&e, &f24.12.2026 18:00&e, &fin 2h&e)",
                        text -> {
                            long when = EventManager.parseWhen(text);
                            if (when <= System.currentTimeMillis()) viewer.sendMessage("§cUngültige oder vergangene Zeit.");
                            else { e.scheduled = when; mgr.save(); viewer.sendMessage("§aStart geplant für §f" + Fmt.dateTime(when)); }
                            reopen(e);
                        }, () -> reopen(e)));
        set(29, new ItemBuilder(Material.RECOVERY_COMPASS).name("&d&lEndzeit setzen")
                .lore("&7Legt fest, wann das Event endet.", "&7Beispiele: &f31.12.2026 23:59&7, &fin 7d", "&eKlicke und schreibe die Zeit in den Chat.").build(),
                c -> plugin.getChatInput().requestText(viewer, "&eWann soll das Event &6enden&e? (z.B. &f31.12.2026 23:59&e, &fin 7d&e)",
                        text -> {
                            long when = EventManager.parseWhen(text);
                            if (when <= System.currentTimeMillis()) viewer.sendMessage("§cUngültige oder vergangene Zeit.");
                            else if (e.active) { e.endAt = when; e.duration = when - e.startedAt; mgr.save(); viewer.sendMessage("§aEnde gesetzt auf §f" + Fmt.dateTime(when)); }
                            else {
                                long from = e.scheduled > 0 ? e.scheduled : System.currentTimeMillis();
                                if (when <= from) viewer.sendMessage("§cDas Ende muss nach dem Start liegen.");
                                else { e.duration = when - from; mgr.save(); viewer.sendMessage("§aDauer gesetzt auf §f" + Fmt.duration(e.duration)); }
                            }
                            reopen(e);
                        }, () -> reopen(e)));
        set(30, new ItemBuilder(Material.BARRIER).name("&c&lZeitplan löschen").lore("&7Entfernt die geplante Startzeit.").build(),
                c -> { e.scheduled = 0; mgr.save(); reopen(e); });
        if (e.active && !e.command().isEmpty()) {
            set(32, new ItemBuilder(Material.ENDER_EYE).name("&e&lEvent öffnen").lore("&7Öffnet das Spieler-Menü (" + e.command() + ").").build(),
                    c -> Bukkit.getScheduler().runTask(plugin, () -> e.openMenu(viewer)));
        }

        // event-spezifische Knoepfe
        List<Extra> extras = new ArrayList<>();
        e.extras(extras, viewer);
        int[] xs = {37, 38, 39, 40, 41, 42, 43};
        for (int i = 0; i < Math.min(extras.size(), xs.length); i++) set(xs[i], extras.get(i).item(), extras.get(i).action());

        back(45, () -> new EventsMenu(plugin, mgr, viewer, null));
        set(49, new ItemBuilder(Material.BARRIER).name("&c&lSchließen").build(), c -> viewer.closeInventory());
    }
}
