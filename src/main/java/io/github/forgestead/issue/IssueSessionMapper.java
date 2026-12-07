package io.github.forgestead.issue;

import io.github.forgestead.db.Dates;
import io.github.forgestead.db.Rows;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * issue_session 저장소. INSERT·UPDATE 는 writer, 조회는 reader.
 * 쓰기(claimState·updateIf·restartIfFinished) 직후 같은 흐름에서 읽는 곳은 {@link #findFresh} (writer) 를 쓴다(03 §7.5 규칙 2).
 */
@Repository
public class IssueSessionMapper {

    private static final String ACTIVE_STATES = "state NOT IN ('NEW','PREPARING','READY','DONE','ABORTED','FAILED')";
    private static final String COLS = """
            id, project_path, issue_number, issue_title, issue_url, default_branch, state,
            claude_session_id, branch_name, design_text, change_summary, commit_sha, pr_url, last_error,
            feedback_rounds, verify_rounds, verify_result, work_type, base_branch, created_at, updated_at
            """;
    private static final String SET_ALL = """
            state = :state, claude_session_id = :claudeSessionId, branch_name = :branchName,
            design_text = :designText, change_summary = :changeSummary, commit_sha = :commitSha,
            pr_url = :prUrl, last_error = :lastError,
            feedback_rounds = :feedbackRounds, verify_rounds = :verifyRounds, verify_result = :verifyResult,
            work_type = :workType, base_branch = :baseBranch, issue_title = :issueTitle, updated_at = %s
            """.formatted(Dates.NOW_SQL);

    private final JdbcClient writer;
    private final JdbcClient reader;

    public IssueSessionMapper(@Qualifier("writer") JdbcClient writer, @Qualifier("reader") JdbcClient reader) {
        this.writer = writer;
        this.reader = reader;
    }

    private static Map<String, Object> params(IssueSession s) {
        Map<String, Object> p = new HashMap<>();
        p.put("state", s.getState());
        p.put("claudeSessionId", s.getClaudeSessionId());
        p.put("branchName", s.getBranchName());
        p.put("designText", s.getDesignText());
        p.put("changeSummary", s.getChangeSummary());
        p.put("commitSha", s.getCommitSha());
        p.put("prUrl", s.getPrUrl());
        p.put("lastError", s.getLastError());
        p.put("feedbackRounds", s.getFeedbackRounds());
        p.put("verifyRounds", s.getVerifyRounds());
        p.put("verifyResult", s.getVerifyResult());
        p.put("workType", s.getWorkType());
        p.put("baseBranch", s.getBaseBranch());
        p.put("issueTitle", s.getIssueTitle());
        p.put("id", s.getId());
        return p;
    }

    /** 충돌(이미 있음)이면 0, 새로 넣었으면 1 이고 s 에 id 를 채운다(INSERT … RETURNING id, 충돌은 빈 결과). */
    public int insertIgnore(IssueSession s) {
        return writer.sql("""
                        INSERT INTO issue_session (project_path, issue_number, issue_title, issue_url, default_branch, state)
                        VALUES (:projectPath, :issueNumber, :issueTitle, :issueUrl, :defaultBranch, :state)
                        ON CONFLICT (project_path, issue_number) DO NOTHING RETURNING id
                        """)
                .param("projectPath", s.getProjectPath()).param("issueNumber", s.getIssueNumber())
                .param("issueTitle", s.getIssueTitle()).param("issueUrl", s.getIssueUrl())
                .param("defaultBranch", s.getDefaultBranch()).param("state", s.getState())
                .query(Long.class).optional()
                .map(id -> {
                    s.setId(id);
                    return 1;
                }).orElse(0);
    }

    public int update(IssueSession s) {
        return writer.sql("UPDATE issue_session SET " + SET_ALL + " WHERE id = :id").params(params(s)).update();
    }

    public IssueSession find(long id) {
        return reader.sql("SELECT " + COLS + " FROM issue_session WHERE id = :id")
                .param("id", id).query(Rows.of(IssueSession.class)).optional().orElse(null);
    }

    /** 쓰기 직후 읽기용: writer 커넥션으로 읽는다. */
    public IssueSession findFresh(long id) {
        return writer.sql("SELECT " + COLS + " FROM issue_session WHERE id = :id")
                .param("id", id).query(Rows.of(IssueSession.class)).optional().orElse(null);
    }

    public IssueSession findByIssue(String projectPath, long iid) {
        return reader.sql("SELECT " + COLS + " FROM issue_session WHERE project_path = :projectPath AND issue_number = :iid")
                .param("projectPath", projectPath).param("iid", iid)
                .query(Rows.of(IssueSession.class)).optional().orElse(null);
    }

    /** 진행 중(사용자와 상호작용하는) 세션 — 동시에 최대 1건. 선분석(PREPARING/READY)은 제외. */
    public IssueSession findActive() {
        return reader.sql("SELECT " + COLS + " FROM issue_session WHERE " + ACTIVE_STATES + " ORDER BY updated_at DESC LIMIT 1")
                .query(Rows.of(IssueSession.class)).optional().orElse(null);
    }

    /** 활성 세션 전부(동시 처리). 오래된 순. */
    public List<IssueSession> findActiveAll() {
        return list("SELECT " + COLS + " FROM issue_session WHERE " + ACTIVE_STATES + " ORDER BY created_at ASC");
    }

    /** 중단 대상: 종료되지 않은 세션 전부(작업 중·확인 대기·대기열 NEW/PREPARING/READY). 오래된 순. */
    public List<IssueSession> findAbortable() {
        return list("SELECT " + COLS + " FROM issue_session WHERE state NOT IN ('DONE','ABORTED','FAILED') ORDER BY created_at ASC");
    }

    /** 사용자 확인을 기다리는 세션 전부. 오래된 순. */
    public List<IssueSession> findWaiting() {
        return list("SELECT " + COLS + " FROM issue_session WHERE state IN ('DESIGN_WAIT','REVIEW_WAIT') ORDER BY created_at ASC");
    }

    public IssueSession findNextNew() {
        return one("NEW");
    }

    public IssueSession findReady() {
        return one("READY");
    }

    public IssueSession findPreparing() {
        return one("PREPARING");
    }

    private IssueSession one(String state) {
        return reader.sql("SELECT " + COLS + " FROM issue_session WHERE state = :state ORDER BY created_at ASC LIMIT 1")
                .param("state", state).query(Rows.of(IssueSession.class)).optional().orElse(null);
    }

    private List<IssueSession> list(String sql) {
        return reader.sql(sql).query(Rows.of(IssueSession.class)).list();
    }

    /** 전체 갱신(조건부): 현재 DB 상태가 expected 일 때만. 선분석 워커가 뒤늦게 결과를 쓸 때 ABORTED 를 덮지 않도록. */
    public int updateIf(IssueSession s, String expected) {
        return writer.sql("UPDATE issue_session SET " + SET_ALL + " WHERE id = :id AND state = :expected")
                .params(params(s)).param("expected", expected).update();
    }

    /** 상태 선점(원자적): 메인 워커와 선분석 워커가 같은 NEW 세션을 동시에 집지 않도록 한다. 반환 1이면 선점 성공. */
    public int claimState(long id, String from, String to) {
        return writer.sql("UPDATE issue_session SET state = :to, updated_at = " + Dates.NOW_SQL + " WHERE id = :id AND state = :from")
                .param("to", to).param("id", id).param("from", from).update();
    }

    /**
     * 종료된 세션(DONE/ABORTED/FAILED)의 수동 재시작(원자적): 종료 상태일 때만 NEW 로 되돌리고 작업 결과 필드를 비운다.
     * 반환 0 이면 그 사이 다른 요청이 이미 재시작했거나 진행 중이라는 뜻 — 호출측은 아무것도 지우지 않고 거부한다.
     */
    public int restartIfFinished(long id, String title) {
        return writer.sql("""
                        UPDATE issue_session SET
                            state = 'NEW', claude_session_id = NULL, branch_name = NULL, design_text = NULL, change_summary = NULL,
                            commit_sha = NULL, pr_url = NULL, last_error = NULL, feedback_rounds = 0, issue_title = :title,
                            updated_at = %s
                        WHERE id = :id AND state IN ('DONE', 'ABORTED', 'FAILED')
                        """.formatted(Dates.NOW_SQL))
                .param("title", title).param("id", id).update();
    }

    public List<IssueSession> recent(int limit) {
        return reader.sql("SELECT " + COLS + " FROM issue_session ORDER BY updated_at DESC LIMIT :limit")
                .param("limit", limit).query(Rows.of(IssueSession.class)).list();
    }

    /** 목록용 경량 조회: 긴 본문(design_text/change_summary)은 제외 — 대시보드가 15초마다 폴링한다. */
    public List<IssueSession> recentLight(int limit) {
        return reader.sql("""
                        SELECT id, project_path, issue_number, issue_title, issue_url, default_branch, state,
                               claude_session_id, branch_name, NULL AS design_text, NULL AS change_summary, commit_sha, pr_url, last_error,
                               feedback_rounds, verify_rounds, NULL AS verify_result, work_type, base_branch, created_at, updated_at
                        FROM issue_session ORDER BY updated_at DESC LIMIT :limit
                        """)
                .param("limit", limit).query(Rows.of(IssueSession.class)).list();
    }
}
