package de.power.ext;

import de.power.Power;
import de.power.bat.clan.Clan;
import de.power.bat.gui.Menu;
import de.power.bat.utils.ItemBuilder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Erweitertes Spielerprofil mit Rang, Clan, Freunden, Statistiken, Bio und (fuers Team) Zweitaccounts. */
public final class ProfileMenu extends Menu {

    /** Vorab geladene Daten (alles wird asynchron geholt, bevor das Menue aufgeht). */
    public record Data(Map<String, Long> stats, long[] seen, boolean showStats,
                       List<PunishManager.Alt> alts, int bans, int mutes, int kicks, boolean staffView) { }

    private final Extensions ext;
    private final UUID target;
    private final String name;
    private final OfflinePlayer off;
    private final Data data;

    public ProfileMenu(Extensions ext, Power plugin, Player viewer, UUID target, String name, Data data) {
        super(plugin, viewer);
        this.ext = ext;
        this.target = target;
        this.name = name;
        this.off = Bukkit.getOfflinePlayer(target);
        this.data = data;
    }

    @Override protected String title() { return "&8✦ &6Profil &8» &e" + name; }
    @Override protected int rows() { return 6; }

    private long v(String k) { return data.stats().getOrDefault(k, 0L); }
    private static String n(long x) { return String.format(Locale.US, "%,d", x); }

    @Override
    protected void build() {
        decorate();
        boolean self = viewer.getUniqueId().equals(target);
        Player online = Bukkit.getPlayer(target);
        String bio = plugin.store().getString(target, "profile.bio", "");

        // Kopf: Name, Rang, Status, Bio
        List<String> head = new ArrayList<>();
        String prefix = null;
        if (online != null && plugin.getLuckPerms() != null) {
            try { prefix = plugin.getLuckPerms().getPrefix(online); } catch (Throwable ignored) { }
        }
        head.add("&7Rang: " + (prefix == null || prefix.isBlank() ? "&fSpieler" : prefix));
        head.add("&7Status: " + (online != null ? "&aonline" : "&7offline"));
        if (!bio.isBlank()) { head.add(" "); head.add("&e\"&f" + bio + "&e\""); }
        set(4, new ItemBuilder(Material.PLAYER_HEAD).head(off).name("&e&l" + name).lore(head).build());

        set(10, new ItemBuilder(Material.CLOCK).name("&6&lSpielzeit")
                .lore("&e" + Fmt.duration(plugin.playtimeSeconds(target) * 1000L)).build());
        set(11, new ItemBuilder(Material.WRITABLE_BOOK).name("&b&lBeigetreten")
                .lore(data.seen()[0] > 0 ? "&f" + Fmt.date(data.seen()[0]) : "&funbekannt").build());
        set(12, new ItemBuilder(Material.COMPASS).name("&a&lZuletzt online")
                .lore(online != null ? "&ajetzt" : (data.seen()[1] > 0 ? "&f" + Fmt.date(data.seen()[1]) + " " + Fmt.time(data.seen()[1]) : "&funbekannt")).build());

        Clan clan = plugin.getClanManager().getClan(target);
        set(13, new ItemBuilder(Material.WHITE_BANNER).name("&e&lClan")
                .lore(clan == null ? "&7Kein Clan" : "&7Clan: " + plugin.getClanManager().displayName(clan),
                        clan == null ? "&8" : "&7Mitglieder: &f" + clan.getMembers().size()).build());
        set(14, new ItemBuilder(Material.PLAYER_HEAD).name("&d&lFreunde")
                .lore("&7Freunde: &f" + plugin.getFriendManager().getFriends(target).size()).build());

        if (self || data.staffView()) {
            set(15, new ItemBuilder(Material.GOLD_INGOT).name("&6&lKontostand")
                    .lore("&e" + plugin.eco().format(plugin.eco().get(target)), "&8Nur für dich und das Team sichtbar.").build());
        } else {
            set(15, locked("Kontostand", "Privat"));
        }
        set(16, new ItemBuilder(Material.LIGHTNING_ROD).name("&e&l⚡ Blitze")
                .lore("&e" + plugin.placeholder(off, "blitze")).build());

        if (data.showStats()) {
            long kills = v("kills"), deaths = v("deaths");
            String kd = deaths == 0 ? String.format(Locale.US, "%.2f", (double) kills) : String.format(Locale.US, "%.2f", (double) kills / deaths);
            set(19, new ItemBuilder(Material.DIAMOND_SWORD).name("&c&lKämpfe")
                    .lore("&7Kills: &f" + n(kills), "&7Tode: &f" + n(deaths), "&7K/D: &e" + kd).build());
            set(20, new ItemBuilder(Material.IRON_PICKAXE).name("&a&lBlöcke")
                    .lore("&7Abgebaut: &f" + n(v("blocks_mined")), "&7Platziert: &f" + n(v("blocks_placed"))).build());
            set(21, new ItemBuilder(Material.DIAMOND_ORE).name("&b&lErze").lore("&7Abgebaut: &f" + n(v("ores_mined"))).build());
            set(22, new ItemBuilder(Material.CHEST).name("&d&lDaily").lore("&7Streak: &e" + plugin.placeholder(off, "daily_streak")).build());
            set(23, new ItemBuilder(Material.FISHING_ROD).name("&3&lAngeln").lore("&7Gefangen: &f" + n(v("fish_caught"))).build());
        } else {
            for (int s : new int[]{19, 20, 21, 22, 23}) set(s, locked("Statistik", "Der Spieler zeigt seine Werte nicht"));
        }

        // Bio (nur der Besitzer kann sie aendern)
        if (self) {
            set(28, new ItemBuilder(Material.OAK_SIGN).name("&e&lBio bearbeiten")
                    .lore(bio.isBlank() ? "&7Noch keine Bio gesetzt." : "&7Aktuell: &f" + bio, "&eKlicke, um sie im Chat zu ändern.").build(),
                    e -> plugin.getChatInput().requestText(viewer, "&eSchreibe deine neue &6Bio &e(max. 60 Zeichen) in den Chat.",
                            text -> {
                                String clean = Fmt.plain(text);
                                if (clean.length() > 60) clean = clean.substring(0, 60);
                                plugin.store().setString(target, "profile.bio", clean);
                                viewer.sendMessage(de.power.Lang.tr(viewer, de.power.eco.U.P + "§aBio gespeichert."));
                                ext.openProfile(viewer, target, name);
                            }, () -> ext.openProfile(viewer, target, name)));
        }

        set(30, new ItemBuilder(Material.BOOK).name("&6&lAlle Statistiken").lore("&7Details zu Erzen, Geld und mehr.").build(),
                e -> Bukkit.getScheduler().runTask(plugin, () -> ext.openStats(viewer, target, name)));

        boolean friends = plugin.getFriendManager().areFriends(viewer.getUniqueId(), target);
        if (!self && online != null && !friends) {
            set(31, new ItemBuilder(Material.LIME_DYE).name("&a&lFreund hinzufügen").lore("&7Sendet eine Freundschaftsanfrage.").build(),
                    e -> { viewer.closeInventory(); viewer.performCommand("friend add " + name); });
        } else if (!self && friends) {
            set(31, new ItemBuilder(Material.EMERALD).name("&a&lIhr seid Freunde").lore("&7Nachricht: &f/friend msg " + name).build());
        }

        // Team-Ansicht: Strafen & Zweitaccounts
        if (data.staffView()) {
            List<String> lore = new ArrayList<>();
            PunishManager pm = ext.punish();
            PunishManager.Punishment ban = pm.activeBan(target);
            lore.add(ban != null ? "&cGebannt &8(" + ban.reason() + ")" : "&aNicht gebannt");
            lore.add("&7Strafen: &cBans " + data.bans() + " &8| &6Mutes " + data.mutes() + " &8| &eKicks " + data.kicks());
            lore.add(" ");
            if (data.alts().isEmpty()) lore.add("&7Zweitaccounts (gleiche IP): &akeine");
            else {
                lore.add("&7Mögliche Zweitaccounts (gleiche IP):");
                int shown = 0;
                for (PunishManager.Alt a : data.alts()) {
                    if (shown++ >= 8) { lore.add("&8... und " + (data.alts().size() - 8) + " weitere"); break; }
                    lore.add(" &8• " + (pm.activeBan(a.uuid()) != null ? "&c" : "&f") + a.name() + (pm.activeBan(a.uuid()) != null ? " &c[GEBANNT]" : ""));
                }
            }
            lore.add(" ");
            lore.add("&eKlicke für &f/baninfo " + name);
            set(34, new ItemBuilder(Material.IRON_BARS).name("&c&lModeration").lore(lore).build(),
                    e -> { viewer.closeInventory(); viewer.performCommand("baninfo " + name); });
        }

        set(49, new ItemBuilder(Material.BARRIER).name("&c&lSchließen").lore("&7Menü schließen.").build(), e -> viewer.closeInventory());
    }
}
