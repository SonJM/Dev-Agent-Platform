package io.github.forgestead.admin;

import io.github.forgestead.agent.CodingAgent;
import io.github.forgestead.issue.IssueAgentService;
import io.github.forgestead.issue.IssueEvent;
import io.github.forgestead.issue.IssueEventBus;
import io.github.forgestead.issue.IssueSession;
import io.github.forgestead.llm.UsageService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * TC-044 ②: Boot 4(Jackson 3)로 올린 뒤에도 화면이 받는 JSON 이 3.3.5(Jackson 2) 때와 글자 그대로 같은지 고정한다.
 * 매퍼는 실제 앱이 쓰는 구성이다 — Boot 의 {@code JacksonAutoConfiguration} 에 실제 application.yml 을 올려 만든 것
 * (그래서 {@code spring.jackson.use-jackson2-defaults} 줄이 빠지면 이 시험이 깨진다).
 * 기대값은 {@code src/test/resources/json-baseline/} 의 파일이고, HEAD(4aa7985, Boot 3.3.5 · Jackson 2.17.2 ·
 * Jackson2ObjectMapperBuilder 로 Boot 3 와 같은 설정)로 같은 입력을 직렬화해 만든 것이다.
 */
class JsonResponseShapeTest {

    private static final OffsetDateTime T_KST = OffsetDateTime.parse("2026-12-09T10:11:12.5+09:00");
    private static final OffsetDateTime T_UTC = OffsetDateTime.parse("2026-12-09T01:02:03Z");

    private static void withMapper(String extraProperty, Consumer<JsonMapper> body) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class));
        if (extraProperty != null) {
            runner = runner.withPropertyValues(extraProperty);
        }
        runner.run(ctx -> body.accept(ctx.getBean(JsonMapper.class)));
    }

    private static void withMapper(Consumer<JsonMapper> body) {
        withMapper(null, body);
    }

    private static String baseline(String name) {
        try (InputStream in = JsonResponseShapeTest.class.getResourceAsStream("/json-baseline/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(name, e);
        }
    }

    private static IssueEvent event(long id, String kind, String message, String detail, OffsetDateTime at) {
        IssueEvent e = new IssueEvent(3, kind, message, detail);
        e.setId(id);
        e.setCreatedAt(at);
        return e;
    }

    private static IssueEvent event1() {
        return event(7, "STATE", "상태: 분석 → 설계 확인", "본문 \"인용\"\n두 번째 줄", T_KST);
    }

    private static IssueEvent event2() {
        return event(8, "INFO", "본문 없음", null, null);
    }

    private static IssueSession session() {
        IssueSession s = new IssueSession();
        s.setId(3);
        s.setProjectPath("octo/shop");
        s.setIssueNumber(12);
        s.setIssueTitle("결제 \"오류\" 수정");
        s.setIssueUrl("https://github.com/octo/shop/issues/12");
        s.setDefaultBranch("main");
        s.setState("DESIGN_WAIT");
        s.setClaudeSessionId("c0ffee00-0000-4000-8000-000000000001");
        s.setBranchName("fix/12");
        s.setDesignText("설계안\n두 번째 줄");
        s.setFeedbackRounds(1);
        s.setWorkType("fix");
        s.setBaseBranch("main");
        s.setVerifyRounds(2);
        s.setCreatedAt(T_KST);
        s.setUpdatedAt(T_UTC);
        return s;
    }

    @Test
    void tc044_issueEventPojoMatchesJackson2Output() {
        withMapper(json -> {
            assertEquals(baseline("issue-event.json"), json.writeValueAsString(event1()));
            assertEquals(baseline("issue-event-null-fields.json"), json.writeValueAsString(event2()));
            assertEquals(baseline("agent-event-list.json"), json.writeValueAsString(List.of(event1(), event2())));
        });
    }

    @Test
    void tc044_agentMonitorSessionDetailMatchesJackson2Output() {
        IssueAgentService agent = mock(IssueAgentService.class);
        when(agent.session(3L)).thenReturn(session());
        when(agent.events(3L, 0L, 1000)).thenReturn(List.of(event1(), event2()));
        when(agent.isBusy()).thenReturn(false);
        when(agent.runningInfo()).thenReturn(Map.of(3L,
                new CodingAgent.RunInfo("opus", "high", CodingAgent.Stage.FIX, 1765242672000L)));
        AgentMonitorController controller = new AgentMonitorController(agent, mock(IssueEventBus.class), mock(UsageService.class));

        withMapper(json -> assertEquals(baseline("agent-session-detail.json"),
                json.writeValueAsString(controller.session(3, 0, 1000))));
    }

    @Test
    void tc044_agentMonitorUnknownSessionMatchesJackson2Output() {
        IssueAgentService agent = mock(IssueAgentService.class);
        when(agent.isBusy()).thenReturn(true);
        when(agent.runningInfo()).thenReturn(Map.of());
        AgentMonitorController controller = new AgentMonitorController(agent, mock(IssueEventBus.class), mock(UsageService.class));

        withMapper(json -> assertEquals(baseline("agent-session-detail-empty.json"),
                json.writeValueAsString(controller.session(99, 0, 1000))));
    }

    @Test
    void tc044_withoutJackson2DefaultsTheOutputDiffers() {
        // 음성 대조: 속성을 끄면 Jackson 3 기본값(알파벳 정렬)으로 바뀐다 — 이 시험들이 기본값 고정을 실제로 본다는 증거.
        withMapper("spring.jackson.use-jackson2-defaults=false",
                json -> assertNotEquals(baseline("issue-event.json"), json.writeValueAsString(event1())));
    }
}
