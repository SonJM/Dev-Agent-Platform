package io.github.forgestead.db;

import io.github.forgestead.admin.SettingMapper;
import io.github.forgestead.issue.IssueEvent;
import io.github.forgestead.issue.IssueEventMapper;
import io.github.forgestead.llm.ClaudeUsageMapper;
import io.github.forgestead.notify.Notification;
import io.github.forgestead.notify.NotificationMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TC-042: 저장소 계층 실제 코드로 동시 쓰기(03 §7.8, T-047 §8.4). synchronous NORMAL·FULL × 3회.
 * 통과 기준: 행 수 기대 = 실제, busy = 0, 기타 예외 0. 결과 행은 build/tc042-results.tsv 에 덧붙인다(설명서 표용).
 */
class SqliteWriteSerializationTest {

    private static final int WRITERS = 8;
    private static final int ROWS_PER_WRITER = 500;
    private static final int MIXED_PER_WRITER = 200;
    private static final int READERS = 2;

    static Stream<Object[]> runs() {
        List<Object[]> out = new ArrayList<>();
        for (String sync : List.of("NORMAL", "FULL")) {
            for (int round = 1; round <= 3; round++) {
                out.add(new Object[] {sync, round});
            }
        }
        return out.stream();
    }

    private record Outcome(int expected, int actual, int busy, int other, long ms, String firstOther) {
    }

    @ParameterizedTest(name = "TC-042 ① issue_event 8x500 + 읽기 2 · {0} · {1}회")
    @MethodSource("runs")
    void tc042_scenario1_eventInsertWithReaders(String sync, int round, @TempDir Path dir) throws Exception {
        try (SqliteDatabase db = SqliteDatabase.open(dir.resolve("t.db"), sync)) {
            IssueEventMapper events = new IssueEventMapper(db.writer(), db.reader());
            AtomicInteger busy = new AtomicInteger();
            AtomicInteger other = new AtomicInteger();
            AtomicReference<String> firstOther = new AtomicReference<>("");
            AtomicBoolean writersDone = new AtomicBoolean();
            List<Long> readMicros = Collections.synchronizedList(new ArrayList<>());
            ExecutorService pool = Executors.newFixedThreadPool(WRITERS + READERS);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> writers = new ArrayList<>();
            List<Future<?>> readers = new ArrayList<>();
            for (int r = 0; r < READERS; r++) {
                readers.add(pool.submit(() -> {
                    await(start);
                    while (!writersDone.get()) {
                        long t0 = System.nanoTime();
                        try {
                            events.listAfterLight(1L, 0L, 50);
                        } catch (RuntimeException e) {
                            classify(e, busy, other, firstOther);
                        }
                        readMicros.add((System.nanoTime() - t0) / 1000);
                    }
                }));
            }
            for (int w = 0; w < WRITERS; w++) {
                writers.add(pool.submit(() -> {
                    await(start);
                    for (int i = 0; i < ROWS_PER_WRITER; i++) {
                        try {
                            events.insert(new IssueEvent(1L, "INFO", "m" + i, null));
                        } catch (RuntimeException e) {
                            classify(e, busy, other, firstOther);
                        }
                    }
                }));
            }
            long t0 = System.nanoTime();
            start.countDown();
            for (Future<?> f : writers) {
                f.get();
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            writersDone.set(true);
            for (Future<?> f : readers) {
                f.get();
            }
            pool.shutdown();
            int actual = db.reader().sql("select count(*) from issue_event").query(Integer.class).single();
            Outcome o = new Outcome(WRITERS * ROWS_PER_WRITER, actual, busy.get(), other.get(), ms, firstOther.get());
            record(sync, round, "1", o, "readP99ms=" + p99Ms(readMicros) + " walKB=" + walKb(dir));
            assertOutcome(o);
        }
    }

    @ParameterizedTest(name = "TC-042 ② bot_setting·notification·claude_usage 혼합 8스레드 · {0} · {1}회")
    @MethodSource("runs")
    void tc042_scenario2_mixedWriters(String sync, int round, @TempDir Path dir) throws Exception {
        try (SqliteDatabase db = SqliteDatabase.open(dir.resolve("t.db"), sync)) {
            SettingMapper settings = new SettingMapper(db.writer(), db.reader());
            NotificationMapper notes = new NotificationMapper(db.writer(), db.reader());
            ClaudeUsageMapper usage = new ClaudeUsageMapper(db.writer(), db.reader());
            AtomicInteger busy = new AtomicInteger();
            AtomicInteger other = new AtomicInteger();
            AtomicReference<String> firstOther = new AtomicReference<>("");
            ExecutorService pool = Executors.newFixedThreadPool(WRITERS);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> fs = new ArrayList<>();
            for (int w = 0; w < WRITERS; w++) {
                final int th = w;
                fs.add(pool.submit(() -> {
                    await(start);
                    for (int i = 0; i < MIXED_PER_WRITER; i++) {
                        try {
                            settings.upsert("k" + th + "_" + i, "v" + i);
                            settings.upsert("shared", "v" + th + "_" + i);   // 같은 키 경합(upsert)
                            Notification n = new Notification();
                            n.setKind("system");
                            n.setLevel("info");
                            n.setTitle("t" + th + "_" + i);
                            notes.insert(n);
                            usage.insert("agent", "FIX", "opus", "r", 1, 2, 3, 4, false);
                        } catch (RuntimeException e) {
                            classify(e, busy, other, firstOther);
                        }
                    }
                }));
            }
            long t0 = System.nanoTime();
            start.countDown();
            for (Future<?> f : fs) {
                f.get();
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            pool.shutdown();
            int total = WRITERS * MIXED_PER_WRITER;
            int actualKeys = count(db, "select count(*) from bot_setting where key like 'k%'");
            int actualNotes = count(db, "select count(*) from notification");
            int actualUsage = count(db, "select count(*) from claude_usage");
            Outcome o = new Outcome(total * 3, actualKeys + actualNotes + actualUsage, busy.get(), other.get(), ms, firstOther.get());
            record(sync, round, "2", o, "keys=" + actualKeys + " notes=" + actualNotes + " usage=" + actualUsage);
            assertEquals(total, actualKeys);
            assertEquals(total, actualNotes);
            assertEquals(total, actualUsage);
            assertOutcome(o);
        }
    }

    @ParameterizedTest(name = "TC-042 ③ reader 로 쓰기 → readonly 실패 · {0} · {1}회")
    @MethodSource("runs")
    void tc042_scenario3_readerWriteFailsReadonly(String sync, int round, @TempDir Path dir) {
        try (SqliteDatabase db = SqliteDatabase.open(dir.resolve("t.db"), sync)) {
            long t0 = System.nanoTime();
            Exception e = assertThrows(Exception.class, () ->
                    db.reader().sql("INSERT INTO bot_setting (key, value) VALUES ('x', 'y')").update());
            String all = allMessages(e).toLowerCase();
            assertTrue(all.contains("readonly") || all.contains("read-only"), "readonly 가 아닌 실패: " + all);
            int actual = count(db, "select count(*) from bot_setting where key = 'x'");
            record(sync, round, "3", new Outcome(0, actual, 0, 0, (System.nanoTime() - t0) / 1_000_000, ""), "readonly");
            assertEquals(0, actual);
        }
    }

    @Test
    void tc042_reference_largeDetailWrite(@TempDir Path dir) {
        try (SqliteDatabase db = SqliteDatabase.open(dir.resolve("t.db"), "NORMAL")) {
            IssueEventMapper events = new IssueEventMapper(db.writer(), db.reader());
            String mb = "x".repeat(1024 * 1024);
            long t0 = System.nanoTime();
            events.insert(new IssueEvent(1L, "INFO", "big", mb));
            long ms = (System.nanoTime() - t0) / 1_000_000;
            assertEquals(mb.length(), events.findOne(1L).getDetail().length());
            record("NORMAL", 0, "ref-1MB", new Outcome(1, 1, 0, 0, ms, ""), "writeMs=" + ms);
        }
    }

    // ------------------------------------------------------------ helpers

    private static void assertOutcome(Outcome o) {
        assertEquals(o.expected(), o.actual(), "행 수 불일치(행 손실)");
        assertEquals(0, o.busy(), "SQLITE_BUSY 발생");
        assertEquals(0, o.other(), "기타 예외: " + o.firstOther());
    }

    private static int count(SqliteDatabase db, String sql) {
        return db.reader().sql(sql).query(Integer.class).single();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String allMessages(Throwable e) {
        StringBuilder sb = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            sb.append(t.getMessage()).append(' ');
        }
        return sb.toString();
    }

    private static void classify(Throwable e, AtomicInteger busy, AtomicInteger other, AtomicReference<String> firstOther) {
        String text = allMessages(e);
        if (text.contains("SQLITE_BUSY") || text.contains("SQLITE_LOCKED") || text.contains("database is locked")) {
            busy.incrementAndGet();
            return;
        }
        other.incrementAndGet();
        firstOther.compareAndSet("", text.replace('\n', ' '));
    }

    private static long p99Ms(List<Long> micros) {
        List<Long> copy;
        synchronized (micros) {
            copy = new ArrayList<>(micros);
        }
        if (copy.isEmpty()) {
            return -1;
        }
        Collections.sort(copy);
        return copy.get((int) Math.min(copy.size() - 1, Math.ceil(copy.size() * 0.99) - 1)) / 1000;
    }

    private static long walKb(Path dir) {
        try {
            Path wal = dir.resolve("t.db-wal");
            return Files.exists(wal) ? Files.size(wal) / 1024 : 0;
        } catch (java.io.IOException e) {
            return -1;
        }
    }

    /** 표용 한 줄: os, sync, 회차, 시나리오, 기대, 실제, busy, 기타, ms, 비고. */
    private static synchronized void record(String sync, int round, String scenario, Outcome o, String note) {
        String line = String.join("\t", System.getProperty("os.name"), sync, String.valueOf(round), scenario,
                String.valueOf(o.expected()), String.valueOf(o.actual()), String.valueOf(o.busy()), String.valueOf(o.other()),
                String.valueOf(o.ms()), note) + "\n";
        System.out.print("[TC-042] " + line);
        try {
            Path out = Path.of(System.getProperty("tc042.out", "build/tc042-results.tsv"));
            if (out.getParent() != null) {
                Files.createDirectories(out.getParent());
            }
            Files.writeString(out, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (java.io.IOException e) {
            System.out.println("[TC-042] 결과 파일 쓰기 실패: " + e.getMessage());
        }
    }
}
