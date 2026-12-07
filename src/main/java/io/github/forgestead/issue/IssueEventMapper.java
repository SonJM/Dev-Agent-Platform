package io.github.forgestead.issue;

import io.github.forgestead.db.Rows;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;

/** issue_event 저장소. insert·delete 는 writer, 조회는 reader. */
@Repository
public class IssueEventMapper {

    private final JdbcClient writer;
    private final JdbcClient reader;

    public IssueEventMapper(@Qualifier("writer") JdbcClient writer, @Qualifier("reader") JdbcClient reader) {
        this.writer = writer;
        this.reader = reader;
    }

    /** 삽입하고 생성된 id 를 e 에 채운다(INSERT … RETURNING id). 반환 1. */
    public int insert(IssueEvent e) {
        Long id = writer.sql("INSERT INTO issue_event (session_id, kind, message, detail) VALUES (:sessionId, :kind, :message, :detail) RETURNING id")
                .param("sessionId", e.getSessionId()).param("kind", e.getKind())
                .param("message", e.getMessage()).param("detail", e.getDetail())
                .query(Long.class).single();
        e.setId(id);
        return 1;
    }

    public List<IssueEvent> listAfter(long sessionId, long afterId, int limit) {
        return reader.sql("""
                        SELECT id, session_id, kind, message, detail, created_at FROM issue_event
                        WHERE session_id = :sessionId AND id > :afterId
                        ORDER BY id ASC LIMIT :limit
                        """)
                .param("sessionId", sessionId).param("afterId", afterId).param("limit", limit)
                .query(Rows.of(IssueEvent.class)).list();
    }

    /** 목록용 경량 조회: detail 제외 + 존재 여부만. 도구 결과/프롬프트 본문이 커서 세션당 수 MB 가 될 수 있다. */
    public List<IssueEvent> listAfterLight(long sessionId, long afterId, int limit) {
        return reader.sql("""
                        SELECT id, session_id, kind, message, NULL AS detail,
                               (detail IS NOT NULL AND detail <> '') AS has_detail, created_at
                        FROM issue_event WHERE session_id = :sessionId AND id > :afterId
                        ORDER BY id ASC LIMIT :limit
                        """)
                .param("sessionId", sessionId).param("afterId", afterId).param("limit", limit)
                .query(Rows.of(IssueEvent.class)).list();
    }

    /** 여러 세션(질의 스레드의 항목들)의 이벤트를 id 순으로 한 번에. 경량 조회. 빈 목록은 호출 전에 걸러야 한다(빈 IN 은 SQL 오류) — 여기서도 빈 결과로 막는다. */
    public List<IssueEvent> listAfterLightIn(List<Long> sessionIds, long afterId, int limit) {
        if (sessionIds == null || sessionIds.isEmpty()) {
            return List.of();
        }
        return reader.sql("""
                        SELECT id, session_id, kind, message, NULL AS detail,
                               (detail IS NOT NULL AND detail != '') AS has_detail, created_at
                        FROM issue_event WHERE id > :afterId AND session_id IN (:sessionIds)
                        ORDER BY id ASC LIMIT :limit
                        """)
                .param("sessionIds", sessionIds).param("afterId", afterId).param("limit", limit)
                .query(Rows.of(IssueEvent.class)).list();
    }

    public IssueEvent findOne(long id) {
        return reader.sql("SELECT id, session_id, kind, message, detail, created_at FROM issue_event WHERE id = :id")
                .param("id", id).query(Rows.of(IssueEvent.class)).optional().orElse(null);
    }

    public long lastId(long sessionId) {
        return reader.sql("SELECT COALESCE(MAX(id), 0) FROM issue_event WHERE session_id = :sessionId")
                .param("sessionId", sessionId).query(Long.class).single();
    }

    /** 세션 재시작 시 이전 라운드 이벤트 정리. */
    public int deleteBySession(long sessionId) {
        return writer.sql("DELETE FROM issue_event WHERE session_id = :sessionId").param("sessionId", sessionId).update();
    }
}
