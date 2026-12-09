package io.github.forgestead.issue;

import io.github.forgestead.config.JsonDefaults;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * TC-044 ②: SSE(IssueEventBus.broadcast)가 내보내는 이벤트 문자열이 3.3.5 때와 글자 그대로 같다.
 * 기대 파일은 HEAD(4aa7985)의 {@code new ObjectMapper().findAndRegisterModules()} 와 같은 toMap 로 만든 것.
 */
class IssueEventPayloadTest {

    private static String baseline(String name) throws IOException {
        try (InputStream in = IssueEventPayloadTest.class.getResourceAsStream("/json-baseline/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void tc044_sseEventPayloadMatchesJackson2Output() throws IOException {
        IssueEvent e1 = new IssueEvent(3, "STATE", "상태: 분석 → 설계 확인", "본문 \"인용\"\n두 번째 줄");
        e1.setId(7);
        e1.setCreatedAt(OffsetDateTime.parse("2026-12-09T10:11:12.5+09:00"));
        IssueEvent e2 = new IssueEvent(3, "INFO", "본문 없음", null);
        e2.setId(8);
        var json = JsonDefaults.mapper();

        assertEquals(baseline("sse-payload-7.json"), json.writeValueAsString(IssueEventBus.toMap(e1)));
        assertEquals(baseline("sse-payload-8.json"), json.writeValueAsString(IssueEventBus.toMap(e2)));
    }
}
