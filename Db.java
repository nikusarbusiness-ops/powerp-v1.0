package de.power.ext;

import de.power.Power;
import org.bukkit.Bukkit;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * SQLite-Datenbank (plugins/Power/power.db). Aller Zugriff laeuft ueber EINEN Hintergrund-Thread,
 * damit der Server-Thread nie auf die Platte warten muss.
 */
public final class Db {

    private final Power pl;
    private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Power-DB");
        t.setDaemon(true);
        return t;
    });
    private Connection conn;
    private volatile boolean closed;

    public Db(Power pl) {
        this.pl = pl;
    }

    /** Oeffnet die Datenbank und legt die Tabellen an (blockiert kurz beim Start). */
    public void open() throws Exception {
        File f = new File(pl.getDataFolder(), "power.db");
        pl.getDataFolder().mkdirs();
        exec.submit(() -> {
            Class.forName("org.sqlite.JDBC");
            conn = DriverManager.getConnection("jdbc:sqlite:" + f.getAbsolutePath());
            try (Statement st = conn.createStatement()) {
                st.execute("PRAGMA journal_mode=WAL");
                st.execute("PRAGMA synchronous=NORMAL");
                st.execute("PRAGMA busy_timeout=5000");
            }
            return null;
        }).get();
    }

    /** Fuehrt Schema-SQL aus (blockierend, nur beim Start verwenden). */
    public void schema(String... statements) throws Exception {
        exec.submit(() -> {
            try (Statement st = conn.createStatement()) {
                for (String s : statements) st.execute(s);
            }
            return null;
        }).get();
    }

    /** Auftrag im DB-Thread ausfuehren (Fehler werden geloggt). */
    public void run(SqlJob job) {
        if (closed) return;
        exec.execute(() -> {
            try { job.run(conn); }
            catch (Throwable t) { pl.getLogger().log(Level.WARNING, "Datenbankfehler", t); }
        });
    }

    /** Abfrage im DB-Thread, Ergebnis wird im Server-Thread uebergeben (null bei Fehler). */
    public <T> void query(SqlQuery<T> job, Consumer<T> callback) {
        if (closed) return;
        exec.execute(() -> {
            T result = null;
            try { result = job.run(conn); }
            catch (Throwable t) { pl.getLogger().log(Level.WARNING, "Datenbankfehler", t); }
            T fin = result;
            if (!pl.isEnabled()) return;
            Bukkit.getScheduler().runTask(pl, () -> callback.accept(fin));
        });
    }

    /** Abfrage im DB-Thread und darauf warten (NICHT im Server-Thread aufrufen, ausser beim Start). */
    public <T> T queryNow(SqlQuery<T> job) throws Exception {
        Callable<T> c = () -> job.run(conn);
        return exec.submit(c).get(30, TimeUnit.SECONDS);
    }

    public void close() {
        closed = true;
        exec.shutdown();
        try { exec.awaitTermination(15, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        try { if (conn != null) conn.close(); } catch (SQLException ignored) { }
    }

    @FunctionalInterface public interface SqlJob { void run(Connection c) throws Exception; }
    @FunctionalInterface public interface SqlQuery<T> { T run(Connection c) throws Exception; }
}
