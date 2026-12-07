package io.github.forgestead.admin;

import io.github.forgestead.db.Dates;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** bot_setting 저장소. 쓰기는 writer, 읽기는 reader(03 §7.5). */
@Repository
public class SettingMapper {

    private final JdbcClient writer;
    private final JdbcClient reader;

    public SettingMapper(@Qualifier("writer") JdbcClient writer, @Qualifier("reader") JdbcClient reader) {
        this.writer = writer;
        this.reader = reader;
    }

    public String get(String key) {
        return reader.sql("SELECT value FROM bot_setting WHERE key = :key")
                .param("key", key).query(String.class).optional().orElse(null);
    }

    public void upsert(String key, String value) {
        writer.sql("INSERT INTO bot_setting (key, value, updated_at) VALUES (:key, :value, " + Dates.NOW_SQL + ") "
                        + "ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = " + Dates.NOW_SQL)
                .param("key", key).param("value", value).update();
    }
}
