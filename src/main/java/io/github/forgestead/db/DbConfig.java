package io.github.forgestead.db;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.nio.file.Path;

/**
 * DB 빈 구성(03 §7.5). {@link SqliteDatabase} 하나가 writer 를 열고 스키마를 적용한 뒤 reader 를 연다 —
 * 모든 저장소가 여기서 나온 {@code writer}/{@code reader} JdbcClient 에 의존하므로, 종료 때는 저장소·서비스가 먼저 내려간 뒤
 * 이 빈이 WAL 체크포인트 후 닫힌다. (DataSource 빈을 따로 노출하지 않는다 — 자동 구성은 DevAgentApplication 에서 제외)
 */
@Configuration
public class DbConfig {

    @Bean
    SqliteDatabase sqliteDatabase(DbProperties props) {
        return SqliteDatabase.open(Path.of(props.path()), props.synchronous());
    }

    @Bean
    @Qualifier("writer")
    JdbcClient writerClient(SqliteDatabase db) {
        return db.writer();
    }

    @Bean
    @Qualifier("reader")
    JdbcClient readerClient(SqliteDatabase db) {
        return db.reader();
    }
}
