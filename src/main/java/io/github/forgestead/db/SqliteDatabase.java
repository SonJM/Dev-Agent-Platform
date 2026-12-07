package io.github.forgestead.db;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;

/**
 * SQLite 파일 하나(03 §7.4·§7.5): writer 풀 1(WAL·synchronous·busy_timeout·foreign_keys·BEGIN IMMEDIATE) +
 * reader 풀 4(읽기 전용). writer 를 먼저 열고 스키마를 적용한 뒤 reader 를 연다. SQLITE_BUSY 는 재시도하지 않는다.
 */
public final class SqliteDatabase implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(SqliteDatabase.class);

    static final int BUSY_TIMEOUT_MS = 5000;
    private static final int READ_POOL = 4;
    /** 쓰기 대기열을 견디는 커넥션 대기 시간(시험 120 s 참고). */
    private static final int BORROW_TIMEOUT_MS = 120_000;
    /** 종료 체크포인트용 커넥션 대기 상한(10 s 이하) — 일반 120 s 대기를 쓰지 않는다. */
    static final long CHECKPOINT_BORROW_MS = 8_000;

    private final Path file;
    private final HikariDataSource writeDs;
    private final HikariDataSource readDs;
    private final JdbcClient writeClient;
    private final JdbcClient readClient;
    private final int schemaVersion;

    private SqliteDatabase(Path file, HikariDataSource writeDs, HikariDataSource readDs, int schemaVersion) {
        this.file = file;
        this.writeDs = writeDs;
        this.readDs = readDs;
        this.writeClient = JdbcClient.create(writeDs);
        this.readClient = JdbcClient.create(readDs);
        this.schemaVersion = schemaVersion;
    }

    /** @param synchronous NORMAL(기본) 또는 FULL — 비었거나 모르는 값이면 NORMAL */
    public static SqliteDatabase open(Path file, String synchronous) {
        Path abs = file.toAbsolutePath();
        try {
            if (abs.getParent() != null) {
                Files.createDirectories(abs.getParent());
            }
        } catch (IOException e) {
            throw new IllegalStateException("DB 디렉터리를 만들 수 없습니다: " + abs.getParent(), e);
        }
        String url = "jdbc:sqlite:" + abs;
        HikariDataSource writeDs = pool("w", url, writeConfig(parseSync(synchronous)), 1, false);
        try {
            int version = Schema.apply(writeDs);
            HikariDataSource readDs = pool("r", url, readConfig(), READ_POOL, true);
            return new SqliteDatabase(abs, writeDs, readDs, version);
        } catch (IllegalStateException e) {
            writeDs.close();
            throw e;                                   // 스키마 번호 초과 등 — 메시지를 그대로 보인다
        } catch (SQLException | RuntimeException e) {
            writeDs.close();
            throw new IllegalStateException("DB 를 열 수 없습니다: " + abs.getFileName(), e);
        }
    }

    static SQLiteConfig.SynchronousMode parseSync(String s) {
        if (s != null && "FULL".equals(s.strip().toUpperCase(Locale.ROOT))) {
            return SQLiteConfig.SynchronousMode.FULL;
        }
        return SQLiteConfig.SynchronousMode.NORMAL;
    }

    private static SQLiteConfig writeConfig(SQLiteConfig.SynchronousMode sync) {
        SQLiteConfig cfg = new SQLiteConfig();
        cfg.setJournalMode(SQLiteConfig.JournalMode.WAL);
        cfg.setSynchronous(sync);
        cfg.setBusyTimeout(BUSY_TIMEOUT_MS);
        cfg.enforceForeignKeys(true);
        cfg.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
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
        hc.setReadOnly(readOnly);   // SQLiteConfig#setReadOnly 와 같아야 한다(다르면 Cannot change read-only flag)
        hc.setMaximumPoolSize(size);
        hc.setMinimumIdle(size);
        hc.setConnectionTimeout(BORROW_TIMEOUT_MS);
        return new HikariDataSource(hc);
    }

    /** INSERT·UPDATE·DELETE·INSERT … RETURNING, 그리고 쓰기 직후 같은 흐름에서 읽는 SELECT. */
    public JdbcClient writer() {
        return writeClient;
    }

    /** 읽기 전용 SELECT. 쓰면 readonly 오류로 즉시 실패한다. */
    public JdbcClient reader() {
        return readClient;
    }

    public DataSource writerDataSource() {
        return writeDs;
    }

    public Path file() {
        return file;
    }

    public int schemaVersion() {
        return schemaVersion;
    }

    /** 종료: WAL 을 본 파일에 합치고(TRUNCATE) 풀을 닫는다. reader 를 먼저 닫는다. 체크포인트 대기는 짧은 상한만. */
    @Override
    public void close() {
        readDs.close();
        try {
            checkpoint(CHECKPOINT_BORROW_MS);
        } catch (SQLException | TimeoutException e) {
            log.warn("종료 때 WAL 체크포인트 실패(풀은 닫음): {}", e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("종료 때 WAL 체크포인트 중단(풀은 닫음)");
        }
        writeDs.close();
    }

    /**
     * writer 를 {@code limitMs} 안에 얻어 {@code wal_checkpoint(TRUNCATE)} 를 실행한다. Hikari 의 connectionTimeout(120 s)은
     * 풀을 연 뒤 바꿀 수 없어 별도 스레드에서 상한을 건다 — 시간이 지나면 TimeoutException, 남은 스레드는 풀을 닫을 때 끝난다.
     */
    void checkpoint(long limitMs) throws SQLException, TimeoutException, InterruptedException {
        FutureTask<Void> task = new FutureTask<>(() -> {
            try (Connection c = writeDs.getConnection(); Statement st = c.createStatement()) {
                st.execute("PRAGMA wal_checkpoint(TRUNCATE)");
            }
            return null;
        });
        Thread t = new Thread(task, "sqlite-checkpoint");
        t.setDaemon(true);
        t.start();
        try {
            task.get(limitMs, TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof SQLException se) {
                throw se;
            }
            throw new SQLException(e.getCause());
        } catch (TimeoutException | InterruptedException e) {
            task.cancel(true);
            throw e;
        }
    }
}
