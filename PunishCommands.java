package de.power.ext;

import de.power.Lang;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.chat.hover.content.Text;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.*;

/** /ban /tempban /unban /kick /mute /tempmute /unmute /banhistory /baninfo /2ip */
public final class PunishCommands implements TabExecutor {

    private static final String P = "§8[§cMod§8] §7";
    private static final int PAGE = 8;
    private final PunishManager pm;

    public PunishCommands(PunishManager pm) {
        this.pm = pm;
    }

    private void say(CommandSender s, String text) { s.sendMessage(Lang.tr(s, P + text)); }

    private boolean perm(CommandSender s, String node) {
        if (s.hasPermission("power.mod." + node) || s.hasPermission("power.mod.*")) return true;
        say(s, "§cDazu hast du keine Rechte.");
        return false;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        switch (cmd.getName().toLowerCase(Locale.ROOT)) {
            case "ban" -> punish(s, a, PunishManager.BAN, false, "ban", "/ban <Spieler> [Grund]");
            case "tempban" -> punish(s, a, PunishManager.BAN, true, "ban", "/tempban <Spieler> <Dauer> [Grund]");
            case "mute" -> punish(s, a, PunishManager.MUTE, false, "mute", "/mute <Spieler> [Grund]");
            case "tempmute" -> punish(s, a, PunishManager.MUTE, true, "mute", "/tempmute <Spieler> <Dauer> [Grund]");
            case "kick" -> punish(s, a, PunishManager.KICK, false, "kick", "/kick <Spieler> [Grund]");
            case "unban" -> lift(s, a, PunishManager.BAN, "ban", "/unban <Spieler>");
            case "unmute" -> lift(s, a, PunishManager.MUTE, "mute", "/unmute <Spieler>");
            case "banhistory" -> history(s, a);
            case "baninfo" -> info(s, a);
            case "2ip" -> twoIp(s, a);
            default -> { return false; }
        }
        return true;
    }

    // ------------------------------------------------------------------ verhaengen / aufheben

    private void punish(CommandSender s, String[] a, String type, boolean timed, String node, String usage) {
        if (!perm(s, node)) return;
        int need = timed ? 2 : 1;
        if (a.length < need) { say(s, "§cBenutzung: §f" + usage); return; }
        UUID target = pm.resolve(a[0]);
        if (target == null) { say(s, "§cSpieler §f" + a[0] + " §cwurde noch nie auf dem Server gesehen."); return; }
        if (s instanceof Player p && p.getUniqueId().equals(target)) { say(s, "§cDu kannst dich nicht selbst bestrafen."); return; }
        Player online = Bukkit.getPlayer(target);
        if (online != null && online.hasPermission("power.mod.exempt") && !(s instanceof org.bukkit.command.ConsoleCommandSender)) {
            say(s, "§cDieser Spieler ist vor Strafen geschützt."); return;
        }
        long dur = 0;
        if (timed) {
            dur = Fmt.parseDuration(a[1]);
            if (dur <= 0) { say(s, "§cUngültige Dauer. Beispiele: §f30m§c, §f12h§c, §f7d§c, §f2w§c, §f1mo§c, §f1d12h"); return; }
        }
        if (type.equals(PunishManager.BAN) && pm.activeBan(target) != null) { say(s, "§cDer Spieler ist bereits gebannt. Erst §f/unban§c."); return; }
        if (type.equals(PunishManager.MUTE) && pm.activeMute(target) != null) { say(s, "§cDer Spieler ist bereits gemutet. Erst §f/unmute§c."); return; }
        String reason = a.length > need ? String.join(" ", Arrays.copyOfRange(a, need, a.length)) : "Kein Grund angegeben";
        pm.punish(s, target, type, reason, dur);
        String what = switch (type) {
            case PunishManager.BAN -> timed ? "temporär gebannt (" + Fmt.duration(dur) + ")" : "permanent gebannt";
            case PunishManager.MUTE -> timed ? "temporär gemutet (" + Fmt.duration(dur) + ")" : "permanent gemutet";
            default -> "gekickt";
        };
        say(s, "§f" + pm.nameOf(target) + " §7wurde " + what + "§7. §8(" + reason + ")");
    }

    private void lift(CommandSender s, String[] a, String type, String node, String usage) {
        if (!perm(s, node)) return;
        if (a.length < 1) { say(s, "§cBenutzung: §f" + usage); return; }
        UUID target = pm.resolve(a[0]);
        if (target == null) { say(s, "§cSpieler §f" + a[0] + " §cunbekannt."); return; }
        if (pm.lift(s, target, type)) say(s, "§f" + pm.nameOf(target) + " §7wurde " + (type.equals(PunishManager.BAN) ? "entbannt" : "entmutet") + "§7.");
        else say(s, "§cDer Spieler ist nicht " + (type.equals(PunishManager.BAN) ? "gebannt" : "gemutet") + ".");
    }

    // ------------------------------------------------------------------ Historie

    private void history(CommandSender s, String[] a) {
        if (!perm(s, "history")) return;
        if (a.length < 1) { say(s, "§cBenutzung: §f/banhistory <Spieler> [Seite]"); return; }
        UUID target = pm.resolve(a[0]);
        if (target == null) { say(s, "§cSpieler §f" + a[0] + " §cunbekannt."); return; }
        int page = a.length > 1 && Fmt.isNumber(a[1]) ? Math.max(1, Integer.parseInt(a[1])) : 1;
        pm.history(target, list -> {
            String name = pm.nameOf(target);
            s.sendMessage(Lang.tr(s, "§8§m      §r §c§lStrafen-Historie §7" + name + " §8§m      "));
            if (list.isEmpty()) { s.sendMessage(Lang.tr(s, "§7Keine Einträge.")); return; }
            int pages = (list.size() + PAGE - 1) / PAGE;
            page_(s, list, Math.min(page, pages), pages);
        });
    }

    private void page_(CommandSender s, List<PunishManager.Punishment> list, int page, int pages) {
        for (int i = (page - 1) * PAGE; i < Math.min(list.size(), page * PAGE); i++) {
            PunishManager.Punishment p = list.get(i);
            String color = switch (p.type()) { case PunishManager.BAN -> "§c"; case PunishManager.MUTE -> "§6"; default -> "§e"; };
            String dur = PunishManager.KICK.equals(p.type()) ? "-" : p.permanent() ? "permanent" : Fmt.duration(p.expires() - p.created());
            s.sendMessage(Lang.tr(s, color + p.type() + " §f" + Fmt.date(p.created()) + " " + Fmt.time(p.created())
                    + " §8| §7Dauer: §f" + dur + " §8| §7Status: " + status(p)));
            s.sendMessage(Lang.tr(s, "   §7Grund: §f" + p.reason() + " §8| §7Moderator: §f" + p.modName()
                    + (p.removedBy() != null && p.removedAt() > 0 ? " §8| §7aufgehoben von §f" + p.removedBy() + " §7am " + Fmt.date(p.removedAt()) : "")));
        }
        s.sendMessage(Lang.tr(s, "§8Seite " + page + "/" + pages + (page < pages ? " §7- §f/banhistory <Spieler> " + (page + 1) : "")));
    }

    private String status(PunishManager.Punishment p) {
        if (PunishManager.KICK.equals(p.type())) return "§7einmalig";
        if (p.active() && !p.expired()) return "§caktiv";
        if (p.removedBy() != null && !"(abgelaufen)".equals(p.removedBy())) return "§aaufgehoben";
        return "§7abgelaufen";
    }

    // ------------------------------------------------------------------ Ban-Info mit Zweitaccounts

    private void info(CommandSender s, String[] a) {
        if (!perm(s, "info")) return;
        if (a.length < 1) { say(s, "§cBenutzung: §f/baninfo <Spieler>"); return; }
        UUID target = pm.resolve(a[0]);
        if (target == null) { say(s, "§cSpieler §f" + a[0] + " §cunbekannt."); return; }
        String name = pm.nameOf(target);
        pm.history(target, hist -> pm.alts(target, alts -> {
            s.sendMessage(Lang.tr(s, "§8§m      §r §c§lBan-Info §7" + name + " §8§m      "));
            PunishManager.Punishment ban = pm.activeBan(target);
            if (ban != null) {
                s.sendMessage(Lang.tr(s, "§7Status: §c§lGEBANNT §8(" + (ban.permanent() ? "permanent" : "noch " + Fmt.duration(ban.expires() - System.currentTimeMillis())) + "§8)"));
                s.sendMessage(Lang.tr(s, "§7Grund: §f" + ban.reason() + " §8| §7von §f" + ban.modName() + " §7am §f" + Fmt.dateTime(ban.created())));
                if (!ban.permanent()) s.sendMessage(Lang.tr(s, "§7Läuft ab am: §f" + Fmt.dateTime(ban.expires())));
            } else s.sendMessage(Lang.tr(s, "§7Status: §anicht gebannt"));
            PunishManager.Punishment mute = pm.activeMute(target);
            if (mute != null) s.sendMessage(Lang.tr(s, "§7Mute: §6aktiv §8(" + (mute.permanent() ? "permanent" : "noch " + Fmt.duration(mute.expires() - System.currentTimeMillis()))
                    + "§8) §7Grund: §f" + mute.reason()));
            int bans = 0, mutes = 0, kicks = 0;
            for (PunishManager.Punishment p : hist) {
                switch (p.type()) { case PunishManager.BAN -> bans++; case PunishManager.MUTE -> mutes++; default -> kicks++; }
            }
            s.sendMessage(Lang.tr(s, "§7Einträge: §f" + hist.size() + " §8(§cBans " + bans + "§8, §6Mutes " + mutes + "§8, §eKicks " + kicks + "§8) §7- §f/banhistory " + name));
            if (alts.isEmpty()) {
                s.sendMessage(Lang.tr(s, "§7Zweitaccounts (gleiche IP): §akeine gefunden"));
            } else {
                s.sendMessage(Lang.tr(s, "§7Mögliche Zweitaccounts (gleiche IP): §e" + alts.size()));
                for (PunishManager.Alt alt : alts) sendAlt(s, alt, true);
                s.sendMessage(Lang.tr(s, "§8Hinweis: Eine gleiche IP ist nur ein Hinweis (Familie, WLAN, VPN) - es wird nie automatisch gebannt."));
            }
        }));
    }

    private void sendAlt(CommandSender s, PunishManager.Alt alt, boolean withButton) {
        boolean banned = pm.activeBan(alt.uuid()) != null;
        Player on = Bukkit.getPlayer(alt.uuid());
        String seen = on != null ? "§aonline" : "§7zuletzt " + Fmt.date(alt.lastSeen());
        String text = "  §8• " + (banned ? "§c" : "§f") + alt.name() + " " + (banned ? "§c[GEBANNT]" : "§a[nicht gebannt]") + " §8(" + seen + "§8)";
        if (!(s instanceof Player p) || !withButton || banned || !s.hasPermission("power.mod.altban")) {
            s.sendMessage(Lang.tr(s, text));
            return;
        }
        TextComponent line = new TextComponent(Lang.tr(s, text) + " ");
        TextComponent btn = new TextComponent(Lang.tr(s, "§8[§4Zweitaccount bannen§8]"));
        btn.setClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/2ip ban " + alt.name() + " "));
        btn.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new Text(Lang.tr(s, "§7Bannt den Account permanent als bestätigten Zweitaccount"))));
        line.addExtra(btn);
        p.spigot().sendMessage(line);
    }

    // ------------------------------------------------------------------ /2ip

    private void twoIp(CommandSender s, String[] a) {
        if (!perm(s, "altlist")) return;
        // /2ip ban <Spieler> [Grund]
        if (a.length >= 1 && a[0].equalsIgnoreCase("ban")) {
            if (!perm(s, "altban")) return;
            if (a.length < 2) { say(s, "§cBenutzung: §f/2ip ban <Spieler> [Grund]"); return; }
            UUID target = pm.resolve(a[1]);
            if (target == null) { say(s, "§cSpieler §f" + a[1] + " §cunbekannt."); return; }
            if (pm.activeBan(target) != null) { say(s, "§cDer Spieler ist bereits gebannt."); return; }
            Player online = Bukkit.getPlayer(target);
            if (online != null && online.hasPermission("power.mod.exempt") && !(s instanceof org.bukkit.command.ConsoleCommandSender)) {
                say(s, "§cDieser Spieler ist vor Strafen geschützt."); return;
            }
            String reason = a.length > 2 ? String.join(" ", Arrays.copyOfRange(a, 2, a.length)) : "Zweitaccount (bestätigt)";
            pm.punish(s, target, PunishManager.BAN, reason, 0);
            say(s, "§f" + pm.nameOf(target) + " §7wurde als Zweitaccount §cpermanent §7gebannt.");
            return;
        }
        if (a.length >= 1 && !Fmt.isNumber(a[0])) {
            UUID target = pm.resolve(a[0]);
            if (target == null) { say(s, "§cSpieler §f" + a[0] + " §cunbekannt."); return; }
            String name = pm.nameOf(target);
            pm.alts(target, alts -> {
                s.sendMessage(Lang.tr(s, "§8§m      §r §e§l2IP §7" + name + " §8§m      "));
                if (alts.isEmpty()) { s.sendMessage(Lang.tr(s, "§7Kein weiterer Account mit derselben IP gefunden.")); return; }
                for (PunishManager.Alt alt : alts) sendAlt(s, alt, true);
                s.sendMessage(Lang.tr(s, "§8Nur ein Hinweis - bestätigte Zweitaccounts: §f/2ip ban <Spieler> [Grund]"));
            });
            return;
        }
        int page = a.length >= 1 ? Math.max(1, Integer.parseInt(a[0])) : 1;
        pm.altGroups(groups -> {
            s.sendMessage(Lang.tr(s, "§8§m      §r §e§lAccounts mit gleicher IP §8§m      "));
            if (groups.isEmpty()) { s.sendMessage(Lang.tr(s, "§7Keine Accounts mit gemeinsamer IP gefunden.")); return; }
            int pages = (groups.size() + PAGE - 1) / PAGE;
            int pg = Math.min(page, pages);
            for (int i = (pg - 1) * PAGE; i < Math.min(groups.size(), pg * PAGE); i++) {
                StringBuilder sb = new StringBuilder("§8#" + (i + 1) + " ");
                for (PunishManager.Alt alt : groups.get(i)) {
                    if (sb.length() > 6) sb.append("§7, ");
                    sb.append(pm.activeBan(alt.uuid()) != null ? "§c" : "§f").append(alt.name());
                }
                s.sendMessage(Lang.tr(s, sb.toString()));
            }
            s.sendMessage(Lang.tr(s, "§8Seite " + pg + "/" + pages + " §7- §cRot §7= gebannt §8| §f/2ip <Spieler> §7zeigt Details"));
        });
    }

    // ------------------------------------------------------------------ Tab

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        String name = cmd.getName().toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            if (name.equals("2ip")) out.add("ban");
            for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
            out.addAll(pm.knownNames());
        } else if (a.length == 2 && (name.equals("tempban") || name.equals("tempmute"))) {
            out.addAll(List.of("30m", "1h", "12h", "1d", "7d", "30d"));
        } else if (a.length == 2 && name.equals("2ip") && a[0].equalsIgnoreCase("ban")) {
            for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
            out.addAll(pm.knownNames());
        }
        String cur = a[a.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(x -> !x.toLowerCase(Locale.ROOT).startsWith(cur));
        return out.size() > 60 ? out.subList(0, 60) : out;
    }
}
