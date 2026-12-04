package io.github.forgestead.spike;

import java.time.Instant;
import java.util.List;

/** ⓖ Jackson record 직렬화·역직렬화 시험용. */
public record SampleDto(String name, int count, List<String> tags, Instant at, Nested nested) {

    public record Nested(boolean flag, double ratio) {
    }
}
