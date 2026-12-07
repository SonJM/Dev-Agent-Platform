package spike.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Date storage round trips (section 3) and write serialisation (section 7). */
class DateAndConcurrencyTest {

    private static final Pattern FIXED = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @TempDir
    Path dir;

    private SqliteDb freshDb() throws Exception {
        SqliteDb db = SqliteDb.open(dir.resolve("d-" + System.nanoTime() + ".db"), SqliteDb.Mode.SINGLE_WRITER, SqliteDb.Sync.NORMAL);
        Schema.apply(db.writerDataSource());
        return db;
    }

    private static void insertUsage(SqliteDb db, Instant at) {
        db.write(c -> c.sql("insert into claude_usage (at, source) values (:at, 'agent')").param("at", Dates.format(at)).update());
    }

    @Test
    void default_value_is_fixed_width_utc_and_matches_java_clock() throws Exception {
        try (SqliteDb db = freshDb()) {
            db.write(c -> c.sql("insert into notification (kind, level, title) values ('system', 'info', 't')").update());
            String stored = db.read(c -> c.sql("select created_at from notification").query(String.class).single());
            assertTrue(FIXED.matcher(stored).matches(), stored);
            long skewMs = Math.abs(Instant.now().toEpochMilli() - Dates.parse(stored).toInstant().toEpochMilli());
            assertTrue(skewMs < 5_000, "skew " + skewMs);
        }
    }

    @Test
    void java_value_roundtrips_to_the_same_instant_with_millisecond_precision() throws Exception {
        try (SqliteDb db = freshDb()) {
            Instant t = Instant.parse("2026-12-06T23:59:59.999Z");
            insertUsage(db, t);
            String stored = db.read(c -> c.sql("select at from claude_usage").query(String.class).single());
            assertEquals("2026-12-06T23:59:59.999Z", stored);
            assertEquals(t, Dates.parse(stored).toInstant());
        }
    }

    @Test
    void order_by_and_range_condition_are_correct_across_utc_midnight_and_whole_seconds() throws Exception {
        try (SqliteDb db = freshDb()) {
            Instant[] times = {Instant.parse("2026-12-07T00:00:00.500Z"), Instant.parse("2026-12-06T23:59:59.999Z"),
                    Instant.parse("2026-12-07T00:00:00Z"), Instant.parse("2026-12-07T00:00:01Z")};
            for (Instant t : times) {
                insertUsage(db, t);
            }
            List<String> ordered = db.read(c -> c.sql("select at from claude_usage order by at").query(String.class).list());
            assertEquals(List.of("2026-12-06T23:59:59.999Z", "2026-12-07T00:00:00.000Z", "2026-12-07T00:00:00.500Z",
                    "2026-12-07T00:00:01.000Z"), ordered);
            int since = db.read(c -> c.sql("select count(*) from claude_usage where at >= :s")
                    .param("s", Dates.format(Instant.parse("2026-12-07T00:00:00Z"))).query(Integer.class).single());
            assertEquals(3, since);
        }
    }

    @Test
    void instant_to_string_would_break_ordering_which_is_why_fixed_format_is_mandatory() {
        String whole = Instant.parse("2026-12-07T00:00:00Z").toString();            // "...:00Z"
        String half = Instant.parse("2026-12-07T00:00:00.500Z").toString();         // "...:00.500Z"
        assertTrue(whole.compareTo(half) > 0, "text order is wrong for toString(): " + whole + " vs " + half);
    }

    @Test
    void seoul_day_range_uses_utc_boundaries_at_fifteen_hundred() throws Exception {
        try (SqliteDb db = freshDb()) {
            insertUsage(db, Instant.parse("2026-12-06T14:59:59.999Z"));   // 2026-12-06 23:59:59.999 in Seoul
            insertUsage(db, Instant.parse("2026-12-06T15:00:00Z"));       // 2026-12-07 00:00:00 in Seoul
            insertUsage(db, Instant.parse("2026-12-07T14:59:59.999Z"));   // still 2026-12-07 in Seoul
            insertUsage(db, Instant.parse("2026-12-07T15:00:00Z"));       // 2026-12-08 in Seoul
            Instant from = OffsetDateTime.parse("2026-12-07T00:00:00+09:00").toInstant();
            Instant to = from.plusSeconds(86_400);
            List<String> day = db.read(c -> c.sql("select at from claude_usage where at >= :a and at < :b order by at")
                    .param("a", Dates.format(from)).param("b", Dates.format(to)).query(String.class).list());
            assertEquals(2, day.size());
            assertEquals("2026-12-07", Dates.parse(day.get(0)).atZoneSameInstant(SEOUL).toLocalDate().toString());
            assertEquals("2026-12-07", Dates.parse(day.get(1)).atZoneSameInstant(SEOUL).toLocalDate().toString());
        }
    }

    @Test
    void routine_is_due_style_comparison_works_in_java_and_in_sql() throws Exception {
        try (SqliteDb db = freshDb()) {
            db.write(c -> c.sql("insert into routine (name, question, projects, run_at, last_run_at, updated_at) "
                    + "values ('r', 'q', 'g/r', '09:00', :last, :upd)")
                    .param("last", "2026-12-06T00:00:00.000Z").param("upd", "2026-12-06T23:59:59.999Z").update());
            OffsetDateTime slot = OffsetDateTime.parse("2026-12-07T09:00:00+09:00");           // = 2026-12-07T00:00:00Z
            String last = db.read(c -> c.sql("select last_run_at from routine").query(String.class).single());
            String upd = db.read(c -> c.sql("select updated_at from routine").query(String.class).single());
            boolean dueInJava = Dates.parse(last).toInstant().isBefore(slot.toInstant())
                    && Dates.parse(upd).toInstant().isBefore(slot.toInstant());
            int dueInSql = db.read(c -> c.sql("select count(*) from routine where last_run_at < :s and updated_at < :s")
                    .param("s", Dates.format(slot)).query(Integer.class).single());
            assertTrue(dueInJava);
            assertEquals(1, dueInSql);
        }
    }

    @Test
    void single_writer_read_pool_rejects_writes_loudly_and_sees_committed_data() throws Exception {
        try (SqliteDb db = freshDb()) {
            db.write(c -> c.sql("insert into notification (kind, level, title) values ('system', 'info', 't')").update());
            assertEquals(1, (int) db.read(c -> c.sql("select count(*) from notification").query(Integer.class).single()));
            Exception e = org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class, () -> db.read(c -> c.sql(
                    "insert into notification (kind, level, title) values ('system', 'info', 'x')").update()));
            assertTrue(String.valueOf(e.getCause() == null ? e.getMessage() : e.getCause().getMessage()).toLowerCase().contains("readonly"),
                    e.toString());
        }
    }

    @ParameterizedTest
    @EnumSource(value = SqliteDb.Mode.class, names = {"LOCK", "SINGLE_WRITER", "POOL1"})
    void serialised_modes_keep_every_row_with_zero_busy_under_eight_writer_threads(SqliteDb.Mode mode) throws Exception {
        Workload.Result r = Workload.run(dir, mode, SqliteDb.Sync.NORMAL, 8, 100, 2);
        assertEquals(800, r.actual(), mode + " first other error: " + r.firstOther());
        assertEquals(0, r.busy(), mode.toString());
        assertEquals(0, r.other(), r.firstOther());
    }
}
