package spike.sqlite;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

/**
 * Write-serialisation variants compared in T-047 section 7.
 * CONCURRENT: shared pool, no serialisation (baseline that reproduces SQLITE_BUSY).
 * LOCK: shared pool, application lock around every write.
 * SINGLE_WRITER: one writer connection (pool of 1) plus a separate read-only pool (recommended).
 * POOL1: one pool of 1 for everything.
 */
public final class SqliteDb implements AutoCloseable {

    public enum Mode { CONCURRENT, LOCK, SINGLE_WRITER, POOL1 }

    public enum Sync { FULL, NORMAL }

    static final int BUSY_TIMEOUT_MS = 5000;
    private static final int SHARED_POOL = 5;
    private static final int READ_POOL = 4;
    private static final int BORROW_TIMEOUT_MS = 120_000;

    private final Mode mode;
    private final HikariDataSource writeDs;
    private final HikariDataSource readDs;     // same object as writeDs unless SINGLE_WRITER
    private final JdbcClient writeClient;
    private final JdbcClient readClient;
    private final ReentrantLock lock = new ReentrantLock();

    private SqliteDb(Mode mode, HikariDataSource writeDs, HikariDataSource readDs) {
        this.mode = mode;
        this.writeDs = writeDs;
        this.readDs = readDs;
        this.writeClient = JdbcClient.create(writeDs);
        this.readClient = JdbcClient.create(readDs);
    }

    public static SqliteDb open(Path file, Mode mode, Sync sync) {
        String url = "jdbc:sqlite:" + file.toAbsolutePath();
        int writePool = switch (mode) {
            case POOL1, SINGLE_WRITER -> 1;
            default -> SHARED_POOL;
        };
        HikariDataSource writeDs = pool("w", url, writeConfig(mode, sync), writePool, false);
        if (mode != Mode.SINGLE_WRITER) {
            return new SqliteDb(mode, writeDs, writeDs);
        }
        // writeDs is already open, so the WAL file exists before read-only connections start
        return new SqliteDb(mode, writeDs, pool("r", url, readConfig(), READ_POOL, true));
    }

    /** Per-connection PRAGMAs go here (sqlite-jdbc re-applies them on every new connection). */
    private static SQLiteConfig writeConfig(Mode mode, Sync sync) {
        SQLiteConfig cfg = new SQLiteConfig();
        cfg.setJournalMode(SQLiteConfig.JournalMode.WAL);            // persistent, file level (harmless to repeat)
        cfg.setSynchronous(SQLiteConfig.SynchronousMode.valueOf(sync.name()));
        cfg.setBusyTimeout(BUSY_TIMEOUT_MS);                          // per connection
        cfg.enforceForeignKeys(true);                                 // per connection
        // IMMEDIATE takes the write lock at BEGIN, so a transaction never fails later on a read-to-write upgrade.
        cfg.setTransactionMode(mode == Mode.CONCURRENT ? SQLiteConfig.TransactionMode.DEFERRED
                : SQLiteConfig.TransactionMode.IMMEDIATE);
        return cfg;
    }

    private static SQLiteConfig readConfig() {
        SQLiteConfig cfg = new SQLiteConfig();
        cfg.setReadOnly(true);
        cfg.setBusyTimeout(BUSY_TIMEOUT_MS);
        return cfg;
    }

    private static HikariDataSource pool(String name, String url, SQLiteConfig cfg, int size, boolean readOnly) {
        SQLiteDataSource ds = new SQLiteDataSource(cfg);
        ds.setUrl(url);
        HikariConfig hc = new HikariConfig();
        hc.setPoolName("sqlite-" + name + "-" + System.nanoTime());
        hc.setDataSource(ds);
        hc.setReadOnly(readOnly);   // must match SQLiteConfig#setReadOnly, otherwise sqlite-jdbc rejects the flag change
        hc.setMaximumPoolSize(size);
        hc.setMinimumIdle(size);
        hc.setConnectionTimeout(BORROW_TIMEOUT_MS);
        return new HikariDataSource(hc);
    }

    public Mode mode() {
        return mode;
    }

    /** Writer-side DataSource (schema migration, PRAGMA checks). */
    public DataSource writerDataSource() {
        return writeDs;
    }

    /** One autocommit write statement (or a few independent ones). */
    public <T> T write(Function<JdbcClient, T> fn) {
        boolean locked = mode == Mode.LOCK;
        if (locked) {
            lock.lock();
        }
        try {
            return fn.apply(writeClient);
        } finally {
            if (locked) {
                lock.unlock();
            }
        }
    }

    /** One transaction on one writer connection (BEGIN IMMEDIATE except in the CONCURRENT baseline). */
    public <T> T writeTx(Function<JdbcClient, T> fn) {
        boolean locked = mode == Mode.LOCK;
        if (locked) {
            lock.lock();
        }
        try (Connection c = writeDs.getConnection()) {
            c.setAutoCommit(false);
            try {
                T result = fn.apply(JdbcClient.create(new SingleConnectionDataSource(c, true)));
                c.commit();
                return result;
            } catch (RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        } finally {
            if (locked) {
                lock.unlock();
            }
        }
    }

    public <T> T read(Function<JdbcClient, T> fn) {
        return fn.apply(readClient);
    }

    @Override
    public void close() {
        if (readDs != writeDs) {
            readDs.close();
        }
        writeDs.close();
    }
}
