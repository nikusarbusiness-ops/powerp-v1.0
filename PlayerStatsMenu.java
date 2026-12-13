package de.power.ext;

import de.power.Power;
import de.power.bat.gui.Menu;
import de.power.bat.utils.ItemBuilder;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** /stats: Spielzeit, Kills, Bloecke, Erze, Geld und weitere Statistiken. */
public final class PlayerStatsMenu extends Menu {

    private final UUID target;
    private final OfflinePlayer off;
    private final String name;
    private final Map<String, Long> st;
    private final long[] seen;
    private final Extensions ext;

    public PlayerStatsMenu(Extensions ext, Power plugin, Player viewer, UUID target, String name, Map<String, Long> stats, long[] seen) {
        super(plugin, viewer);
        this.ext = ext;
        this.target = target;
        this.off = org.bukkit.Bukkit.getOfflinePlayer(target);
        this.name = name;
        this.st = stats;
        this.seen = seen;
    }

    @Override protected String title() { return "&8✦ &6Statistiken &8» &e" + name; }
    @Override protected int rows() { return 5; }

    private long v(String k) { return st.getOrDefault(k, 0L); }
    private static String n(long x) { return String.format(Locale.US, "%,d", x); }

    @Override
    protected void build() {
        decorate();
        boolean online = off.isOnline();
        long play = plugin.playtimeSeconds(target);
        set(4, new ItemBuilder(Material.PLAYER_HEAD).head(off).name("&e&l" + name)
                .lore("&7Status: " + (online ? "&aonline" : "&7offline"),
                        seen[0] > 0 ? "&7Erster Login: &f" + Fmt.date(seen[0]) : "&7Erster Login: &funbekannt",
                        online ? "&7Zuletzt online: &ajetzt" : (seen[1] > 0 ? "&7Zuletzt online: &f" + Fmt.date(seen[1]) + " " + Fmt.time(seen[1]) : "&7Zuletzt online: &funbekannt")).build());

        set(10, new ItemBuilder(Material.CLOCK).name("&6&lSpielzeit")
                .lore("&7Gesamt: &e" + Fmt.duration(play * 1000L), "&7In Stunden: &f" + n(play / 3600)).build());

        long kills = v("kills"), deaths = v("deaths");
        String kd = deaths == 0 ? (kills == 0 ? "0.00" : String.format(Locale.US, "%.2f", (double) kills)) : String.format(Locale.US, "%.2f", (double) kills / deaths);
        set(11, new ItemBuilder(Material.DIAMOND_SWORD).name("&c&lKämpfe")
                .lore("&7Kills: &f" + n(kills), "&7Tode: &f" + n(deaths), "&7K/D: &e" + kd, "&7Mob-Kills: &f" + n(v("mob_kills"))).build());

        set(12, new ItemBuilder(Material.IRON_PICKAXE).name("&a&lBlöcke")
                .lore("&7Abgebaut: &f" + n(v("blocks_mined")), "&7Platziert: &f" + n(v("blocks_placed"))).build());

        long ores = v("ores_mined");
        set(13, new ItemBuilder(Material.DIAMOND_ORE).name("&b&lErze")
                .lore("&7Abgebaute Erze: &f" + n(ores), "&8Details siehe rechts.").build());

        set(14, new ItemBuilder(Material.GOLD_INGOT).name("&6&lGeld")
                .lore("&7Kontostand: &e" + plugin.eco().format(plugin.eco().get(target)),
                        "&7Verdient: &a" + n(v("money_earned")) + "$", "&7Ausgegeben: &c" + n(v("money_spent")) + "$",
                        "&8(inkl. Zahlungen zwischen Spielern)").build());

        set(15, new ItemBuilder(Material.LIGHTNING_ROD).name("&e&l⚡ Blitze")
                .lore("&7Aktuell: &e" + plugin.placeholder(off, "blitze"), "&7Insgesamt verdient: &f" + plugin.placeholder(off, "blitze_total"),
                        "&7AFK-Minuten: &f" + plugin.placeholder(off, "afk_minutes")).build());

        set(16, new ItemBuilder(Material.CHEST).name("&d&lDaily")
                .lore("&7Login-Streak: &e" + plugin.placeholder(off, "daily_streak")).build());

        // Erz-Details
        String[] kinds = {"coal", "copper", "iron", "gold", "redstone", "lapis", "diamond", "emerald", "quartz", "debris"};
        String[] labels = {"Kohle", "Kupfer", "Eisen", "Gold", "Redstone", "Lapis", "Diamant", "Smaragd", "Quarz", "Altes Trümmerteil"};
        int[] slots = {19, 20, 21, 22, 23, 24, 25, 28, 29, 30};
        for (int i = 0; i < kinds.length; i++) {
            set(slots[i], new ItemBuilder(StatTracker.iconForOre(kinds[i])).name("&7" + labels[i]).lore("&7Abgebaut: &f" + n(v("ore_" + kinds[i]))).build());
        }

        set(31, new ItemBuilder(Material.IRON_SWORD).name("&c&lSchaden")
                .lore("&7Ausgeteilt: &f" + n(v("damage_dealt")), "&7Erlitten: &f" + n(v("damage_taken"))).build());
        set(32, new ItemBuilder(Material.LEATHER_BOOTS).name("&9&lBewegung")
                .lore("&7Zu Fuß: &f" + n(v("snap_walk_m")) + " m", "&7Geschwommen: &f" + n(v("snap_swim_m")) + " m",
                        "&7Geflogen: &f" + n(v("snap_fly_m")) + " m", "&7Sprünge: &f" + n(v("snap_jumps"))).build());
        set(33, new ItemBuilder(Material.FISHING_ROD).name("&3&lAngeln")
                .lore("&7Fische gefangen: &f" + n(v("fish_caught"))).build());

        set(39, new ItemBuilder(Material.PLAYER_HEAD).head(off).name("&e&lProfil").lore("&7Zum erweiterten Profil.").build(),
                e -> org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> ext.openProfile(viewer, target, name)));
        set(41, new ItemBuilder(Material.BARRIER).name("&c&lSchließen").lore("&7Menü schließen.").build(), e -> viewer.closeInventory());
    }
}
