package de.power.ext;

import de.power.Lang;
import de.power.Power;
import de.power.Settings;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.*;

/**
 * Buendelt die Erweiterungen: Ban-System, Stats/Profile, Protokoll (/co), Event-Panel mit Adventskalender,
 * Treasure Hunt und Sommer Splash, Playtime Rewards, Ankuendigungen und den Bossbar-Maker.
 * Alles teilt sich eine SQLite-Datenbank (plugins/Power/power.db).
 */
public final class Extensions implements Listener {

    private final Power pl;
    private Db db;
    private PunishManager punish;
    private StatTracker stats;
    private CoreLog co;
    private BossBars bars;
    private EventManager events;
    private PlaytimeRewards ptr;
    private Announcer announcer;
    private AdventEvent advent;
    private TreasureEvent treasure;
    private SplashEvent splash;

    public Extensions(Power pl) {
        this.pl = pl;
    }

    public PunishManager punish() { return punish; }
    public EventManager events() { return events; }

    public void enable() throws Exception {
        db = new Db(pl);
        db.open();
        db.schema(PunishManager.schema());
        db.schema(StatTracker.schema());
        db.schema(CoreLog.schema());
        db.schema(TreasureEvent.schema());
        db.schema(SplashEvent.schema());

        punish = new PunishManager(pl, db);
        punish.load();
        stats = new StatTracker(pl, db);
        stats.start();
        co = new CoreLog(pl, db);
        co.start();
        bars = new BossBars(pl);
        bars.start();
        events = new EventManager(pl, bars);
        advent = new AdventEvent(pl, events);
        treasure = new TreasureEvent(pl, events, db);
        splash = new SplashEvent(pl, events, db);
        events.register(advent);
        events.register(treasure);
        events.register(splash);
        events.start();
        ptr = new PlaytimeRewards(pl);
        ptr.start();
        announcer = new Announcer(pl);
        announcer.start();

        for (Listener l : new Listener[]{punish, stats, co, bars, events, treasure, splash, this}) Bukkit.getPluginManager().registerEvents(l, pl);

        PunishCommands pc = new PunishCommands(punish);
        for (String c : new String[]{"ban", "tempban", "unban", "kick", "mute", "tempmute", "unmute", "banhistory", "baninfo", "2ip"}) register(c, pc);
        register("stats", new ProfileCommands(false));
        register("profile", new ProfileCommands(true));
        register("co", co);
        register("events", events);
        register("advent", new SimpleOpen(() -> advent, "advent"));
        register("treasure", treasure);
        register("treasurehunt", treasure);
        register("powerticket", treasure);
        register("splash", splash);
        register("playtimerewards", ptr);
        register("announce", announcer);
        register("bossbar", bars);
        overrideBuiltin("ban", "kick", "bossbar");
        pl.getLogger().info("Erweiterungen aktiv: Ban-System, Stats, Protokoll (/co), Events (Advent, Treasure Hunt, Sommer Splash), Playtime Rewards, Ankündigungen, Bossbar-Maker.");
    }

    public void disable() {
        try { if (events != null) events.stop(); } catch (Throwable t) { pl.getLogger().warning("Events: " + t.getMessage()); }
        try { if (bars != null) bars.stop(); } catch (Throwable t) { pl.getLogger().warning("Bossbars: " + t.getMessage()); }
        try { if (co != null) co.flush(); } catch (Throwable t) { pl.getLogger().warning("Protokoll: " + t.getMessage()); }
        try { if (stats != null) stats.stop(); } catch (Throwable t) { pl.getLogger().warning("Statistiken: " + t.getMessage()); }
        if (db != null) db.close();
    }

    /** /power reload: Konfig-Dateien der Erweiterungen neu einlesen. */
    public void reload() {
        if (advent != null) advent.reload();
        if (treasure != null) treasure.reload();
        if (splash != null) splash.reload();
        if (ptr != null) ptr.reload();
        if (announcer != null) announcer.reload();
    }

    // ------------------------------------------------------------------ Befehle registrieren

    private void register(String name, CommandExecutor ex) {
        PluginCommand pc = pl.getCommand(name);
        if (pc == null) { pl.getLogger().warning("Befehl /" + name + " fehlt in der plugin.yml."); return; }
        pc.setExecutor(pl.wrap(ex));
        if (ex instanceof TabCompleter tc) pc.setTabCompleter(tc);
    }

    /** Ersetzt eingebaute Befehle (z.B. das Vanilla-/ban), die sonst Vorrang haetten. */
    @SuppressWarnings("unchecked")
    private void overrideBuiltin(String... names) {
        try {
            Object server = Bukkit.getServer();
            Object map = server.getClass().getMethod("getCommandMap").invoke(server);
            Map<String, Command> known = (Map<String, Command>) map.getClass().getMethod("getKnownCommands").invoke(map);
            for (String n : names) {
                PluginCommand mine = pl.getCommand(n);
                if (mine != null) known.put(n, mine);
            }
        } catch (Throwable t) {
            pl.getLogger().fine("Eingebaute Befehle konnten nicht ersetzt werden: " + t.getMessage() + " (nutze /power:<befehl>)");
        }
    }

    // ------------------------------------------------------------------ Stats & Profil

    public boolean canViewStats(Player viewer, UUID target) {
        if (viewer.getUniqueId().equals(target) || viewer.hasPermission("power.stats.bypass") || viewer.hasPermission("power.mod.info")) return true;
        return Settings.allows(target, "stats_visibility", viewer.getUniqueId());
    }

    public void openStats(Player viewer, UUID target, String name) {
        if (!canViewStats(viewer, target)) {
            viewer.sendMessage(Lang.tr(viewer, "§8[§6Stats§8] §c" + name + " zeigt seine Statistiken nicht."));
            return;
        }
        stats.read(target, map -> punish.seen(target, seen -> {
            if (viewer.isOnline()) new PlayerStatsMenu(this, pl, viewer, target, name, map, seen).open();
        }));
    }

    public void openProfile(Player viewer, UUID target, String name) {
        boolean staff = viewer.hasPermission("power.mod.info");
        boolean show = canViewStats(viewer, target);
        stats.read(target, map -> punish.seen(target, seen -> {
            if (!viewer.isOnline()) return;
            if (!staff) {
                new ProfileMenu(this, pl, viewer, target, name, new ProfileMenu.Data(map, seen, show, List.of(), 0, 0, 0, false)).open();
                return;
            }
            punish.alts(target, alts -> punish.history(target, hist -> {
                int bans = 0, mutes = 0, kicks = 0;
                for (PunishManager.Punishment p : hist) {
                    switch (p.type()) { case PunishManager.BAN -> bans++; case PunishManager.MUTE -> mutes++; default -> kicks++; }
                }
                if (viewer.isOnline()) new ProfileMenu(this, pl, viewer, target, name, new ProfileMenu.Data(map, seen, true, alts, bans, mutes, kicks, true)).open();
            }));
        }));
    }

    private final class ProfileCommands implements TabExecutor {
        private final boolean profile;

        ProfileCommands(boolean profile) { this.profile = profile; }

        @Override
        public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
            if (!(s instanceof Player p)) { s.sendMessage("Nur im Spiel nutzbar."); return true; }
            if (profile && a.length >= 2 && a[0].equalsIgnoreCase("bio")) {
                String clean = Fmt.plain(String.join(" ", Arrays.copyOfRange(a, 1, a.length)));
                if (clean.length() > 60) clean = clean.substring(0, 60);
                pl.store().setString(p.getUniqueId(), "profile.bio", clean);
                p.sendMessage(Lang.tr(p, "§8[§6Profil§8] §aBio gespeichert."));
                return true;
            }
            UUID target;
            String name;
            if (a.length == 0) { target = p.getUniqueId(); name = p.getName(); }
            else {
                target = punish.resolve(a[0]);
                if (target == null) { p.sendMessage(Lang.tr(p, "§8[§6" + (profile ? "Profil" : "Stats") + "§8] §cSpieler unbekannt.")); return true; }
                name = punish.nameOf(target);
            }
            if (profile) openProfile(p, target, name); else openStats(p, target, name);
            return true;
        }

        @Override
        public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
            List<String> out = new ArrayList<>();
            if (a.length == 1) {
                if (profile) out.add("bio");
                for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
            }
            String cur = a.length == 0 ? "" : a[a.length - 1].toLowerCase(Locale.ROOT);
            out.removeIf(x -> !x.toLowerCase(Locale.ROOT).startsWith(cur));
            return out;
        }
    }

    /** /advent: oeffnet den Kalender, wenn das Event aktiv ist. */
    private final class SimpleOpen implements CommandExecutor {
        private final java.util.function.Supplier<GameEvent> ev;
        private final String id;

        SimpleOpen(java.util.function.Supplier<GameEvent> ev, String id) { this.ev = ev; this.id = id; }

        @Override
        public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
            if (!(s instanceof Player p)) { s.sendMessage("Nur im Spiel nutzbar."); return true; }
            GameEvent e = ev.get();
            if (e instanceof AdventEvent ae && !e.active) { ae.notActive(p); return true; }
            e.openMenu(p);
            return true;
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (ptr != null) ptr.forget(e.getPlayer().getUniqueId());
        if (punish != null) punish.touch(e.getPlayer().getUniqueId());
    }
}
