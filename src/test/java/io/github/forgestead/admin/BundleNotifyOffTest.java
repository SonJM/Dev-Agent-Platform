package io.github.forgestead.admin;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.github.forgestead.config.IssueProperties;
import io.github.forgestead.issue.IssueProjects;
import io.github.forgestead.mcp.McpConfigService;
import io.github.forgestead.routine.RoutineService;
import io.github.forgestead.skill.SkillService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** TC-041 ①~⑥: 구성 묶음의 메신저 알림 끄기 목록(messengerNotifyOff) 내보내기·가져오기. 메모리 저장소 SettingService 사용. */
class BundleNotifyOffTest {

    private static final String KEY = "messenger_notify_off";
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    private final Map<String, String> store = new HashMap<>();
    private SettingService settings;
    private BundleController controller;

    @BeforeEach
    void setUp() {
        SettingMapper mapper = mock(SettingMapper.class);
        when(mapper.get(anyString())).thenAnswer(i -> store.get(i.<String>getArgument(0)));
        doAnswer(i -> store.put(i.<String>getArgument(0), i.<String>getArgument(1))).when(mapper).upsert(anyString(), anyString());
        settings = new SettingService(mapper, mock(IssueProperties.class));
        SkillService skills = mock(SkillService.class);
        when(skills.list()).thenReturn(List.of());
        McpConfigService mcp = mock(McpConfigService.class);
        when(mcp.customServers()).thenReturn(List.of());
        RoutineService routines = mock(RoutineService.class);
        when(routines.list()).thenReturn(List.of());
        controller = new BundleController(skills, mcp, routines, settings, mock(IssueProjects.class));
    }

    @SuppressWarnings("unchecked")
    private Object exported() {
        Map<String, Object> body = controller.export().getBody();
        return ((Map<String, Object>) body.get("settings")).get("messengerNotifyOff");
    }

    private Map<String, Object> importSettings(String settingsJson) throws Exception {
        JsonNode b = JSON.readTree("{\"format\":\"dev-agent-bundle\",\"settings\":" + settingsJson + "}");
        return controller.importBundle(b);
    }

    private Set<String> off() {
        return settings.getMessengerNotifyOff();
    }

    @Test
    void tc041_1_exportKeepsOnlyCurrentKinds() {
        store.put(KEY, "summary,issue");

        assertEquals(List.of("issue"), exported());
    }

    @Test
    void tc041_1_exportIsSorted() {
        store.put(KEY, "system,issue");

        assertEquals(List.of("issue", "system"), exported());
    }

    @Test
    void tc041_2_exportEmptyArrayWhenNothingOff() {
        assertEquals(List.of(), exported());
    }

    @Test
    void tc041_3_importWithoutFieldKeepsCurrent() throws Exception {
        store.put(KEY, "issue");

        Map<String, Object> out = importSettings("{\"subagents\":true}");

        assertEquals(Set.of("issue"), off());
        assertEquals(List.of(), out.get("errors"));
        assertFalse(out.get("result").toString().contains("알림 끄기 목록"));
    }

    @Test
    void tc041_4_importArrayReplacesList() throws Exception {
        store.put(KEY, "issue");

        Map<String, Object> out = importSettings("{\"messengerNotifyOff\":[\"research\"]}");

        assertEquals(Set.of("research"), off());
        assertTrue(out.get("result").toString().contains("· 알림 끄기 목록"), out.toString());
    }

    @Test
    void tc041_4_importEmptyArrayTurnsAllOn() throws Exception {
        store.put(KEY, "issue,system");

        importSettings("{\"messengerNotifyOff\":[]}");

        assertEquals(Set.of(), off());
    }

    @Test
    void tc041_5_importDropsUnknownKindsWithoutError() throws Exception {
        Map<String, Object> out = importSettings("{\"messengerNotifyOff\":[\"research\",\"mention\",\"오타\"]}");

        assertEquals(Set.of("research"), off());
        assertEquals(List.of(), out.get("errors"));
        assertEquals(true, out.get("ok"));
    }

    @Test
    void tc041_6_nonArrayValuesRejectOnlyThisItem() throws Exception {
        for (String bad : List.of("\"issue\"", "7", "{\"a\":1}")) {
            store.put(KEY, "system");

            Map<String, Object> out = importSettings("{\"subagents\":false,\"messengerNotifyOff\":" + bad + "}");

            assertEquals(Set.of("system"), off(), bad);
            assertEquals(1, ((List<?>) out.get("errors")).size(), bad);
            assertTrue(out.get("result").toString().contains("(거부 1건)"), out.toString());
            assertFalse(settings.getAgentSubagents(), bad);
        }
    }
}
