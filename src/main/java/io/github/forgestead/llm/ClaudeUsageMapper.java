package io.github.forgestead.llm;

import io.github.forgestead.db.Dates;
import io.github.forgestead.db.Rows;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Claude 호출 1건당 토큰 사용량 기록(claude_usage). 구독제라 비용 대신 토큰으로 사용량을 본다.
 * source: agent(이슈 에이전트). 예전 행의 ops·chat 출처는 그대로 남지만 새로 생기지 않는다. limit_hit: 이 호출에서 사용량 한도 메시지를 봤는지.
 */
@Repository
public class ClaudeUsageMapper {

    private final JdbcClient writer;
    private final JdbcClient reader;

    public ClaudeUsageMapper(@Qualifier("writer") JdbcClient writer, @Qualifier("reader") JdbcClient reader) {
        this.writer = writer;
        this.reader = reader;
    }

    public void insert(String source, String stage, String model, String ref, long input, long output, long cacheRead,
                       long cacheCreate, boolean limitHit) {
        writer.sql("""
                        INSERT INTO claude_usage (source, stage, model, ref, input_tokens, output_tokens, cache_read, cache_create, limit_hit)
                        VALUES (:source, :stage, :model, :ref, :input, :output, :cacheRead, :cacheCreate, :limitHit)
                        """)
                .param("source", source).param("stage", stage).param("model", model).param("ref", ref)
                .param("input", input).param("output", output).param("cacheRead", cacheRead)
                .param("cacheCreate", cacheCreate).param("limitHit", Rows.bit(limitHit))
                .update();
    }

    /** since 이후 호출 전부(오래된 순). 7일치라도 수백 건이라 Java 에서 집계한다. at 은 OffsetDateTime, limit_hit 은 Boolean. */
    public List<Map<String, Object>> since(OffsetDateTime since) {
        return reader.sql("""
                        SELECT at, source, stage, model, input_tokens, output_tokens, cache_read, cache_create, limit_hit
                        FROM claude_usage WHERE at >= :since ORDER BY at
                        """)
                .param("since", Dates.format(since))
                .query((rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("at", Dates.parse(rs.getString("at")));
                    m.put("source", rs.getString("source"));
                    m.put("stage", rs.getString("stage"));
                    m.put("model", rs.getString("model"));
                    m.put("input_tokens", rs.getLong("input_tokens"));
                    m.put("output_tokens", rs.getLong("output_tokens"));
                    m.put("cache_read", rs.getLong("cache_read"));
                    m.put("cache_create", rs.getLong("cache_create"));
                    m.put("limit_hit", rs.getInt("limit_hit") != 0);
                    return m;
                }).list();
    }
}
