package de.power.ext;

import de.power.Power;
import de.power.bat.gui.Menu;
import de.power.bat.utils.ItemBuilder;
import org.bukkit.Material;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Editor fuer den Bossbar-Maker: Liste aller Bossbars bzw. Einstellungen einer einzelnen Bossbar. */
public final class BossBarMenu extends Menu {

    private final BossBars mgr;
    private final BossBars.Bar bar;   // null = Liste

    public BossBarMenu(Power plugin, BossBars mgr, Player viewer, BossBars.Bar bar) {
        super(plugin, viewer);
        this.mgr = mgr;
        this.bar = bar;
    }

    @Override protected String title() { return bar == null ? "&8✦ &dBossbar-Maker" : "&8✦ &dBossbar &8» &f" + bar.id; }
    @Override protected int rows() { return bar == null ? 6 : 5; }

    private void reopen(BossBars.Bar b) {
        org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> new BossBarMenu(plugin, mgr, viewer, b).open());
    }

    @Override
    protected void build() {
        decorate();
        if (bar == null) buildList(); else buildEditor();
    }

    private void buildList() {
        List<BossBars.Bar> list = new ArrayList<>();
        for (BossBars.Bar b : mgr.all()) if (!b.temp) list.add(b);
        List<Integer> slots = innerSlots();
        for (int i = 0; i < Math.min(list.size(), slots.size() - 7); i++) {
            BossBars.Bar b = list.get(i);
            set(slots.get(i), new ItemBuilder(b.visible ? Material.DRAGON_HEAD : Material.SKELETON_SKULL)
                    .name("&f" + b.id).glow(b.visible)
                    .lore("&7Vorschau: &r" + Fmt.color(b.text), "&7Status: " + (b.visible ? "&aangezeigt" : "&cversteckt"), " ", "&eKlicke zum Bearbeiten.").build(),
                    e -> reopen(b));
        }
        set(49, new ItemBuilder(Material.LIME_DYE).name("&a&lNeue Bossbar").lore("&7Name und Text per Chat eingeben.").build(),
                e -> plugin.getChatInput().requestText(viewer, "&eSchreibe den &6Namen &edeiner neuen Bossbar (Buchstaben/Zahlen, z.B. &fevent1&e).",
                        name -> {
                            if (!name.matches("[A-Za-z0-9_-]{1,24}") || mgr.get(name) != null) {
                                viewer.sendMessage("§cUngültiger oder schon vergebener Name.");
                                reopen(null);
                                return;
                            }
                            plugin.getChatInput().requestText(viewer, "&eJetzt den &6Text &e(Farben mit &&, &#ff8800, <rainbow>Text</rainbow>).",
                                    text -> {
                                        BossBars.Bar nb = mgr.create(name, false);
                                        nb.text = text;
                                        mgr.save();
                                        reopen(nb);
                                    }, () -> reopen(null));
                        }, () -> reopen(null)));
        set(53, new ItemBuilder(Material.BARRIER).name("&c&lSchließen").build(), e -> viewer.closeInventory());
    }

    private void buildEditor() {
        BossBars.Bar b = bar;
        set(4, new ItemBuilder(Material.NAME_TAG).name("&f" + b.id).lore("&7Vorschau:", "&r" + Fmt.color(b.rainbow ? "<rainbow>" + Fmt.plain(b.text) + "</rainbow>" : (b.bold ? "&l" : "") + b.text),
                " ", "&eKlicke, um den Text zu ändern.").build(),
                e -> plugin.getChatInput().requestText(viewer, "&eSchreibe den neuen &6Text &e(&&-Codes, &#ff8800, <rainbow>..</rainbow>, <gradient:#ff0000:#0000ff>..</gradient>).",
                        text -> { b.text = text; mgr.refreshViewers(b); mgr.save(); reopen(b); }, () -> reopen(b)));

        set(10, toggleItem(Material.LIME_DYE, Material.GRAY_DYE, "&a&lAngezeigt", "&7Zeigt die Bossbar allen Spielern.", b.visible),
                e -> { if (b.visible) mgr.hide(b); else mgr.show(b); mgr.save(); reopen(b); });
        set(11, toggleItem(Material.WRITABLE_BOOK, Material.BOOK, "&f&lFett", "&7Schreibt den Text fett.", b.bold),
                e -> { b.bold = !b.bold; mgr.refreshViewers(b); mgr.save(); reopen(b); });
        set(12, toggleItem(Material.AMETHYST_SHARD, Material.GRAY_DYE, "&d&lRegenbogen-Text", "&7Der Text wechselt ständig die Farben.", b.rainbow),
                e -> { b.rainbow = !b.rainbow; mgr.refreshViewers(b); mgr.save(); reopen(b); });
        set(13, toggleItem(Material.PRISMARINE_SHARD, Material.GRAY_DYE, "&b&lFarbwechsel (Balken)", "&7Der Balken wechselt seine Farbe.", b.cycle),
                e -> { b.cycle = !b.cycle; mgr.refreshViewers(b); mgr.save(); reopen(b); });

        set(19, new ItemBuilder(Material.PAINTING).name("&6&lBalkenfarbe").lore("&7Aktuell: &f" + b.color.name().toLowerCase(Locale.ROOT), "&eKlicke für die nächste Farbe.").build(),
                e -> { BarColor[] v = BarColor.values(); b.color = v[(b.color.ordinal() + 1) % v.length]; b.cycle = false; mgr.refreshViewers(b); mgr.save(); reopen(b); });
        set(20, new ItemBuilder(Material.COMPARATOR).name("&6&lStil").lore("&7Aktuell: &f" + b.style.name().toLowerCase(Locale.ROOT), "&eKlicke für den nächsten Stil.").build(),
                e -> { BarStyle[] v = BarStyle.values(); b.style = v[(b.style.ordinal() + 1) % v.length]; mgr.refreshViewers(b); mgr.save(); reopen(b); });
        set(21, new ItemBuilder(Material.REPEATER).name("&6&lFortschritt").lore("&7Aktuell: &f" + Math.round(b.progress * 100) + "%", "&eLinksklick: +10%  &eRechtsklick: -10%").build(),
                e -> {
                    int cur = (int) Math.round(b.progress * 100);
                    cur = e.isRightClick() ? Math.max(0, cur - 10) : Math.min(100, cur + 10);
                    b.progress = cur / 100.0; b.endAt = 0; mgr.refreshViewers(b); mgr.save(); reopen(b);
                });
        set(22, new ItemBuilder(Material.CLOCK).name("&6&lTimer").lore("&7Der Balken zählt herunter und verschwindet.", "&eKlicke und gib eine Dauer ein (z.B. 5m).").build(),
                e -> plugin.getChatInput().requestText(viewer, "&eGib die &6Dauer &ean (z.B. &f30s&e, &f5m&e, &f1h&e).",
                        text -> {
                            long ms = Fmt.parseDuration(text);
                            if (ms <= 0) viewer.sendMessage("§cUngültige Dauer.");
                            else { mgr.timer(b, ms); mgr.show(b); mgr.save(); }
                            reopen(b);
                        }, () -> reopen(b)));
        set(23, new ItemBuilder(Material.PLAYER_HEAD).name("&6&lSichtbar für").lore("&7Permission: &f" + (b.permission.isEmpty() ? "alle Spieler" : b.permission), "&eKlicke, um eine Permission zu setzen (oder 'none').").build(),
                e -> plugin.getChatInput().requestText(viewer, "&eSchreibe die &6Permission &e(oder &fnone &efür alle).",
                        text -> { b.permission = text.equalsIgnoreCase("none") ? "" : text; mgr.refreshViewers(b); mgr.save(); reopen(b); }, () -> reopen(b)));

        set(31, new ItemBuilder(Material.TNT).name("&c&lLöschen").lore("&7Löscht diese Bossbar.").build(),
                e -> { mgr.delete(b.id); mgr.save(); reopen(null); });
        back(36, () -> new BossBarMenu(plugin, mgr, viewer, null));
        set(40, new ItemBuilder(Material.BARRIER).name("&c&lSchließen").build(), e -> viewer.closeInventory());
    }

    private static org.bukkit.inventory.ItemStack toggleItem(Material on, Material off, String name, String desc, boolean state) {
        return new ItemBuilder(state ? on : off).name(name).glow(state).lore(desc, "&7Status: " + (state ? "&aan" : "&caus"), "&eKlicke zum Umschalten.").build();
    }
}
