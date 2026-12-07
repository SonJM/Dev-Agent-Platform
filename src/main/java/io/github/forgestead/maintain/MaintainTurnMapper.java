package io.github.forgestead.maintain;

import io.github.forgestead.db.Dates;
import io.github.forgestead.db.Rows;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;

/** maintain_turn 저장소. 쓰기는 writer, 조회는 reader. */
@Repository
public class MaintainTurnMapper {

    private final JdbcClient writer;
    private final JdbcClient reader;

    public MaintainTurnMapper(@Qualifier("writer") JdbcClient writer, @Qualifier("reader") JdbcClient reader) {
        this.writer = writer;
        this.reader = reader;
    }

    /** 삽입하고 생성된 id 를 t 에 채운다(INSERT … RETURNING id). 반환 1. */
    public int insert(MaintainTurn t) {
        Long id = writer.sql("""
                        INSERT INTO maintain_turn (thread_id, question, state, model)
                        VALUES (:threadId, :question, :state, :model) RETURNING id
                        """)
                .param("threadId", t.getThreadId()).param("question", t.getQuestion())
                .param("state", t.getState()).param("model", t.getModel())
                .query(Long.class).single();
        t.setId(id);
        return 1;
    }

    /** 새 대화의 첫 차례는 삽입 뒤 thread_id = id 로 맞춘다. */
    public int fixThread(long id) {
        return writer.sql("UPDATE maintain_turn SET thread_id = id WHERE id = :id AND thread_id = 0").param("id", id).update();
    }

    public int update(MaintainTurn t) {
        return writer.sql("""
                        UPDATE maintain_turn SET state = :state, answer_md = :answerMd, claude_session_id = :claudeSessionId,
                            last_error = :lastError, turns = :turns, input_tokens = :inputTokens, output_tokens = :outputTokens,
                            elapsed_ms = :elapsedMs, started_at = :startedAt, finished_at = :finishedAt, updated_at = %s
                        WHERE id = :id
                        """.formatted(Dates.NOW_SQL))
                .param("state", t.getState()).param("answerMd", t.getAnswerMd()).param("claudeSessionId", t.getClaudeSessionId())
                .param("lastError", t.getLastError()).param("turns", t.getTurns()).param("inputTokens", t.getInputTokens())
                .param("outputTokens", t.getOutputTokens()).param("elapsedMs", t.getElapsedMs())
                .param("startedAt", Dates.format(t.getStartedAt())).param("finishedAt", Dates.format(t.getFinishedAt()))
                .param("id", t.getId()).update();
    }

    public MaintainTurn find(long id) {
        return reader.sql("SELECT * FROM maintain_turn WHERE id = :id").param("id", id)
                .query(Rows.of(MaintainTurn.class)).optional().orElse(null);
    }

    public List<MaintainTurn> findThread(long threadId) {
        return reader.sql("SELECT * FROM maintain_turn WHERE thread_id = :threadId ORDER BY id ASC").param("threadId", threadId)
                .query(Rows.of(MaintainTurn.class)).list();
    }

    public List<MaintainTurn> findActive() {
        return reader.sql("SELECT * FROM maintain_turn WHERE state IN ('NEW', 'RUNNING') ORDER BY id ASC")
                .query(Rows.of(MaintainTurn.class)).list();
    }

    /** 이 대화에서 앞선 차례가 실제로 연 Claude 세션(없으면 null → 새 세션). */
    public String lastSession(long threadId, long beforeId) {
        return reader.sql("""
                        SELECT claude_session_id FROM maintain_turn
                        WHERE thread_id = :threadId AND id < :beforeId AND claude_session_id IS NOT NULL AND started_at IS NOT NULL
                        ORDER BY id DESC LIMIT 1
                        """)
                .param("threadId", threadId).param("beforeId", beforeId).query(String.class).optional().orElse(null);
    }

    /** 대화 목록(최근 순): 첫 요청을 제목으로, 마지막 차례의 상태를 대화 상태로. */
    public List<ThreadRow> threads(int limit) {
        return reader.sql("""
                        SELECT t.thread_id AS id, COUNT(*) AS turns, MAX(t.updated_at) AS updated_at,
                               (SELECT f.question FROM maintain_turn f WHERE f.id = t.thread_id) AS title,
                               (SELECT l.state FROM maintain_turn l WHERE l.thread_id = t.thread_id ORDER BY l.id DESC LIMIT 1) AS state
                        FROM maintain_turn t GROUP BY t.thread_id ORDER BY MAX(t.id) DESC LIMIT :limit
                        """)
                .param("limit", limit).query(Rows.of(ThreadRow.class)).list();
    }

    public static class ThreadRow {
        private long id;
        private int turns;
        private String title;
        private String state;
        private OffsetDateTime updatedAt;
        public long getId() { return id; }
        public void setId(long id) { this.id = id; }
        public int getTurns() { return turns; }
        public void setTurns(int turns) { this.turns = turns; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public String getState() { return state; }
        public void setState(String state) { this.state = state; }
        public OffsetDateTime getUpdatedAt() { return updatedAt; }
        public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
    }
}
