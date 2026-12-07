package spike.sqlite;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/** Date storage rule: ISO-8601 UTC text, always 3 fractional digits (fixed width, so text order = time order). */
public final class Dates {

    /** SQL expression that replaces PostgreSQL now() (same format as {@link #format}). */
    public static final String NOW_SQL = "strftime('%Y-%m-%dT%H:%M:%fZ', 'now')";

    private static final DateTimeFormatter FIXED_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private Dates() {
    }

    /** Never use Instant.toString() for storage: it drops zero fractions ("...:00Z"), which breaks text ordering. */
    public static String format(Instant instant) {
        return FIXED_MILLIS.format(instant);
    }

    public static String format(OffsetDateTime time) {
        return format(time.toInstant());
    }

    public static OffsetDateTime parse(String text) {
        return text == null ? null : Instant.parse(text).atOffset(ZoneOffset.UTC);
    }
}
