package io.github.forgestead.ops;

import io.github.forgestead.admin.SettingService;
import io.github.forgestead.agent.CodingAgent;
import io.github.forgestead.boot.Bootstrap;
import io.github.forgestead.boot.LegacyEnvKeys;
import io.github.forgestead.config.GitHubProperties;
import io.github.forgestead.config.IssueProperties;
import io.github.forgestead.issue.GitHubClient;
import io.github.forgestead.messenger.MessengerService;
import io.github.forgestead.platform.ChildEnv;
import io.github.forgestead.platform.Os;
import io.github.forgestead.platform.PortHealth;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 설치 점검: 이 호스트에서 플랫폼이 제대로 돌 준비가 됐는지 항목별로 확인한다(플랫폼 탭 "설치 점검" 카드, 새 PC 에 설치했을 때의 길잡이).
 * 각 항목은 ok / warn(동작하지만 일부 기능 제한) / fail(핵심 기능 불가) / off(끔) 와 고치는 방법 한 줄을 낸다.
 * 외부 프로세스·네트워크를 부르므로 결과를 60초 캐시한다. LLM 토큰은 쓰지 않는다. 비밀값은 싣지 않는다.
 */
@Service
public class Doctor {

    private static final long TTL_MS = 60_000;

    private final JdbcClient jdbc;
    private final CodingAgent agent;
    private final MessengerService messenger;
    private final IssueProperties issueProps;
    private final GitHubProperties github;
    private final GitHubClient githubClient;
    private final SettingService settings;
    private final Environment env;

    private volatile List<Map<String, Object>> cache;
    private volatile long cachedAt;

    public Doctor(@Qualifier("reader") JdbcClient jdbc, CodingAgent agent, MessengerService messenger, IssueProperties issueProps, GitHubProperties github,
                  GitHubClient githubClient, SettingService settings, Environment env) {
        this.jdbc = jdbc;
        this.agent = agent;
        this.messenger = messenger;
        this.issueProps = issueProps;
        this.github = github;
        this.githubClient = githubClient;
        this.settings = settings;
        this.env = env;
    }

    public List<Map<String, Object>> checks(boolean refresh) {
        List<Map<String, Object>> c = cache;
        if (!refresh && c != null && System.currentTimeMillis() - cachedAt < TTL_MS) {
            return c;
        }
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(runtime());
        out.add(database());
        out.add(codingAgent());
        out.add(claudeLogin());
        out.add(tool("git", "Git", List.of("git", "--version"), "fail", (Os.isWindows() ? "저장소 clone·worktree·푸시에 필요합니다. Git 을 설치하세요." : "저장소 clone·worktree·푸시에 필요합니다. 패키지 관리자로 git 을 설치하세요(예: apt install git).")));
        out.add(messengerCheck());
        out.add(githubCheck());
        out.add(legacyEnv());
        out.add(bindAddress());
        out.add(workDir());
        out.add(tool("node", "Node.js", List.of("node", "--version"), "warn", "JS 문법 검사(node --check)와 npx 기반 MCP 서버에 필요합니다. 없으면 그 검사만 생략됩니다."));
        if (Os.isWindows()) {
            out.add(gitBash());
        }
        cache = out;
        cachedAt = System.currentTimeMillis();
        return out;
    }

    /** 요약: 가장 나쁜 상태(fail &gt; warn &gt; ok)와 개수. */
    public Map<String, Object> summary(List<Map<String, Object>> checks) {
        long fail = checks.stream().filter(c -> "fail".equals(c.get("status"))).count();
        long warn = checks.stream().filter(c -> "warn".equals(c.get("status"))).count();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", fail > 0 ? "fail" : warn > 0 ? "warn" : "ok");
        m.put("fail", fail);
        m.put("warn", warn);
        m.put("total", checks.size());
        return m;
    }

    // ---------------------------------------------------------------- 항목

    private Map<String, Object> runtime() {
        return check("runtime", "실행 환경", "ok",
                Os.name() + " · Java " + Runtime.version().feature() + " · 홈 " + Path.of("").toAbsolutePath(), null);
    }

    private Map<String, Object> database() {
        try {
            String v = jdbc.sql("select sqlite_version()").query(String.class).single();
            String where = Bootstrap.dbMode() + " " + v + " · 파일 " + dbFileName();
            if (!Bootstrap.ignoredPgKeys().isEmpty()) {
                return check("db", "데이터베이스", "warn", where + " — 3.0.0 은 PostgreSQL 을 쓰지 않습니다("
                        + String.join("·", Bootstrap.ignoredPgKeys()) + " 무시)",
                        "3.0.0 은 PostgreSQL 을 쓰지 않습니다 — 옛 설정(DB_URL 등)은 .env 에서 지우고 구성 묶음으로 옮기세요.");
            }
            return check("db", "데이터베이스", "ok", where, null);
        } catch (RuntimeException e) {
            return check("db", "데이터베이스", "fail", "SQLite 열기 실패: " + rootMessage(e), "DB_PATH 위치에 쓰기 권한이 있는지 확인하세요.");
        }
    }

    private static String dbFileName() {
        String p = System.getProperty("db.path");
        return p == null ? "forgestead.db" : Path.of(p).getFileName().toString();
    }

    private Map<String, Object> codingAgent() {
        PortHealth.TestResult r = agent.selfTest();
        return check("agent", "코딩 에이전트(" + agent.provider() + ")", r.ok() ? "ok" : "fail", r.message(),
                r.ok() ? null : "Claude Code 를 설치하세요(npm i -g @anthropic-ai/claude-code 또는 공식 설치 프로그램). 위치가 특이하면 .env 의 CLAUDE_EXE_COMMAND 에 실행 파일 경로를 적습니다.");
    }

    private Map<String, Object> claudeLogin() {
        Path cred = Path.of(System.getProperty("user.home", ""), ".claude", ".credentials.json");
        if (Files.isRegularFile(cred)) {
            return check("login", "Claude 로그인", "ok", "로그인 정보 있음(~/.claude)", null);
        }
        if (!Os.isWindows()) {
            boolean mac = "macOS".equals(Os.name());
            return check("login", "Claude 로그인", "warn", mac ? "로그인 파일이 없습니다(macOS 는 키체인에 저장되므로 정상일 수 있음)"
                            : "로그인 파일이 없습니다(" + cred + ")",
                    mac ? "터미널에서 claude 를 한 번 실행해 로그인돼 있는지 확인하세요. 구독 사용률 게이지는 추정치로 표시됩니다."
                            : "이 앱을 실행하는 계정으로 터미널에서 claude 를 실행해 로그인하세요(서비스로 띄우면 그 계정의 홈을 봅니다). 구독 사용률 게이지는 추정치로 표시됩니다.");
        }
        return check("login", "Claude 로그인", "fail", "로그인 정보가 없습니다", "터미널에서 claude 를 실행해 로그인하세요(구독 계정).");
    }

    private Map<String, Object> messengerCheck() {
        return messengerCheck(messenger.health());
    }

    /** 어댑터가 details 에 {@code fix} 를 주면 그 문구가 고치는 방법이다(어댑터 클래스를 참조하지 않고 포트 details 만 본다). */
    static Map<String, Object> messengerCheck(PortHealth h) {
        if ("none".equals(h.provider())) {
            return check("messenger", "메신저", "warn", "연결 안 함 — 화면에서만 확인·알림",
                    ".env 의 PLATFORM_MESSENGER=telegram 과 TELEGRAM_BOT_TOKEN·TELEGRAM_CHAT_ID 를 넣고 재시작하면 이슈·질문 명령과 자기방 알림을 쓸 수 있습니다.");
        }
        String st = PortHealth.OK.equals(h.status()) ? "ok" : PortHealth.DOWN.equals(h.status()) ? "fail" : "warn";
        Object fix = h.details().get("fix");
        String hint = "ok".equals(st) ? null
                : fix instanceof String s && !s.isBlank() ? s : "메신저 계정·주소 설정과 네트워크를 확인하세요.";
        return check("messenger", "메신저(" + h.provider() + ")", st, h.summary(), hint);
    }

    private Map<String, Object> githubCheck() {
        return GitHubCheck.run(issueProps, github, githubClient, settings.getIssueProjects(), java.time.Instant.now());
    }

    /** 작업 디렉터리가 CLAUDE.md 를 가진 디렉터리 아래면 에이전트 세션이 그 지침을 읽어 들인다(토큰 낭비·규칙 혼입). */
    private Map<String, Object> workDir() {
        Path dir = Path.of(blank(issueProps.workDir()) ? "work" : issueProps.workDir()).toAbsolutePath().normalize();
        for (Path p = dir.getParent(); p != null; p = p.getParent()) {
            if (Files.isRegularFile(p.resolve("CLAUDE.md"))) {
                return check("workdir", "작업 디렉터리", "warn", dir + " — 상위(" + p + ")에 CLAUDE.md 가 있습니다",
                        "ISSUE_WORK_DIR 을 다른 프로젝트 밖의 경로로 옮기세요(에이전트 세션이 상위 CLAUDE.md 를 읽습니다).");
            }
        }
        return check("workdir", "작업 디렉터리", "ok", dir.toString(), null);
    }

    private Map<String, Object> gitBash() {
        for (String c : List.of("C:/Program Files/Git/bin/bash.exe", "C:/Program Files/Git/usr/bin/bash.exe",
                System.getProperty("user.home", "") + "/AppData/Local/Programs/Git/bin/bash.exe")) {
            if (Files.isRegularFile(Path.of(c))) {
                return check("bash", "Git Bash", "ok", c, null);
            }
        }
        return check("bash", "Git Bash", "warn", "찾지 못했습니다", "Claude Code 의 Bash 도구가 Git Bash 를 씁니다. Git for Windows 를 설치하세요.");
    }

    private Map<String, Object> tool(String key, String name, List<String> cmd, String missing, String hint) {
        String out = run(cmd);
        return out == null ? check(key, name, missing, "찾지 못했습니다", hint) : check(key, name, "ok", out, null);
    }

    // ---------------------------------------------------------------- 도우미

    /** 명령을 돌려 출력 첫 줄을 돌려준다. 실행 실패·시간 초과·오류 종료면 null. */
    static String run(List<String> cmd) {
        try {
            Process p = ChildEnv.clean(new ProcessBuilder(cmd)).redirectErrorStream(true).start();
            p.getOutputStream().close();
            if (!p.waitFor(10, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return null;
            }
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            if (p.exitValue() != 0 || out.isEmpty()) {
                return null;
            }
            return out.lines().findFirst().orElse("").strip();
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return null;
        }
    }

    private Map<String, Object> legacyEnv() {
        Map<String, String> envFile = Bootstrap.readEnv(Path.of("").toAbsolutePath().resolve(".env"));
        return legacyEnvCheck(LegacyEnvKeys.find(envFile, System.getenv()));
    }

    static Map<String, Object> legacyEnvCheck(List<String> keys) {
        if (keys.isEmpty()) {
            return check("legacyEnv", "옛 설정 키", "ok", "옛 GITLAB_* 키 없음", null);
        }
        return check("legacyEnv", "옛 설정 키", "warn", "읽히지 않는 옛 키: " + String.join(", ", keys), LegacyEnvKeys.hint(keys));
    }

    /** 실효 바인드 주소(.env 반영 뒤의 server.address). 값이 없으면 모든 주소에 열리는 것과 같다. */
    private Map<String, Object> bindAddress() {
        return bindCheck(env.getProperty("server.address"));
    }

    private static final Pattern IPV4 = Pattern.compile("[0-9]{1,3}([.][0-9]{1,3}){3}");
    private static final Pattern IPV6_CHARS = Pattern.compile("[0-9A-Fa-f:.]+");
    private static final int MAX_OCTET = 255;
    private static final int LOOPBACK_FIRST_OCTET = 127;
    private static final String BIND_NAME = "바인드 주소";
    private static final String BIND_HINT = ".env 의 SERVER_ADDRESS 를 지우거나 127.0.0.1 로 두세요. 원격 접속은 리버스 프록시·Tailscale 뒤에서 하세요.";

    /** 루프백이면 ok, 그 밖은 warn(일부러 연 경우를 막지 않는다). DNS 조회는 하지 않는다. */
    static Map<String, Object> bindCheck(String address) {
        if (isLoopback(address)) {
            return check("bind", BIND_NAME, "ok", "루프백 " + address.strip() + " 에만 열려 있음", null);
        }
        String shown = blank(address) ? "(비어 있음 — 모든 주소)" : address.strip();
        return check("bind", BIND_NAME, "warn", "루프백이 아닌 주소에 열려 있음: " + shown, BIND_HINT);
    }

    /** 127.0.0.0/8 · ::1 · localhost 만 true. 그 밖의 이름·잘못된 형식은 DNS 조회 없이 false. */
    static boolean isLoopback(String address) {
        if (blank(address)) {
            return false;
        }
        String a = address.strip();
        if (a.startsWith("[") && a.endsWith("]")) {
            a = a.substring(1, a.length() - 1);
        }
        if ("localhost".equalsIgnoreCase(a)) {
            return true;
        }
        if (IPV4.matcher(a).matches()) {
            return isLoopbackIpv4(a);
        }
        if (!a.contains(":") || !IPV6_CHARS.matcher(a).matches()) {
            return false;   // localhost 외의 이름, 영역 id(%) 같은 그 밖의 형식은 조회하지 않고 경고
        }
        try {
            // ':' 가 든 문자열은 JDK 가 이름 조회로 넘기지 않는다(형식이 틀리면 UnknownHostException)
            return InetAddress.getByName(a).isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }

    /** 옥텟마다 0~255 십진수(앞자리 0 불허)가 아니면 false — InetAddress 로 넘기지 않으므로 이름 조회로 빠질 길이 없다. */
    private static boolean isLoopbackIpv4(String a) {
        String[] octets = a.split("[.]");
        for (String o : octets) {
            if ((o.length() > 1 && o.charAt(0) == '0') || Integer.parseInt(o) > MAX_OCTET) {
                return false;
            }
        }
        return Integer.parseInt(octets[0]) == LOOPBACK_FIRST_OCTET;
    }

    static Map<String, Object> check(String key, String name, String status, String detail, String hint) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("name", name);
        m.put("status", status);
        m.put("detail", detail);
        if (hint != null) {
            m.put("hint", hint);
        }
        return m;
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        String m = t.getMessage();
        return m == null ? t.getClass().getSimpleName() : m.length() > 160 ? m.substring(0, 160) + "…" : m;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
