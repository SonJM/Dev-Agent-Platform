package io.github.forgestead.notify;

import io.github.forgestead.db.Rows;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;

/** notification 저장소. 쓰기는 writer, 조회는 reader. */
@Repository
public class NotificationMapper {

    private final JdbcClient writer;
    private final JdbcClient reader;

    public NotificationMapper(@Qualifier("writer") JdbcClient writer, @Qualifier("reader") JdbcClient reader) {
        this.writer = writer;
        this.reader = reader;
    }

    public int insert(Notification n) {
        return writer.sql("INSERT INTO notification (kind, level, title, body, link) VALUES (:kind, :level, :title, :body, :link)")
                .param("kind", n.getKind()).param("level", n.getLevel()).param("title", n.getTitle())
                .param("body", n.getBody()).param("link", n.getLink()).update();
    }

    public List<Notification> recent(int limit) {
        return reader.sql("SELECT * FROM notification ORDER BY id DESC LIMIT :limit").param("limit", limit)
                .query(Rows.of(Notification.class)).list();
    }

    /** 최근 keep 건만 남긴다. */
    public int prune(int keep) {
        return writer.sql("DELETE FROM notification WHERE id <= (SELECT id FROM notification ORDER BY id DESC LIMIT 1 OFFSET :keep)")
                .param("keep", keep).update();
    }
}
