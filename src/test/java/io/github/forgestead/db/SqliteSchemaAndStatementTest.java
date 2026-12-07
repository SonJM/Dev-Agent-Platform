package io.github.forgestead.db;

import io.github.forgestead.admin.SettingMapper;
import io.github.forgestead.issue.IssueEvent;
import io.github.forgestead.issue.IssueEventMapper;
import io.github.forgestead.issue.IssueSession;
import io.github.forgestead.issue.IssueSessionMapper;
import io.github.forgestead.llm.ClaudeUsageMapper;
import io.github.forgestead.maintain.MaintainTurn;
import io.github.forgestead.maintain.MaintainTurnMapper;
import io.github.forgestead.mcp.McpServer;
import io.github.forgestead.mcp.McpServerMapper;
import io.github.forgestead.notify.Notification;
import io.github.forgestead.notify.NotificationMapper;
import io.github.forgestead.research.ResearchJob;
import io.github.forgestead.research.ResearchJobMapper;
import io.github.forgestead.routine.Routine;
import io.github.forgestead.routine.RoutineMapper;
import io.github.forgestead.skill.AgentSkill;
import io.github.forgestead.skill.AgentSkillMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TC-043 ①~⑧ + 저장소 왕복(넣기 → 읽기 → 고치기 → 읽기). 실제 SQLite 파일, Spring 컨텍스트 없음. */
class SqliteSchemaAndStatementTest {

    private static final Pattern FIXED_ISO = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z");

    @TempDir
    Path dir;
    SqliteDatabase db;

    @BeforeEach
    void open() {
        db = SqliteDatabase.open(dir.resolve("t.db"), "NORMAL");
    }

    @AfterEach
    void close() {
        db.close();
    }

    private int count(String sql) {
        return db.writer().sql(sql).query(Integer.class).single();
    }

    @Test
    void tc043_1_emptyDbGetsSchemaVersion1With10TablesAnd4Indexes() {
        assertEquals(1, db.schemaVersion());
        assertEquals(1, count("PRAGMA user_version"));
        assertEquals(10, count("select count(*) from sqlite_master where type='table' and name not like 'sqlite_%'"));
        assertEquals(4, count("select count(*) from sqlite_master where type='index' and name like 'idx_%'"));
    }

    @Test
    void tc043_2_applyingTwiceChangesNothing() throws Exception {
        int tables = count("select count(*) from sqlite_master");
        assertEquals(1, Schema.apply(db.writerDataSource()));
        assertEquals(tables, count("select count(*) from sqlite_master"));
        db.close();
        db = SqliteDatabase.open(dir.resolve("t.db"), "NORMAL");   // 재연결(재기동)도 같은 결과
        assertEquals(1, db.schemaVersion());
        assertEquals(tables, count("select count(*) from sqlite_master"));
    }

    @Test
    void tc043_3_dateTextIsFixedWidthAndSortsByTime() {
        String zeroMillis = Dates.format(Instant.parse("2026-12-07T00:00:00Z"));
        assertEquals("2026-12-07T00:00:00.000Z", zeroMillis);
        assertTrue(FIXED_ISO.matcher(Dates.format(Instant.now())).matches());
        assertTrue(FIXED_ISO.matcher(Dates.format(OffsetDateTime.of(2026, 1, 2, 3, 4, 5, 0, ZoneOffset.ofHours(9)))).matches());
        assertEquals("2026-01-01T18:04:05.000Z", Dates.format(OffsetDateTime.of(2026, 1, 2, 3, 4, 5, 0, ZoneOffset.ofHours(9))));
        List<Instant> times = List.of(Instant.parse("2026-12-07T00:00:00.000Z"), Instant.parse("2026-12-07T00:00:00.050Z"),
                Instant.parse("2026-12-07T00:00:01Z"), Instant.parse("2027-01-01T00:00:00Z"));
        List<String> texts = new ArrayList<>(times.stream().map(Dates::format).toList());
        List<String> sorted = new ArrayList<>(texts);
        java.util.Collections.sort(sorted);
        assertEquals(texts, sorted);
        // SQL 현재 시각도 같은 형식
        String now = db.writer().sql("select " + Dates.NOW_SQL).query(String.class).single();
        assertTrue(FIXED_ISO.matcher(now).matches(), now);
        assertEquals(OffsetDateTime.parse("2026-12-07T00:00:00Z"), Dates.parse("2026-12-07T00:00:00.000Z"));
    }

    @Test
    void tc043_4_kstTodayRangeIsHalfOpen() {
        ZoneId kst = ZoneId.of("Asia/Seoul");
        ZonedDateTime from = ZonedDateTime.of(2026, 12, 8, 0, 0, 0, 0, kst);
        String f = Dates.format(from.toInstant());
        String t = Dates.format(from.plusDays(1).toInstant());
        assertEquals("2026-12-07T15:00:00.000Z", f);
        for (String at : List.of("2026-12-07T14:59:59.999Z", "2026-12-07T15:00:00.000Z", "2026-12-08T14:59:59.999Z", "2026-12-08T15:00:00.000Z")) {
            db.writer().sql("INSERT INTO claude_usage (at, source) VALUES (:at, 'agent')").param("at", at).update();
        }
        List<String> hit = db.reader().sql("SELECT at FROM claude_usage WHERE at >= :f AND at < :t ORDER BY at")
                .param("f", f).param("t", t).query(String.class).list();
        assertEquals(List.of("2026-12-07T15:00:00.000Z", "2026-12-08T14:59:59.999Z"), hit);
    }

    @Test
    void tc043_5_strictRejectsWrongTypes() {
        assertThrows(Exception.class, () -> db.writer()
                .sql("INSERT INTO claude_usage (source, input_tokens) VALUES ('agent', 'abc')").update());
        assertThrows(Exception.class, () -> db.writer()
                .sql("INSERT INTO claude_usage (source, limit_hit) VALUES ('agent', 2)").update());
        assertEquals(0, count("select count(*) from claude_usage"));
    }

    @Test
    void tc043_6_returningIdMatchesAndIgnoredConflictIsEmpty() {
        IssueSessionMapper sessions = new IssueSessionMapper(db.writer(), db.reader());
        IssueSession s = session("g/r", 1);
        assertEquals(1, sessions.insertIgnore(s));
        assertTrue(s.getId() > 0);
        assertEquals(s.getId(), sessions.find(s.getId()).getId());
        IssueSession dup = session("g/r", 1);
        assertEquals(0, sessions.insertIgnore(dup));
        assertEquals(0, dup.getId());
        IssueEventMapper events = new IssueEventMapper(db.writer(), db.reader());
        IssueEvent e = new IssueEvent(s.getId(), "INFO", "m", "d");
        events.insert(e);
        assertEquals(e.getId(), events.lastId(s.getId()));
    }

    @Test
    void tc043_7_emptyInListsAreFilteredAndNonEmptyWork() {
        IssueEventMapper events = new IssueEventMapper(db.writer(), db.reader());
        ResearchJobMapper jobs = new ResearchJobMapper(db.writer(), db.reader());
        assertTrue(events.listAfterLightIn(List.of(), 0, 10).isEmpty());
        assertTrue(jobs.summaries(List.of()).isEmpty());
        events.insert(new IssueEvent(7L, "INFO", "a", "full"));
        events.insert(new IssueEvent(8L, "INFO", "b", null));
        events.insert(new IssueEvent(9L, "INFO", "c", null));
        List<IssueEvent> got = events.listAfterLightIn(List.of(7L, 8L), 0, 10);
        assertEquals(2, got.size());
        assertTrue(got.get(0).isHasDetail());
        assertFalse(got.get(1).isHasDetail());
        assertNull(got.get(0).getDetail());
    }

    @Test
    void tc043_8_pruneKeepsOnlyRecent200() {
        NotificationMapper notes = new NotificationMapper(db.writer(), db.reader());
        for (int i = 0; i < 250; i++) {
            Notification n = new Notification();
            n.setKind("system");
            n.setLevel("info");
            n.setTitle("t" + i);
            notes.insert(n);
        }
        assertEquals(50, notes.prune(200));
        assertEquals(200, count("select count(*) from notification"));
        assertEquals("t249", notes.recent(1).get(0).getTitle());
        assertEquals(0, notes.prune(200));   // 200건 이하면 아무것도 지우지 않는다
    }

    // ---------------------------------------------------------------- 왕복

    private static IssueSession session(String project, long n) {
        IssueSession s = new IssueSession();
        s.setProjectPath(project);
        s.setIssueNumber(n);
        s.setIssueTitle("title");
        s.setIssueUrl("http://x/" + n);
        s.setDefaultBranch("main");
        s.setState(IssueSession.NEW);
        return s;
    }

    @Test
    void roundTrip_settingAndSkillAndMcp() {
        SettingMapper settings = new SettingMapper(db.writer(), db.reader());
        assertNull(settings.get("k"));
        settings.upsert("k", "v1");
        settings.upsert("k", "v2");
        assertEquals("v2", settings.get("k"));

        AgentSkillMapper skills = new AgentSkillMapper(db.writer(), db.reader());
        AgentSkill sk = new AgentSkill();
        sk.setName("s1");
        sk.setDescription("d");
        sk.setBody("b");
        sk.setEnabled(false);
        assertEquals(1, skills.insertIfAbsent(sk));
        assertEquals(0, skills.insertIfAbsent(sk));
        sk.setBody("b2");
        sk.setEnabled(true);
        skills.upsert(sk);
        AgentSkill read = skills.findAll().get(0);
        assertEquals("b2", read.getBody());
        assertTrue(read.isEnabled());
        assertNotNull(read.getUpdatedAt());
        assertEquals(1, skills.delete("s1"));

        McpServerMapper mcp = new McpServerMapper(db.writer(), db.reader());
        McpServer m = new McpServer();
        m.setName("srv");
        m.setType("http");
        m.setUrl("http://u");
        m.setEnabled(true);
        mcp.upsert(m);
        m.setEnabled(false);
        mcp.upsert(m);
        assertFalse(mcp.find("srv").isEnabled());
        assertEquals(1, mcp.findAll().size());
        assertEquals(1, mcp.delete("srv"));
        assertNull(mcp.find("srv"));
    }

    @Test
    void roundTrip_issueSessionClaimUpdateRestart() {
        IssueSessionMapper sessions = new IssueSessionMapper(db.writer(), db.reader());
        IssueSession s = session("g/r", 5);
        sessions.insertIgnore(s);
        assertEquals(1, sessions.claimState(s.getId(), "NEW", "ANALYZING"));
        assertEquals(0, sessions.claimState(s.getId(), "NEW", "ANALYZING"));   // 선점은 한 번만
        IssueSession fresh = sessions.findFresh(s.getId());
        assertEquals("ANALYZING", fresh.getState());
        fresh.setDesignText("design");
        fresh.setFeedbackRounds(2);
        assertEquals(0, sessions.updateIf(fresh, "NEW"));
        assertEquals(1, sessions.updateIf(fresh, "ANALYZING"));
        IssueSession read = sessions.find(s.getId());
        assertEquals("design", read.getDesignText());
        assertEquals(2, read.getFeedbackRounds());
        assertNotNull(read.getCreatedAt());
        assertEquals(1, sessions.findActiveAll().size());
        assertEquals(1, sessions.findAbortable().size());
        assertNull(sessions.recentLight(5).get(0).getDesignText());
        assertEquals(0, sessions.restartIfFinished(s.getId(), "t2"));   // 진행 중이면 거부
        sessions.claimState(s.getId(), "ANALYZING", "DONE");
        assertEquals(1, sessions.restartIfFinished(s.getId(), "t2"));
        IssueSession again = sessions.find(s.getId());
        assertEquals("NEW", again.getState());
        assertEquals("t2", again.getIssueTitle());
        assertNull(again.getDesignText());
        assertNotNull(sessions.findNextNew());
        assertEquals(s.getId(), sessions.findByIssue("g/r", 5).getId());
    }

    @Test
    void roundTrip_researchRoutineMaintainUsage() {
        ResearchJobMapper jobs = new ResearchJobMapper(db.writer(), db.reader());
        ResearchJob j = new ResearchJob();
        j.setQuestion("q");
        j.setProjects("g/r");
        j.setState(ResearchJob.NEW);
        j.setNotify(true);
        j.setVerify(true);
        jobs.insert(j);
        jobs.fixRoot(j.getId());
        jobs.setAttachments(j.getId(), "1.png");
        ResearchJob r = jobs.find(j.getId());
        assertEquals(j.getId(), r.getRootId());
        assertTrue(r.isNotify());
        assertTrue(r.isVerify());
        assertEquals("doc", r.getKind());
        assertEquals("1.png", r.getAttachments());
        assertNull(jobs.threadDoneAt(j.getId()));            // 진행 중(NEW)이면 NULL
        r.setState(ResearchJob.DONE);
        r.setFinishedAt(OffsetDateTime.parse("2026-12-07T01:02:03Z"));
        jobs.update(r);
        assertEquals(OffsetDateTime.parse("2026-12-07T01:02:03Z"), jobs.threadDoneAt(j.getId()));
        assertEquals(1, jobs.summaries(List.of(j.getId())).size());
        assertEquals(1, jobs.findRoots(10).size());
        assertEquals(1, jobs.findThread(j.getId()).size());

        RoutineMapper routines = new RoutineMapper(db.writer(), db.reader());
        Routine rt = new Routine();
        rt.setName("n");
        rt.setQuestion("q");
        rt.setProjects("g/r");
        rt.setRunAt("09:00");
        routines.insert(rt);
        assertNull(routines.find(rt.getId()).getVerify());   // 널 허용 불리언
        rt.setVerify(Boolean.FALSE);
        routines.update(rt);
        assertEquals(Boolean.FALSE, routines.find(rt.getId()).getVerify());
        routines.markRun(rt.getId(), 3L);
        Routine ran = routines.find(rt.getId());
        assertNotNull(ran.getLastRunAt());
        assertEquals(3L, ran.getLastJobId());

        MaintainTurnMapper turns = new MaintainTurnMapper(db.writer(), db.reader());
        MaintainTurn t = new MaintainTurn();
        t.setThreadId(0);
        t.setQuestion("q1");
        t.setState(MaintainTurn.NEW);
        turns.insert(t);
        turns.fixThread(t.getId());
        t.setState(MaintainTurn.RUNNING);
        t.setClaudeSessionId("sess");
        t.setStartedAt(OffsetDateTime.parse("2026-12-07T01:02:03.500Z"));
        turns.update(t);
        assertEquals("sess", turns.lastSession(t.getId(), t.getId() + 1));
        assertEquals(1, turns.findActive().size());
        assertEquals("q1", turns.threads(5).get(0).getTitle());
        assertNotNull(turns.threads(5).get(0).getUpdatedAt());

        ClaudeUsageMapper usage = new ClaudeUsageMapper(db.writer(), db.reader());
        usage.insert("agent", "FIX", "opus", "ref", 10, 20, 30, 40, true);
        List<Map<String, Object>> rows = usage.since(OffsetDateTime.now().minusHours(1));
        assertEquals(1, rows.size());
        assertEquals(Boolean.TRUE, rows.get(0).get("limit_hit"));
        assertEquals(10L, rows.get(0).get("input_tokens"));
        assertTrue(rows.get(0).get("at") instanceof OffsetDateTime);
        assertTrue(usage.since(OffsetDateTime.now().plusHours(1)).isEmpty());
    }
}
