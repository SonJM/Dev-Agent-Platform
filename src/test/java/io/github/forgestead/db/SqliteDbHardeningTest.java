package io.github.forgestead.db;

import io.github.forgestead.admin.SettingService;
import io.github.forgestead.llm.ClaudeUsageMapper;
import io.github.forgestead.llm.UsageService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

/** T-049 재작업 R2~R5: 저장 실패 삼킴 없음, user_version 초과 중지, 종료 체크포인트, NULL·날짜 왕복, 단계 파일 주석 규칙. */
class SqliteDbHardeningTest {

    @TempDir
    Path dir;

    public static class NullableBean {
        private OffsetDateTime at;
        private Long count;
        private Integer small;
        private Boolean flag;
        private String text;

        public void setAt(OffsetDateTime at) { this.at = at; }
        public void setCount(Long count) { this.count = count; }
        public void setSmall(Integer small) { this.small = small; }
        public void setFlag(Boolean flag) { this.flag = flag; }
        public void setText(String text) { this.text = text; }
    }

    // R5 ⓐ
    @Test
    void r5a_nullColumnsBecomeNullFields() {
        try (SqliteDatabase db = SqliteDatabase.open(dir.resolve("a.db"), "NORMAL")) {
            NullableBean b = db.writer().sql("select null as at, null as count, null as small, null as flag, null as text")
                    .query(Rows.of(NullableBean.class)).single();
            assertNull(b.at);
            assertNull(b.count);
            assertNull(b.small);
            assertNull(b.flag);
            assertNull(b.text);
        }
    }

    // R5 ⓑ
    @Test
    void r5b_datesRoundTripNonUtcOffsetAndZeroMillis() {
        OffsetDateTime kst = OffsetDateTime.of(2026, 12, 7, 9, 30, 15, 0, ZoneOffset.ofHours(9));
        OffsetDateTime withMillis = OffsetDateTime.of(2026, 12, 7, 9, 30, 15, 123_000_000, ZoneOffset.ofHours(-5));
        for (OffsetDateTime t : new OffsetDateTime[]{kst, withMillis}) {
            String text = Dates.format(t);
            assertTrue(text.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z"), text);
            assertTrue(t.toInstant().equals(Dates.parse(text).toInstant()), text);
        }
        assertEquals("2026-12-07T00:30:15.000Z", Dates.format(kst));
    }

    // R5 ⓒ (+ R4 ③)
    @Test
    void r5c_closeCheckpointsWalToZero() throws IOException {
        Path file = dir.resolve("c.db");
        SqliteDatabase db = SqliteDatabase.open(file, "NORMAL");
        db.writer().sql("create table t(x text)").update();
        for (int i = 0; i < 200; i++) {
            db.writer().sql("insert into t values (?)").param("x".repeat(500)).update();
        }
        db.close();
        Path wal = dir.resolve("c.db-wal");
        assertTrue(!Files.exists(wal) || Files.size(wal) == 0, "wal must be gone or empty after close");
    }

    @Test
    void r5c_closeFinishesWithinLimitEvenWhenWriterIsHeld() throws Exception {
        // 연결이 풀 종료 뒤에 늦게 닫혀 Windows 에서 @TempDir 삭제가 실패할 수 있어 별도 폴더를 쓰고 지우기는 최선만 한다
        Path own = Files.createTempDirectory("t049-held");
        SqliteDatabase db = SqliteDatabase.open(own.resolve("h.db"), "NORMAL");
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(() -> {
            try (Connection c = db.writerDataSource().getConnection()) {
                held.countDown();
                release.await(30, TimeUnit.SECONDS);
            } catch (SQLException | InterruptedException ignored) {
                // test thread
            }
        });
        holder.start();
        assertTrue(held.await(5, TimeUnit.SECONDS));
        long t0 = System.nanoTime();
        db.close();
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        release.countDown();
        holder.join();
        try (var paths = Files.walk(own)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
        assertTrue(ms < SqliteDatabase.CHECKPOINT_BORROW_MS + 5_000, "close took " + ms + " ms");
    }

    // R5 ⓓ
    @Test
    void r5d_readerSeesWriterCommitImmediately() {
        try (SqliteDatabase db = SqliteDatabase.open(dir.resolve("d.db"), "NORMAL")) {
            db.writer().sql("insert into bot_setting(key, value) values ('k', 'v1')").update();
            assertEquals("v1", db.reader().sql("select value from bot_setting where key='k'").query(String.class).single());
            db.writer().sql("update bot_setting set value='v2' where key='k'").update();
            assertEquals("v2", db.reader().sql("select value from bot_setting where key='k'").query(String.class).single());
        }
    }

    // R5 ⓔ (+ R3)
    @Test
    void r5e_userVersionAboveJarStopsStartupWithoutChanges() throws Exception {
        Path file = dir.resolve("e.db");
        try (SqliteDatabase db = SqliteDatabase.open(file, "NORMAL")) {
            db.writer().sql("PRAGMA user_version = 99").update();
        }
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> SqliteDatabase.open(file, "NORMAL"));
        assertTrue(ex.getMessage().contains("99"), ex.getMessage());
        assertTrue(ex.getMessage().contains(String.valueOf(Schema.STEPS.size())), ex.getMessage());
        assertTrue(ex.getMessage().contains("백업에서 되돌리세요"), ex.getMessage());

        // 변화 없음: 열어서 확인(user_version 은 직접 읽는다 — open 은 계속 막히므로 JDBC 로)
        try (Connection c = java.sql.DriverManager.getConnection("jdbc:sqlite:" + file);
             var st = c.createStatement();
             var rs = st.executeQuery("PRAGMA user_version")) {
            assertTrue(rs.next());
            assertEquals(99, rs.getInt(1));
        }
    }

    // R5 ⓕ
    @Test
    void r5f_schemaFilesHaveNoTrailingLineComments() throws IOException {
        Path schemaDir = Path.of("src/main/resources/schema");
        try (DirectoryStream<Path> files = Files.newDirectoryStream(schemaDir, "*.sql")) {
            for (Path f : files) {
                for (String line : Files.readAllLines(f)) {
                    String t = line.strip();
                    if (t.startsWith("--")) {
                        continue;
                    }
                    assertFalse(line.contains("--"), f.getFileName() + ": trailing comment in: " + line);
                }
            }
        }
    }

    // R2
    @Test
    void r2_usageRecordDoesNotThrowWhenRepositoryFails() {
        ClaudeUsageMapper mapper = mock(ClaudeUsageMapper.class);
        doThrow(new IllegalStateException("db down")).when(mapper)
                .insert(anyString(), anyString(), anyString(), any(), anyLong(), anyLong(), anyLong(), anyLong(), anyBoolean());
        UsageService usage = new UsageService(mapper, mock(SettingService.class), 2_000_000L, false, "");
        assertDoesNotThrow(() -> usage.record("agent", "FIX", "opus", "ref", 1, 2, 3, 4, false));
    }
}
