package io.github.forgestead.admin;

import tools.jackson.databind.JsonNode;
import io.github.forgestead.issue.IssueProjects;
import io.github.forgestead.mcp.McpConfigService;
import io.github.forgestead.messenger.MessengerService;
import io.github.forgestead.mcp.McpServer;
import io.github.forgestead.research.ResearchService;
import io.github.forgestead.routine.Routine;
import io.github.forgestead.routine.RoutineService;
import io.github.forgestead.skill.AgentSkill;
import io.github.forgestead.skill.SkillService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 구성 묶음(번들) 내보내기·가져오기: 스킬 · 사용자 정의 MCP 서버 · 루틴 · 에이전트 설정(모델·서브/팀 에이전트) · 대상 프로젝트를 JSON 한 파일로.
 * 다른 PC 에 같은 구성을 옮기거나 팀에 공유할 때 쓴다. <b>비밀값은 들어가지 않는다</b> — MCP 서버의 인증 헤더는 저장 단계에서 이미
 * {@code ${ENV}} 자리표시자만 허용되고, 계정·토큰(.env)은 번들 대상이 아니다. 가져오기는 같은 이름을 덮어쓰고 없는 것은 그대로 둔다(삭제 없음).
 */
@RestController
public class BundleController {

    static final String FORMAT = "dev-agent-bundle";

    private final SkillService skills;
    private final McpConfigService mcp;
    private final RoutineService routines;
    private final SettingService settings;
    private final IssueProjects issueProjects;

    public BundleController(SkillService skills, McpConfigService mcp, RoutineService routines, SettingService settings,
                            IssueProjects issueProjects) {
        this.skills = skills;
        this.mcp = mcp;
        this.routines = routines;
        this.settings = settings;
        this.issueProjects = issueProjects;
    }

    @GetMapping("/api/bundle/export")
    public ResponseEntity<Map<String, Object>> export() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("format", FORMAT);
        out.put("version", 1);
        out.put("exportedAt", OffsetDateTime.now().toString());

        List<Map<String, Object>> sk = new ArrayList<>();
        for (AgentSkill s : skills.list()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", s.getName());
            m.put("description", s.getDescription());
            m.put("body", s.getBody());
            m.put("stages", String.join(",", s.stageList()));
            m.put("enabled", s.isEnabled());
            sk.add(m);
        }
        out.put("skills", sk);

        List<Map<String, Object>> servers = new ArrayList<>();
        for (McpServer s : mcp.customServers()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", s.getName());
            m.put("type", s.getType());
            m.put("url", s.getUrl());
            m.put("command", s.getCommand());
            m.put("args", s.getArgs());
            m.put("headers", s.getHeaders());
            m.put("tools", s.getTools());
            m.put("description", s.getDescription());
            m.put("enabled", s.isEnabled());
            servers.add(m);
        }
        out.put("mcpServers", servers);

        List<Map<String, Object>> rs = new ArrayList<>();
        for (Routine r : routines.list()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", r.getName());
            m.put("question", r.getQuestion());
            m.put("projects", r.getProjects());
            m.put("model", r.getModel());
            m.put("effort", r.getEffort());
            m.put("verify", r.getVerify());
            m.put("days", r.getDays());
            m.put("runAt", r.getRunAt());
            m.put("notify", r.isNotify());
            m.put("enabled", r.isEnabled());
            rs.add(m);
        }
        out.put("routines", rs);

        SettingService.AgentModels am = settings.getAgentModels();
        Map<String, Object> st = new LinkedHashMap<>();
        st.put("designModel", am.designModel());
        st.put("designEffort", am.designEffort());
        st.put("devModel", am.devModel());
        st.put("devEffort", am.devEffort());
        st.put("verifyModel", am.verifyModel());
        st.put("verifyEffort", am.verifyEffort());
        st.put("subagents", settings.getAgentSubagents());
        st.put("teams", settings.getAgentTeams());
        st.put("projects", settings.getIssueProjects());
        st.put("messengerNotifyOff", currentNotifyOff());
        out.put("settings", st);

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"dev-agent-bundle-" + LocalDate.now() + ".json\"")
                .body(out);
    }

    /** 번들 적용. 항목별로 검증해 들어간 것과 거부된 것을 알려 준다(하나가 실패해도 나머지는 적용). */
    @PostMapping("/api/bundle/import")
    public Map<String, Object> importBundle(@RequestBody JsonNode b) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (b == null || !FORMAT.equals(b.path("format").asString(""))) {
            out.put("ok", false);
            out.put("result", "Dev Agent 구성 묶음 파일이 아닙니다(format 이 " + FORMAT + " 여야 합니다).");
            return out;
        }
        List<String> errors = new ArrayList<>();
        int nSkill = 0;
        for (JsonNode n : b.path("skills")) {
            AgentSkill s = new AgentSkill();
            s.setName(text(n, "name"));
            s.setDescription(text(n, "description"));
            s.setBody(text(n, "body"));
            s.setStages(text(n, "stages"));
            s.setEnabled(bool(n.path("enabled"), true));
            try {
                skills.save(s);
                nSkill++;
            } catch (RuntimeException e) {
                errors.add("스킬 " + s.getName() + ": " + e.getMessage());
            }
        }
        int nMcp = 0;
        for (JsonNode n : b.path("mcpServers")) {
            McpServer s = new McpServer();
            s.setName(text(n, "name"));
            s.setType(text(n, "type"));
            s.setUrl(text(n, "url"));
            s.setCommand(text(n, "command"));
            s.setArgs(text(n, "args"));
            s.setHeaders(text(n, "headers"));
            s.setTools(text(n, "tools"));
            s.setDescription(text(n, "description"));
            s.setEnabled(bool(n.path("enabled"), true));
            try {
                mcp.saveCustom(s);        // 비밀값이 든 헤더는 여기 검증에서 거부된다
                nMcp++;
            } catch (RuntimeException e) {
                errors.add("MCP 서버 " + s.getName() + ": " + e.getMessage());
            }
        }
        int nRoutine = 0;
        List<Routine> existing = routines.list();
        for (JsonNode n : b.path("routines")) {
            Routine r = new Routine();
            r.setName(text(n, "name"));
            r.setQuestion(text(n, "question"));
            r.setProjects(text(n, "projects"));
            r.setModel(text(n, "model"));
            r.setEffort(text(n, "effort"));
            r.setVerify(n.hasNonNull("verify") ? bool(n.get("verify"), false) : null);
            r.setDays(text(n, "days"));
            r.setRunAt(text(n, "runAt"));
            r.setNotify(bool(n.path("notify"), false));
            r.setEnabled(bool(n.path("enabled"), true));
            existing.stream().filter(e -> e.getName().equals(r.getName())).findFirst().ifPresent(e -> r.setId(e.getId()));
            try {
                routines.save(r);
                nRoutine++;
            } catch (RuntimeException e) {
                errors.add("루틴 " + r.getName() + ": " + e.getMessage());
            }
        }
        boolean settingsApplied = false;
        String projectsNote = null;
        JsonNode st = b.path("settings");
        if (st.isObject()) {
            try {
                projectsNote = applySettings(st);
                settingsApplied = true;
            } catch (RuntimeException e) {
                errors.add("설정: " + e.getMessage());
            }
        }
        boolean notifyApplied = st.isObject() && applyNotifyOff(st, errors);
        out.put("ok", errors.isEmpty());
        out.put("result", "가져오기 완료 — 스킬 " + nSkill + " · MCP 서버 " + nMcp + " · 루틴 " + nRoutine
                + (settingsApplied ? " · 에이전트 설정" : "") + (notifyApplied ? " · 알림 끄기 목록" : "") + (errors.isEmpty() ? "" : " (거부 " + errors.size() + "건)")
                + (projectsNote == null ? "" : " · " + projectsNote));
        out.put("errors", errors);
        return out;
    }

    /** 저장된 끄기 목록 중 현재 알림 유형에 있는 것만, 정렬해서. */
    private List<String> currentNotifyOff() {
        Set<String> sorted = new TreeSet<>(settings.getMessengerNotifyOff());
        sorted.retainAll(MessengerService.NOTICES.keySet());
        return new ArrayList<>(sorted);
    }

    /**
     * 메신저 알림 끄기 목록. 항목이 없으면 그대로 두고(false), 배열이면 현재 유형만 남겨 통째로 바꾸며(true),
     * 배열이 아니면 이 항목만 거부한다(false). 모르는 유형은 조용히 버린다.
     */
    private boolean applyNotifyOff(JsonNode st, List<String> errors) {
        if (!st.has("messengerNotifyOff")) {
            return false;
        }
        JsonNode v = st.get("messengerNotifyOff");
        if (!v.isArray()) {
            errors.add("설정 messengerNotifyOff: 문자열 배열이어야 합니다");
            return false;
        }
        List<String> kinds = new ArrayList<>();
        for (JsonNode k : v) {
            kinds.add(k.asString("").strip());
        }
        settings.setMessengerNotifyOff(kinds, MessengerService.NOTICES.keySet());
        return true;
    }

    /** 설정을 적용하고, 대상 프로젝트를 합쳤으면 그 결과 한 줄(없으면 null)을 돌려준다. */
    private String applySettings(JsonNode st) {
        SettingService.AgentModels cur = settings.getAgentModels();
        SettingService.AgentModels next = new SettingService.AgentModels(
                model(st, "designModel", cur.designModel()), effort(st, "designEffort", cur.designEffort()),
                model(st, "devModel", cur.devModel()), effort(st, "devEffort", cur.devEffort()),
                model(st, "verifyModel", cur.verifyModel()), effort(st, "verifyEffort", cur.verifyEffort()));
        settings.setAgentModels(next);
        if (st.hasNonNull("subagents")) {
            settings.setAgentSubagents(bool(st.get("subagents"), false));
        }
        if (st.hasNonNull("teams")) {
            settings.setAgentTeams(bool(st.get("teams"), false));
        }
        // 대상 프로젝트는 합친다(이 PC 에만 있는 프로젝트를 지우지 않는다). 새 대상은 일괄 저장과 같은 규칙(IssueProjects)으로 확인한다.
        if (st.path("projects").isArray()) {
            List<String> incoming = new ArrayList<>();
            for (JsonNode p : st.path("projects")) {
                incoming.add(p.asString("").strip());
            }
            return issueProjects.mergeProjects(incoming);
        }
        return null;
    }

    private static String model(JsonNode st, String key, String cur) {
        String v = st.path(key).asString("").strip().toLowerCase();
        if (v.isEmpty()) {
            return cur;
        }
        if (!ResearchService.MODELS.contains(v)) {
            throw new IllegalArgumentException("모델 값이 올바르지 않습니다: " + v);
        }
        return v;
    }

    private static String effort(JsonNode st, String key, String cur) {
        String v = st.path(key).asString("").strip().toLowerCase();
        if (v.isEmpty()) {
            return cur;
        }
        if (!ResearchService.EFFORTS.contains(v)) {
            throw new IllegalArgumentException("노력 값이 올바르지 않습니다: " + v);
        }
        return v;
    }

    /**
     * Jackson 2 {@code asBoolean(dflt)} 의미: 불리언은 값, 문자열은 앞뒤 공백을 뺀 "true"/"false"(그 외 기본값),
     * 정수는 0 이 아니면 true, 그 밖(실수·배열·객체·null·누락)은 기본값. Jackson 3 의 기본값 없는 접근자는
     * 이런 입력에 예외를 던지므로 쓰지 않는다.
     */
    static boolean bool(JsonNode v, boolean dflt) {
        if (v == null) {
            return dflt;
        }
        if (v.isBoolean()) {
            return v.booleanValue();
        }
        if (v.isString()) {
            String s = v.stringValue().strip();
            return "true".equals(s) ? true : "false".equals(s) ? false : dflt;
        }
        if (v.isIntegralNumber()) {
            return v.bigIntegerValue().signum() != 0;
        }
        return dflt;
    }

    /** 값 노드면 그 문자열, 누락·배열·객체면 "" (Jackson 2 {@code asText()} 와 같음), JSON null 이면 null. */
    private static String text(JsonNode n, String key) {
        JsonNode v = n.get(key);
        return v == null || v.isNull() ? null : v.asString("");
    }
}
