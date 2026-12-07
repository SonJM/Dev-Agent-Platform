package spike.sqlite;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * N writer threads insert rows (each insert is a read-then-write transaction, no retry) while R reader threads poll.
 * A failed insert is counted and never retried, so rows lost = errors.
 */
public final class Workload {

    public record Result(int expected, int actual, int busy, int other, long ms, String firstOther) {
    }

    private Workload() {
    }

    public static Result run(Path dir, SqliteDb.Mode mode, SqliteDb.Sync sync, int threads, int rowsPerThread, int readers)
            throws Exception {
        Path file = dir.resolve("w-" + mode + "-" + sync + "-" + System.nanoTime() + ".db");
        try (SqliteDb db = SqliteDb.open(file, mode, sync)) {
            db.write(c -> c.sql("create table t_spike(id integer primary key autoincrement, th integer not null, "
                    + "seq integer not null) strict").update());
            AtomicInteger busy = new AtomicInteger();
            AtomicInteger other = new AtomicInteger();
            AtomicReference<String> firstOther = new AtomicReference<>("");
            AtomicBoolean writersDone = new AtomicBoolean();
            ExecutorService pool = Executors.newFixedThreadPool(threads + readers);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> writerFutures = new ArrayList<>();
            List<Future<?>> readerFutures = new ArrayList<>();
            for (int r = 0; r < readers; r++) {
                readerFutures.add(pool.submit(() -> {
                    await(start);
                    while (!writersDone.get()) {
                        try {
                            db.read(c -> c.sql("select count(*), coalesce(max(id), 0) from t_spike").query().singleRow());
                        } catch (RuntimeException e) {
                            classify(e, busy, other, firstOther);
                        }
                    }
                }));
            }
            for (int t = 0; t < threads; t++) {
                int th = t;
                writerFutures.add(pool.submit(() -> {
                    await(start);
                    for (int i = 0; i < rowsPerThread; i++) {
                        int seq = i;
                        try {
                            db.writeTx(c -> {
                                c.sql("select count(*) from t_spike where th = :th").param("th", th).query(Integer.class).single();
                                return c.sql("insert into t_spike(th, seq) values (:th, :seq)")
                                        .param("th", th).param("seq", seq).update();
                            });
                        } catch (RuntimeException e) {
                            classify(e, busy, other, firstOther);
                        }
                    }
                }));
            }
            long t0 = System.nanoTime();
            start.countDown();
            for (Future<?> f : writerFutures) {
                f.get();
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            writersDone.set(true);
            for (Future<?> f : readerFutures) {
                f.get();
            }
            pool.shutdown();
            int actual = db.read(c -> c.sql("select count(*) from t_spike").query(Integer.class).single());
            return new Result(threads * rowsPerThread, actual, busy.get(), other.get(), ms, firstOther.get());
        } finally {
            deleteQuietly(dir, file);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void classify(Throwable e, AtomicInteger busy, AtomicInteger other, AtomicReference<String> firstOther) {
        StringBuilder all = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            all.append(t.getMessage()).append(' ');
        }
        String text = all.toString();
        if (text.contains("SQLITE_BUSY") || text.contains("SQLITE_LOCKED") || text.contains("database is locked")) {
            busy.incrementAndGet();
            return;
        }
        other.incrementAndGet();
        firstOther.compareAndSet("", text.replace('\n', ' '));
    }

    private static void deleteQuietly(Path dir, Path file) {
        for (String suffix : new String[] {"", "-wal", "-shm"}) {
            try {
                Files.deleteIfExists(dir.resolve(file.getFileName() + suffix));
            } catch (Exception ignored) {
                // temp files, best effort
            }
        }
    }
}
