package io.github.forgestead.admin;

import io.github.forgestead.config.IssueProperties;
import io.github.forgestead.issue.IssueProjects;
import io.github.forgestead.mcp.McpConfigService;
import io.github.forgestead.mcp.McpServer;
import io.github.forgestead.routine.Routine;
import io.github.forgestead.routine.RoutineService;
import io.github.forgestead.skill.AgentSkill;
import io.github.forgestead.skill.SkillService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T-051 R-1: 묶음 가져오기가 Jackson 3 의 기본값 없는 JsonNode 접근자(컨테이너·누락 노드에 예외)를 타지 않고
 * 3.3.5(Jackson 2 {@code asText()}/{@code asBoolean()}) 와 같은 결과를 내는지. 기대값은 Jackson 2.21.2 로 같은 입력을 직접 돌려 확인한 값.
 */
class BundleImportJackson2SemanticsTest {

    private static final JsonMapper JSON = io.github.forgestead.config.JsonDefaults.mapper();

    private final Map<String, String> store = new HashMap<>();
    private SettingService settings;
    private SkillService skills;
    private McpConfigService mcp;
    private RoutineService routines;
    private BundleController controller;

    @BeforeEach
    void setUp() {
        SettingMapper mapper = mock(SettingMapper.class);
        when(mapper.get(anyString())).thenAnswer(i -> store.get(i.<String>getArgument(0)));
        doAnswer(i -> store.put(i.<String>getArgument(0), i.<String>getArgument(1))).when(mapper).upsert(anyString(), anyString());
        settings = new SettingService(mapper, mock(IssueProperties.class));
        skills = mock(SkillService.class);
        mcp = mock(McpConfigService.class);
        routines = mock(RoutineService.class);
        when(routines.list()).thenReturn(List.of());
        controller = new BundleController(skills, mcp, routines, settings, mock(IssueProjects.class));
    }

    private Map<String, Object> importJson(String body) {
        JsonNode b = JSON.readTree(body);
        return controller.importBundle(b);
    }

    @Test
    void tc044_r1_mcpArgsAsArrayOrObjectDoNotThrowAndBecomeEmptyText() {
        Map<String, Object> out = importJson("{\"format\":\"dev-agent-bundle\",\"mcpServers\":["
                + "{\"name\":\"a\",\"type\":\"stdio\",\"command\":\"npx\",\"args\":[\"-y\",\"pkg\"],\"enabled\":true},"
                + "{\"name\":\"b\",\"type\":\"stdio\",\"command\":\"npx\",\"args\":{\"x\":1}}]}");

        ArgumentCaptor<McpServer> cap = ArgumentCaptor.forClass(McpServer.class);
        verify(mcp, org.mockito.Mockito.times(2)).saveCustom(cap.capture());
        assertEquals("", cap.getAllValues().get(0).getArgs());   // Jackson 2: ArrayNode.asText() == ""
        assertEquals("", cap.getAllValues().get(1).getArgs());   // ObjectNode 도 ""
        assertEquals("npx", cap.getAllValues().get(0).getCommand());
        assertTrue(cap.getAllValues().get(0).isEnabled());
        assertTrue(cap.getAllValues().get(1).isEnabled());       // enabled 누락 → 기본 true
        assertEquals(true, out.get("ok"));
    }

    @Test
    void tc044_r1_mcpArgsAsStringIsKeptAndNumberBecomesItsText() {
        importJson("{\"format\":\"dev-agent-bundle\",\"mcpServers\":["
                + "{\"name\":\"a\",\"args\":\"-y pkg\"},{\"name\":\"b\",\"args\":5},{\"name\":\"c\",\"args\":null}]}");

        ArgumentCaptor<McpServer> cap = ArgumentCaptor.forClass(McpServer.class);
        verify(mcp, org.mockito.Mockito.times(3)).saveCustom(cap.capture());
        assertEquals("-y pkg", cap.getAllValues().get(0).getArgs());
        assertEquals("5", cap.getAllValues().get(1).getArgs());
        assertNull(cap.getAllValues().get(2).getArgs());          // JSON null → null (text() 규칙 그대로)
    }

    @Test
    void tc044_r1_formatAsObjectIsRejectedWithoutException() {
        Map<String, Object> out = importJson("{\"format\":{}}");

        assertEquals(false, out.get("ok"));
        assertTrue(((String) out.get("result")).contains("구성 묶음 파일이 아닙니다"));
        Map<String, Object> missing = importJson("{}");
        assertEquals(false, missing.get("ok"));
        Map<String, Object> arr = importJson("{\"format\":[\"dev-agent-bundle\"]}");
        assertEquals(false, arr.get("ok"));
    }

    @Test
    void tc044_r1_settingsFlagsFollowJackson2AsBoolean() {
        // 값 → Jackson 2 asBoolean() (기본 false). 기본 상태가 true 라 false 가 적용되는지(= 값이 읽혔는지)로 본다.
        Map<String, Boolean> expected = new java.util.LinkedHashMap<>();
        expected.put("\"true\"", true);
        expected.put("\" true \"", true);
        expected.put("\"false\"", false);
        expected.put("\"yes\"", false);
        expected.put("\"True\"", false);
        expected.put("5", true);
        expected.put("0", false);
        expected.put("1.5", false);
        expected.put("true", true);
        expected.put("false", false);
        expected.put("{}", false);
        expected.put("[]", false);
        expected.put("[true]", false);

        expected.forEach((json, want) -> {
            store.clear();
            Map<String, Object> out = importJson("{\"format\":\"dev-agent-bundle\",\"settings\":{\"subagents\":" + json + ",\"teams\":" + json + "}}");
            assertEquals(want, settings.getAgentSubagents(), "subagents=" + json);
            assertEquals(want, settings.getAgentTeams(), "teams=" + json);
            assertEquals(true, out.get("ok"), "ok for " + json);
        });
    }

    @Test
    void tc044_r1_routineVerifyFollowsJackson2AsBoolean() {
        importJson("{\"format\":\"dev-agent-bundle\",\"routines\":["
                + "{\"name\":\"s\",\"verify\":\"true\"},{\"name\":\"n\",\"verify\":5},{\"name\":\"o\",\"verify\":{}},"
                + "{\"name\":\"z\",\"verify\":null},{\"name\":\"m\"},{\"name\":\"y\",\"verify\":\"yes\",\"notify\":\"true\",\"enabled\":[]}]}");

        ArgumentCaptor<Routine> cap = ArgumentCaptor.forClass(Routine.class);
        verify(routines, org.mockito.Mockito.times(6)).save(cap.capture());
        List<Routine> r = cap.getAllValues();
        assertEquals(Boolean.TRUE, r.get(0).getVerify());    // "true"
        assertEquals(Boolean.TRUE, r.get(1).getVerify());    // 5
        assertEquals(Boolean.FALSE, r.get(2).getVerify());   // {} (Jackson 2 asBoolean() == false)
        assertNull(r.get(3).getVerify());                    // JSON null → 지정 안 함
        assertNull(r.get(4).getVerify());                    // 누락
        assertEquals(Boolean.FALSE, r.get(5).getVerify());   // "yes"
        assertTrue(r.get(5).isNotify());                     // "true"
        assertTrue(r.get(5).isEnabled());                    // [] → 기본값 true
        assertFalse(r.get(4).isNotify());
    }

    @Test
    void tc044_r1_skillAndRoutineTextFieldsAcceptContainersAsEmptyText() {
        importJson("{\"format\":\"dev-agent-bundle\",\"skills\":[{\"name\":\"k\",\"description\":[1],\"body\":{\"a\":1},\"stages\":\"fix\"}]}");

        ArgumentCaptor<AgentSkill> cap = ArgumentCaptor.forClass(AgentSkill.class);
        verify(skills).save(cap.capture());
        assertEquals("", cap.getValue().getDescription());
        assertEquals("", cap.getValue().getBody());
        assertEquals("fix", cap.getValue().getStages());
    }
}
