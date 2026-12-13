package de.power.ext;

import de.power.Power;
import org.bukkit.Material;
import org.bukkit.boss.BarColor;
import org.bukkit.entity.Player;

import java.util.List;

/** Basis aller Server-Events (Adventskalender, Treasure Hunt, Sommer Splash ...), verwaltet vom {@link EventManager}. */
public abstract class GameEvent {

    protected final Power pl;
    protected final EventManager mgr;
    public final String id;

    /** Laufzeit-Zustand (wird vom EventManager gespeichert). */
    public boolean active;
    public long startedAt, endAt, scheduled, duration;

    protected GameEvent(Power pl, EventManager mgr, String id) {
        this.pl = pl;
        this.mgr = mgr;
        this.id = id;
    }

    /** Anzeigename mit &-Farbcodes. */
    public abstract String name();

    public abstract Material icon();

    public abstract List<String> description();

    /** Befehl, mit dem Spieler das Event oeffnen (z.B. "/advent"). */
    public abstract String command();

    /** Oeffnet das spielerseitige Menue (nur aufrufen, wenn das Event aktiv ist). */
    public abstract void openMenu(Player p);

    /** Text der Event-Bossbar; leer = keine Leiste. */
    public String barText() { return ""; }

    public BarColor barColor() { return BarColor.YELLOW; }

    /** Zusaetzliche Knoepfe im Event-Editor. */
    public void extras(List<EventsMenu.Extra> list, Player viewer) { }

    public void onEnable() { }
    public void onDisable() { }
    public void onStart() { }
    public void onStop() { }
    public void onTick() { }
    public void onJoin(Player p) { }
    public void reload() { }

    // ---- gespeicherte Einzel-Einstellungen
    protected String data(String key, String def) { return mgr.data(id, key, def); }
    protected void setData(String key, String value) { mgr.setData(id, key, value); }

    public long remaining() { return endAt > 0 ? Math.max(0, endAt - System.currentTimeMillis()) : -1; }
}
