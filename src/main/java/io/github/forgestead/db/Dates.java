package io.github.forgestead.db;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * 날짜 저장 규칙(03 §7.2): ISO-8601 UTC 문자열, 항상 소수 3자리 고정 폭(문자열 순서 = 시간 순서).
 * DB 에 넣는 날짜 문자열은 반드시 이 클래스로만 만든다.
 */
public final class Dates {

    /** PostgreSQL 의 현재 시각 함수를 대신하는 SQL 식(format 과 같은 형식). */
    public static final String NOW_SQL = "strftime('%Y-%m-%dT%H:%M:%fZ', 'now')";

    private static final DateTimeFormatter FIXED_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private Dates() {
    }

    /** Instant.toString() 으로 저장 문자열을 만들지 말 것: 0 밀리초를 생략("...:00Z")해 정렬이 깨진다. */
    public static String format(Instant instant) {
        return FIXED_MILLIS.format(instant);
    }

    public static String format(OffsetDateTime time) {
        return time == null ? null : format(time.toInstant());
    }

    public static OffsetDateTime parse(String text) {
        return text == null ? null : Instant.parse(text).atOffset(ZoneOffset.UTC);
    }
}
