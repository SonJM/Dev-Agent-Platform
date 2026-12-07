package io.github.forgestead.boot;

import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spring 기동 전 준비(설치 직후 설정 없이도 뜨게 하는 부분). 작업 디렉터리(홈)는 현재 디렉터리다.
 * <ol>
 *   <li>{@code .env} 가 없으면 주석 달린 틀을 만들어 둔다(값은 비어 있음 — 사용자가 채운다).</li>
 *   <li>메신저 어댑터의 기본값은 {@code none}(application.yml) — 화면·에이전트·질의는 메신저 없이 동작한다.</li>
 *   <li>DB 파일 위치를 정한다: {@code DB_PATH}(없으면 실행 디렉터리의 {@code forgestead.db} — OI-75 가정). 상위 디렉터리가 없으면 만든다.
 *       파일 열기와 스키마 적용은 Spring 의 {@code db/SqliteDatabase} 가 한다.</li>
 *   <li>옛 PostgreSQL 설정({@code DB_URL} 등)이 있으면 무시하고 경고만 남긴다.</li>
 * </ol>
 * 우선순위는 OS 환경변수 → {@code .env}. 여기서 정한 값은 시스템 속성이라 application.yml 보다 앞선다.
 */
public final class Bootstrap {

    /** 3.0.0 은 PostgreSQL 을 쓰지 않는다 — 설정돼 있어도 무시하는 옛 키(값은 읽지도, 기록하지도 않는다). */
    static final List<String> IGNORED_PG_KEYS = List.of("DB_URL", "DB_USERNAME", "DB_PASSWORD", "DB_EMBEDDED_PORT");

    /** 기본 DB 파일 이름(OI-75 가정, 최종 위치·이름은 패키징 단계에서 정한다). */
    static final String DEFAULT_DB_FILE = "forgestead.db";

    private static volatile List<String> ignoredPgKeys = List.of();

    private Bootstrap() {
    }

    /** DB 방식 표시값(설치 점검·상태 화면용). 3.0.0 부터 항상 sqlite. */
    public static String dbMode() {
        return "sqlite";
    }

    /** 무시된 옛 PostgreSQL 설정 키 이름들(값 없음). 설치 점검의 경고에 쓴다. */
    public static List<String> ignoredPgKeys() {
        return ignoredPgKeys;
    }

    public static void prepare() {
        Path home = Path.of("").toAbsolutePath();
        Path envFile = home.resolve(".env");
        if (!Files.exists(envFile)) {
            writeTemplate(envFile);
        }
        Map<String, String> env = readEnv(envFile);
        String legacyWarning = LegacyEnvKeys.warning(LegacyEnvKeys.find(env, System.getenv()));
        if (legacyWarning != null) {
            say("WARN " + legacyWarning);
        }

        ignoredPgKeys = findIgnoredPgKeys(env);
        if (!ignoredPgKeys.isEmpty()) {
            say("WARN 3.0.0 은 PostgreSQL 을 쓰지 않습니다. 설정된 " + String.join("·", ignoredPgKeys)
                    + " 는 무시합니다 — 옛 설정은 구성 묶음으로 옮기세요.");
        }
        Path dbFile = resolveDbFile(home, val(env, "DB_PATH"));
        System.setProperty("db.path", dbFile.toString());
        say("DB 파일: " + dbFile.getFileName());
    }

    /** DB_PATH(상대 경로는 홈 기준)를 절대 경로로. 비면 홈의 forgestead.db. 상위 디렉터리가 없으면 만든다. */
    static Path resolveDbFile(Path home, String configured) {
        Path file = blank(configured) ? home.resolve(DEFAULT_DB_FILE) : home.resolve(configured.strip()).normalize();
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
        } catch (IOException e) {
            say("DB 디렉터리를 만들지 못했습니다: " + e.getMessage());
        }
        return file;
    }

    private static List<String> findIgnoredPgKeys(Map<String, String> env) {
        List<String> found = new ArrayList<>();
        for (String k : IGNORED_PG_KEYS) {
            if (!blank(val(env, k))) {
                found.add(k);
            }
        }
        return List.copyOf(found);
    }

    // ---------------------------------------------------------------- .env

    /** {@code KEY=VALUE} 줄만 읽는다(따옴표·뒤따르는 {@code  # 주석} 제거). 파일이 없으면 빈 맵. */
    public static Map<String, String> readEnv(Path file) {
        Map<String, String> m = new LinkedHashMap<>();
        if (!Files.isRegularFile(file)) {
            return m;
        }
        try {
            for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String line = raw.strip();
                int eq = line.indexOf('=');
                if (line.isEmpty() || line.startsWith("#") || eq <= 0) {
                    continue;
                }
                String v = line.substring(eq + 1).strip();
                int c = v.indexOf(" #");
                if (c >= 0) {
                    v = v.substring(0, c).strip();
                }
                if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("'") && v.endsWith("'"))) {
                    v = v.substring(1, v.length() - 1);
                }
                m.put(line.substring(0, eq).strip(), v);
            }
        } catch (IOException e) {
            say(".env 를 읽지 못했습니다: " + e.getMessage());
        }
        return m;
    }

    static String val(Map<String, String> env, String key) {
        String v = System.getenv(key);
        return blank(v) ? env.get(key) : v;
    }

    private static void writeTemplate(Path envFile) {
        try (InputStream in = new ClassPathResource("dist/env.template").getInputStream()) {
            Files.write(envFile, in.readAllBytes());
            say("설정 파일 틀을 만들었습니다: " + envFile);
        } catch (IOException e) {
            say("설정 파일 틀을 만들지 못했습니다: " + e.getMessage());
        }
    }

    static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    static void say(String msg) {
        System.out.println("[boot] " + msg);
    }
}
