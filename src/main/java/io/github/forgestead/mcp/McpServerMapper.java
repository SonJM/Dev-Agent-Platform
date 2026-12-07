package io.github.forgestead.mcp;

import io.github.forgestead.db.Dates;
import io.github.forgestead.db.Rows;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;

/** mcp_server 저장소. 쓰기는 writer, 조회는 reader. */
@Repository
public class McpServerMapper {

    private final JdbcClient writer;
    private final JdbcClient reader;

    public McpServerMapper(@Qualifier("writer") JdbcClient writer, @Qualifier("reader") JdbcClient reader) {
        this.writer = writer;
        this.reader = reader;
    }

    public List<McpServer> findAll() {
        return reader.sql("SELECT * FROM mcp_server ORDER BY name").query(Rows.of(McpServer.class)).list();
    }

    public McpServer find(String name) {
        return reader.sql("SELECT * FROM mcp_server WHERE name = :name").param("name", name)
                .query(Rows.of(McpServer.class)).optional().orElse(null);
    }

    public int upsert(McpServer s) {
        return writer.sql("""
                        INSERT INTO mcp_server (name, type, url, command, args, headers, tools, description, enabled)
                        VALUES (:name, :type, :url, :command, :args, :headers, :tools, :description, :enabled)
                        ON CONFLICT (name) DO UPDATE SET type = EXCLUDED.type, url = EXCLUDED.url, command = EXCLUDED.command, args = EXCLUDED.args,
                            headers = EXCLUDED.headers, tools = EXCLUDED.tools, description = EXCLUDED.description, enabled = EXCLUDED.enabled,
                            updated_at = %s
                        """.formatted(Dates.NOW_SQL))
                .param("name", s.getName()).param("type", s.getType()).param("url", s.getUrl()).param("command", s.getCommand())
                .param("args", s.getArgs()).param("headers", s.getHeaders()).param("tools", s.getTools())
                .param("description", s.getDescription()).param("enabled", Rows.bit(s.isEnabled()))
                .update();
    }

    public int delete(String name) {
        return writer.sql("DELETE FROM mcp_server WHERE name = :name").param("name", name).update();
    }
}
