package spike.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/** DDL application, upsert, generated keys and the PostgreSQL-to-SQLite statement rewrites of T-047 sections 4 and 5. */
class SchemaAndStatementTest {

    private static final List<String> TABLES = List.of("agent_skill", "bot_setting", "claude_usage", "issue_event",
            "issue_session", "maintain_turn", "mcp_server", "notification", "research_job", "routine");

    @TempDir
    Path dir;
    SqliteDb db;

    @BeforeEach
    void open() throws Exception {
        db = SqliteDb.open(dir.resolve("t.db"), SqliteDb.Mode.SINGLE_WRITER, SqliteDb.Sync.NORMAL);
        Schema.apply(db.writerDataSource());
    }

    @AfterEach
    void close() {
        db.close();
    }

    private List<String> tableNames() {
        return db.read(c -> c.sql("select name from sqlite_master where type = 'table' and name not like 'sqlite_%' order by name")
                .query(String.class).list());
    }

    @Test
    void ddl_creates_all_ten_tables_and_sets_user_version() throws Exception {
        assertEquals(TABLES, tableNames());
        try (Connection c = db.writerDataSource().getConnection()) {
            assertEquals(1, Schema.userVersion(c));
        }
    }

    @Test
    void ddl_applies_twice_without_error_or_change() throws Exception {
        assertEquals(1, Schema.apply(db.writerDataSource()));            // user_version path: nothing pending
        try (Connection c = db.writerDataSource().getConnection(); Statement st = c.createStatement()) {
            for (String sql : Schema.statements(Schema.script(0))) {      // raw script path: every statement is IF NOT EXISTS
                st.execute(sql);
            }
        }
        assertEquals(TABLES, tableNames());
    }

    @Test
    void strict_tables_reject_wrong_types_and_bad_booleans() {
        assertThrows(RuntimeException.class, () -> db.write(c -> c.sql(
                "insert into issue_session(project_path, issue_number, state) values ('g/r', 'not-a-number', 'NEW')").update()));
        assertThrows(RuntimeException.class, () -> db.write(c -> c.sql(
                "insert into mcp_server(name, type, enabled) values ('x', 'http', 2)").update()));
    }

    @Test
    void upsert_roundtrip_on_bot_setting_replaces_value_and_moves_updated_at() throws Exception {
        String upsert = "insert into bot_setting (key, value, updated_at) values (:k, :v, " + Dates.NOW_SQL + ") "
                + "on conflict (key) do update set value = excluded.value, updated_at = " + Dates.NOW_SQL;
        db.write(c -> c.sql(upsert).param("k", "projects").param("v", "a/b").update());
        String first = db.read(c -> c.sql("select updated_at from bot_setting where key = 'projects'").query(String.class).single());
        Thread.sleep(5);
        db.write(c -> c.sql(upsert).param("k", "projects").param("v", "a/b,c/d").update());
        assertEquals("a/b,c/d", db.read(c -> c.sql("select value from bot_setting where key = :k").param("k", "projects")
                .query(String.class).single()));
        assertEquals(1, (int) db.read(c -> c.sql("select count(*) from bot_setting").query(Integer.class).single()));
        String second = db.read(c -> c.sql("select updated_at from bot_setting where key = 'projects'").query(String.class).single());
        assertTrue(second.compareTo(first) > 0, first + " < " + second);
    }

    @Test
    void upsert_do_nothing_keeps_existing_skill_and_do_update_overwrites_mcp_server() {
        String ins = "insert into agent_skill (name, description, body) values (:n, :d, :b) on conflict (name) do nothing";
        assertEquals(1, (int) db.write(c -> c.sql(ins).param("n", "s").param("d", "d1").param("b", "b1").update()));
        assertEquals(0, (int) db.write(c -> c.sql(ins).param("n", "s").param("d", "d2").param("b", "b2").update()));
        assertEquals("b1", db.read(c -> c.sql("select body from agent_skill where name = 's'").query(String.class).single()));

        String up = "insert into mcp_server (name, type, url, enabled) values (:n, :t, :u, :e) on conflict (name) do update set "
                + "type = excluded.type, url = excluded.url, enabled = excluded.enabled, updated_at = " + Dates.NOW_SQL;
        db.write(c -> c.sql(up).param("n", "m").param("t", "http").param("u", "u1").param("e", true).update());
        db.write(c -> c.sql(up).param("n", "m").param("t", "sse").param("u", "u2").param("e", false).update());
        boolean enabled = db.read(c -> c.sql("select enabled from mcp_server where name = 'm'").query(Boolean.class).single());
        assertFalse(enabled);
        assertEquals("sse", db.read(c -> c.sql("select type from mcp_server where name = 'm'").query(String.class).single()));
    }

    @Test
    void generated_key_returning_clause_and_key_holder_both_work_and_ids_increase() {
        String sql = "insert into notification (kind, level, title) values ('system', 'info', :t)";
        long a = db.write(c -> c.sql(sql + " returning id").param("t", "a").query(Long.class).single());
        long b = db.write(c -> c.sql(sql + " returning id").param("t", "b").query(Long.class).single());
        assertEquals(a + 1, b);
        KeyHolder holder = new GeneratedKeyHolder();
        db.write(c -> c.sql(sql).param("t", "c").update(holder));
        assertEquals(b + 1, holder.getKey().longValue());
    }

    @Test
    void insert_ignore_with_returning_gives_empty_on_conflict() {
        String sql = "insert into issue_session (project_path, issue_number, state) values (:p, :n, 'NEW') "
                + "on conflict (project_path, issue_number) do nothing returning id";
        Optional<Long> first = db.write(c -> c.sql(sql).param("p", "g/r").param("n", 7).query(Long.class).optional());
        Optional<Long> again = db.write(c -> c.sql(sql).param("p", "g/r").param("n", 7).query(Long.class).optional());
        assertTrue(first.isPresent());
        assertTrue(again.isEmpty());
    }

    @Test
    void autoincrement_does_not_reuse_the_id_of_a_deleted_last_row() {
        String sql = "insert into issue_event (session_id, kind) values (1, 'INFO') returning id";
        long a = db.write(c -> c.sql(sql).query(Long.class).single());
        db.write(c -> c.sql("delete from issue_event where session_id = 1").update());
        long b = db.write(c -> c.sql(sql).query(Long.class).single());
        assertTrue(b > a, "event cursor ids must keep growing: " + a + " then " + b);
    }

    @Test
    void notification_prune_uses_limit_offset_order() {
        for (int i = 0; i < 10; i++) {
            db.write(c -> c.sql("insert into notification (kind, level, title) values ('system', 'info', 't')").update());
        }
        int deleted = db.write(c -> c.sql("delete from notification where id <= "
                + "(select id from notification order by id desc limit 1 offset :keep)").param("keep", 4).update());
        assertEquals(6, deleted);
        assertEquals(4, (int) db.read(c -> c.sql("select count(*) from notification").query(Integer.class).single()));
    }

    @Test
    void research_thread_done_at_replaces_bool_or_with_max_of_boolean() {
        String ins = "insert into research_job (root_id, question, projects, state, finished_at, updated_at) "
                + "values (5, 'q', 'g/r', :s, :f, :u)";
        db.write(c -> c.sql(ins).param("s", "DONE").param("f", "2026-12-07T01:00:00.000Z").param("u", "2026-12-07T01:00:00.000Z").update());
        String q = "select case when max(state in ('NEW', 'RUNNING')) = 1 then null "
                + "else max(coalesce(finished_at, updated_at)) end from research_job where root_id = :r";
        assertEquals("2026-12-07T01:00:00.000Z", db.read(c -> c.sql(q).param("r", 5).query(String.class).single()));
        db.write(c -> c.sql(ins).param("s", "RUNNING").param("f", null).param("u", "2026-12-07T02:00:00.000Z").update());
        assertNull(db.read(c -> c.sql(q).param("r", 5).query(String.class).optional().orElse(null)));
    }

    @Test
    void has_detail_boolean_expression_and_in_list_expansion_work() {
        db.write(c -> c.sql("insert into issue_event (session_id, kind, detail) values (1, 'INFO', 'x'), (2, 'INFO', ''), (3, 'INFO', null)").update());
        List<Boolean> flags = db.read(c -> c.sql("select (detail is not null and detail <> '') as has_detail from issue_event "
                + "where id > :after and session_id in (:ids) order by id asc limit :limit")
                .param("after", 0).param("ids", List.of(1L, 2L, 3L)).param("limit", 10).query(Boolean.class).list());
        assertEquals(List.of(true, false, false), flags);
    }

    @Test
    void reserved_looking_column_names_work_unquoted() {
        db.write(c -> c.sql("insert into claude_usage (source) values ('agent')").update());
        List<String> at = db.read(c -> c.sql("select at from claude_usage where at >= :since order by at")
                .param("since", "2000-01-01T00:00:00.000Z").query(String.class).list());
        assertEquals(1, at.size());
        assertThrows(RuntimeException.class, () -> db.write(c -> c.sql("select 1 from nonexistent").query().singleRow()));
        assertThrows(SQLException.class, () -> {
            try (Connection r = java.sql.DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("t.db"));
                    Statement st = r.createStatement()) {
                st.execute("insert into bot_setting(key, value) values ('k', 'v'), ('k', 'dup')");
            }
        });
    }
}
