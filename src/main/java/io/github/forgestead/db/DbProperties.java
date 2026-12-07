package io.github.forgestead.db;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code db.*} 설정. path: SQLite 파일(상대 경로는 실행 디렉터리 기준 — OI-75 가정), synchronous: NORMAL(기본) | FULL.
 */
@ConfigurationProperties(prefix = "db")
public record DbProperties(@DefaultValue("forgestead.db") String path, @DefaultValue("NORMAL") String synchronous) {
}
