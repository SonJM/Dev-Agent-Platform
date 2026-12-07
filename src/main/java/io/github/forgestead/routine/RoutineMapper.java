package io.github.forgestead.routine;

import io.github.forgestead.db.Dates;
import io.github.forgestead.db.Rows;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;

/** routine 저장소. 쓰기는 writer, 조회는 reader. */
@Repository
public class RoutineMapper {

    private final JdbcClient writer;
    private final JdbcClient reader;

    public RoutineMapper(@Qualifier("writer") JdbcClient writer, @Qualifier("reader") JdbcClient reader) {
        this.writer = writer;
        this.reader = reader;
    }

    public List<Routine> findAll() {
        return reader.sql("SELECT * FROM routine ORDER BY id").query(Rows.of(Routine.class)).list();
    }

    public Routine find(long id) {
        return reader.sql("SELECT * FROM routine WHERE id = :id").param("id", id)
                .query(Rows.of(Routine.class)).optional().orElse(null);
    }

    /** 삽입하고 생성된 id 를 r 에 채운다(INSERT … RETURNING id). 반환 1. */
    public int insert(Routine r) {
        Long id = writer.sql("""
                        INSERT INTO routine (name, question, projects, model, effort, verify, days, run_at, notify, enabled)
                        VALUES (:name, :question, :projects, :model, :effort, :verify, :days, :runAt, :notify, :enabled)
                        RETURNING id
                        """)
                .param("name", r.getName()).param("question", r.getQuestion()).param("projects", r.getProjects())
                .param("model", r.getModel()).param("effort", r.getEffort()).param("verify", Rows.bit(r.getVerify()))
                .param("days", r.getDays()).param("runAt", r.getRunAt()).param("notify", Rows.bit(r.isNotify()))
                .param("enabled", Rows.bit(r.isEnabled()))
                .query(Long.class).single();
        r.setId(id);
        return 1;
    }

    /** 내용 수정 — updated_at 을 갱신해 "수정 직후 지난 시각이 바로 실행되는" 일을 막는다. */
    public int update(Routine r) {
        return writer.sql("""
                        UPDATE routine SET name = :name, question = :question, projects = :projects, model = :model, effort = :effort,
                            verify = :verify, days = :days, run_at = :runAt, notify = :notify, enabled = :enabled, updated_at = %s
                        WHERE id = :id
                        """.formatted(Dates.NOW_SQL))
                .param("name", r.getName()).param("question", r.getQuestion()).param("projects", r.getProjects())
                .param("model", r.getModel()).param("effort", r.getEffort()).param("verify", Rows.bit(r.getVerify()))
                .param("days", r.getDays()).param("runAt", r.getRunAt()).param("notify", Rows.bit(r.isNotify()))
                .param("enabled", Rows.bit(r.isEnabled())).param("id", r.getId())
                .update();
    }

    public int markRun(long id, Long jobId) {
        return writer.sql("UPDATE routine SET last_run_at = " + Dates.NOW_SQL + ", last_job_id = :jobId WHERE id = :id")
                .param("jobId", jobId).param("id", id).update();
    }

    public int delete(long id) {
        return writer.sql("DELETE FROM routine WHERE id = :id").param("id", id).update();
    }
}
