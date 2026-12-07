package io.github.forgestead.research;

import io.github.forgestead.db.Dates;
import io.github.forgestead.db.Rows;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;

/** research_job 저장소. 쓰기는 writer, 조회는 reader. */
@Repository
public class ResearchJobMapper {

    private final JdbcClient writer;
    private final JdbcClient reader;

    public ResearchJobMapper(@Qualifier("writer") JdbcClient writer, @Qualifier("reader") JdbcClient reader) {
        this.writer = writer;
        this.reader = reader;
    }

    /**
     * 스레드가 끝난 시각: 진행 중(NEW/RUNNING)인 항목이 하나라도 있으면 NULL, 아니면 항목들의 종료 시각 중 가장 늦은 것.
     * 후속 질문을 하면 그만큼 뒤로 밀린다(첨부 이미지 정리 기준).
     */
    public OffsetDateTime threadDoneAt(long rootId) {
        return reader.sql("""
                        SELECT CASE WHEN MAX(state IN ('NEW', 'RUNNING')) = 1 THEN NULL ELSE MAX(COALESCE(finished_at, updated_at)) END
                        FROM research_job WHERE root_id = :rootId
                        """)
                .param("rootId", rootId)
                .query((rs, i) -> Dates.parse(rs.getString(1))).list()
                .get(0);
    }

    /** 첨부 이미지 이름 기록(접수 직후 한 번). */
    public int setAttachments(long id, String attachments) {
        return writer.sql("UPDATE research_job SET attachments = :attachments WHERE id = :id")
                .param("attachments", attachments).param("id", id).update();
    }

    /** 삽입하고 생성된 id 를 j 에 채운다(INSERT … RETURNING id). 반환 1. */
    public int insert(ResearchJob j) {
        Long id = writer.sql("""
                        INSERT INTO research_job (parent_id, root_id, question, projects, model, effort, state, claude_session_id, notify, requester, verify, kind)
                        VALUES (:parentId, :rootId, :question, :projects, :model, :effort, :state, :claudeSessionId, :notify, :requester, :verify, :kind)
                        RETURNING id
                        """)
                .param("parentId", j.getParentId()).param("rootId", j.getRootId()).param("question", j.getQuestion())
                .param("projects", j.getProjects()).param("model", j.getModel()).param("effort", j.getEffort())
                .param("state", j.getState()).param("claudeSessionId", j.getClaudeSessionId())
                .param("notify", Rows.bit(j.isNotify())).param("requester", j.getRequester())
                .param("verify", Rows.bit(j.isVerify())).param("kind", j.getKind())
                .query(Long.class).single();
        j.setId(id);
        return 1;
    }

    /** 루트는 삽입 뒤 root_id = id 로 맞춘다. */
    public int fixRoot(long id) {
        return writer.sql("UPDATE research_job SET root_id = id WHERE id = :id AND root_id = 0").param("id", id).update();
    }

    public int update(ResearchJob j) {
        return writer.sql("""
                        UPDATE research_job SET state = :state, claude_session_id = :claudeSessionId, result_md = :resultMd,
                            last_error = :lastError, turns = :turns, input_tokens = :inputTokens, output_tokens = :outputTokens,
                            elapsed_ms = :elapsedMs, started_at = :startedAt, finished_at = :finishedAt,
                            verify_state = :verifyState, verify_md = :verifyMd, updated_at = %s
                        WHERE id = :id
                        """.formatted(Dates.NOW_SQL))
                .param("state", j.getState()).param("claudeSessionId", j.getClaudeSessionId()).param("resultMd", j.getResultMd())
                .param("lastError", j.getLastError()).param("turns", j.getTurns()).param("inputTokens", j.getInputTokens())
                .param("outputTokens", j.getOutputTokens()).param("elapsedMs", j.getElapsedMs())
                .param("startedAt", Dates.format(j.getStartedAt())).param("finishedAt", Dates.format(j.getFinishedAt()))
                .param("verifyState", j.getVerifyState()).param("verifyMd", j.getVerifyMd()).param("id", j.getId())
                .update();
    }

    public ResearchJob find(long id) {
        return reader.sql("SELECT * FROM research_job WHERE id = :id").param("id", id)
                .query(Rows.of(ResearchJob.class)).optional().orElse(null);
    }

    /** 루트 목록(최신 순). 목록엔 결과 본문을 싣지 않는다. */
    public List<ResearchJob> findRoots(int limit) {
        return reader.sql("""
                        SELECT id, parent_id, root_id, question, projects, model, effort, state, claude_session_id, NULL AS result_md,
                               last_error, turns, input_tokens, output_tokens, elapsed_ms, notify, requester, verify, verify_state, NULL AS verify_md, kind, attachments,
                               created_at, started_at, finished_at, updated_at
                        FROM research_job WHERE parent_id IS NULL ORDER BY id DESC LIMIT :limit
                        """)
                .param("limit", limit).query(Rows.of(ResearchJob.class)).list();
    }

    /** 스레드 전체(루트 + 후속), 오래된 순. */
    public List<ResearchJob> findThread(long rootId) {
        return reader.sql("SELECT * FROM research_job WHERE root_id = :rootId ORDER BY id ASC").param("rootId", rootId)
                .query(Rows.of(ResearchJob.class)).list();
    }

    public List<ResearchJob> findByState(String state) {
        return reader.sql("SELECT * FROM research_job WHERE state = :state ORDER BY id ASC").param("state", state)
                .query(Rows.of(ResearchJob.class)).list();
    }

    public ResearchJob findNextNew() {
        return reader.sql("SELECT * FROM research_job WHERE state = 'NEW' ORDER BY id ASC LIMIT 1")
                .query(Rows.of(ResearchJob.class)).optional().orElse(null);
    }

    /** 스레드별 상태 요약용: 루트의 자식 수와 마지막 항목 상태. 빈 목록은 빈 결과(빈 IN 은 SQL 오류라 걸러낸다). */
    public List<ThreadSummary> summaries(List<Long> rootIds) {
        if (rootIds == null || rootIds.isEmpty()) {
            return List.of();
        }
        return reader.sql("""
                        SELECT root_id AS id, COUNT(*) - 1 AS followups,
                               (SELECT state FROM research_job r2 WHERE r2.root_id = r.root_id ORDER BY id DESC LIMIT 1) AS state,
                               MAX(updated_at) AS updated_at
                        FROM research_job r WHERE root_id IN (:rootIds)
                        GROUP BY root_id
                        """)
                .param("rootIds", rootIds).query(Rows.of(ThreadSummary.class)).list();
    }

    public static class ThreadSummary {
        private long id;
        private int followups;
        private String state;
        private OffsetDateTime updatedAt;
        public long getId() { return id; }
        public void setId(long id) { this.id = id; }
        public int getFollowups() { return followups; }
        public void setFollowups(int followups) { this.followups = followups; }
        public String getState() { return state; }
        public void setState(String state) { this.state = state; }
        public OffsetDateTime getUpdatedAt() { return updatedAt; }
        public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
    }
}
