package io.github.forgestead.skill;

import io.github.forgestead.db.Dates;
import io.github.forgestead.db.Rows;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;

/** agent_skill 저장소. 쓰기는 writer, 조회는 reader. */
@Repository
public class AgentSkillMapper {

    private final JdbcClient writer;
    private final JdbcClient reader;

    public AgentSkillMapper(@Qualifier("writer") JdbcClient writer, @Qualifier("reader") JdbcClient reader) {
        this.writer = writer;
        this.reader = reader;
    }

    public List<AgentSkill> findAll() {
        return reader.sql("SELECT * FROM agent_skill ORDER BY name").query(Rows.of(AgentSkill.class)).list();
    }

    public int upsert(AgentSkill s) {
        return writer.sql("""
                        INSERT INTO agent_skill (name, description, body, stages, enabled)
                        VALUES (:name, :description, :body, :stages, :enabled)
                        ON CONFLICT (name) DO UPDATE SET description = EXCLUDED.description, body = EXCLUDED.body, stages = EXCLUDED.stages,
                            enabled = EXCLUDED.enabled, updated_at = %s
                        """.formatted(Dates.NOW_SQL))
                .param("name", s.getName()).param("description", s.getDescription()).param("body", s.getBody())
                .param("stages", s.getStages()).param("enabled", Rows.bit(s.isEnabled())).update();
    }

    /** 같은 이름이 없을 때만 넣는다(기본 스킬 심기용 — 사용자가 고친 스킬을 덮어쓰지 않는다). 이미 있으면 0. */
    public int insertIfAbsent(AgentSkill s) {
        return writer.sql("""
                        INSERT INTO agent_skill (name, description, body, stages, enabled)
                        VALUES (:name, :description, :body, :stages, :enabled)
                        ON CONFLICT (name) DO NOTHING
                        """)
                .param("name", s.getName()).param("description", s.getDescription()).param("body", s.getBody())
                .param("stages", s.getStages()).param("enabled", Rows.bit(s.isEnabled())).update();
    }

    public int delete(String name) {
        return writer.sql("DELETE FROM agent_skill WHERE name = :name").param("name", name).update();
    }
}
