package io.github.forgestead;

import io.github.forgestead.admin.SettingService;
import io.github.forgestead.agent.CodingAgent;
import io.github.forgestead.messenger.MessengerPort;
import io.github.forgestead.messenger.none.NoMessengerAdapter;
import io.github.forgestead.ops.Doctor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * T-056 TC-051: Spring 컨텍스트가 뜨는지(빈 배선) 확인하는 기동 스모크. 단위 시험은 생성자 둘·순환 의존 같은 배선 오류를 못 잡는다.
 * 격리: 임시 디렉터리의 SQLite 와 작업 디렉터리, 메신저 none, 이슈·질의·플랫폼 관리·시작 알림 꺼짐(enabled 플래그라 외부 호출 0),
 * springdotenv 꺼짐(저장소 루트 .env 를 읽지 않음), 앱 로그 파일 꺼짐(logs/ 에 쓰지 않음).
 * Bootstrap.prepare() 는 부르지 않는다(.env 틀을 만들기 때문). 시험 뒤 컨텍스트를 닫고 임시 디렉터리를 지운다.
 */
@ExtendWith(ContextSmokeTest.TmpCleanup.class)
@SpringBootTest(properties = {
        "platform.messenger=none",
        "issue.enabled=false",
        "research.enabled=false",
        "maintain.enabled=false",
        "platform.ops.notify-on-startup=false",
        "springdotenv.enabled=false",
        "logging.file.name="
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ContextSmokeTest {

    private static final Path TMP = createTmp();

    private static Path createTmp() {
        try {
            return Files.createTempDirectory("forgestead-smoke-");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry r) {
        r.add("db.path", () -> TMP.resolve("smoke.db").toString());
        r.add("issue.work-dir", () -> TMP.resolve("work").toString());
    }

    @Autowired MessengerPort messenger;
    @Autowired CodingAgent agent;
    @Autowired Doctor doctor;
    @Autowired SettingService settings;
    @Autowired ConfigurableEnvironment env;
    @Autowired org.springframework.context.ApplicationContext ctx;

    @Test
    void contextLoadsWithCoreBeans_TC051() {
        assertInstanceOf(NoMessengerAdapter.class, messenger);
        assertInstanceOf(io.github.forgestead.agent.claude.ClaudeCliAgent.class, agent);
        assertNotNull(agent);
        assertNotNull(doctor);
        assertNotNull(settings);
    }

    /** TC-053 ③: 포트 빈은 하나(none)이고 선택되지 않은 Telegram 어댑터 빈은 없다. */
    @Test
    void onePortBeanAndNoUnselectedTelegramBean_TC053() {
        assertEquals(1, ctx.getBeansOfType(MessengerPort.class).size());
        assertEquals("none", messenger.provider());
        assertEquals(0, ctx.getBeansOfType(io.github.forgestead.messenger.telegram.TelegramMessengerAdapter.class).size());
    }

    @Test
    void dotenvPropertySourceIsNotLoaded_TC051() {
        boolean dotenv = StreamSupport.stream(env.getPropertySources().spliterator(), false)
                .map(PropertySource::getName)
                .anyMatch(n -> n.toLowerCase().contains("dotenv"));
        assertFalse(dotenv, "springdotenv 가 꺼져 있어야 저장소 루트 .env 가 시험에 섞이지 않는다");
    }

    /**
     * 컨텍스트(SQLite 연결)가 닫힌 뒤에 지운다 — 열린 파일은 Windows 에서 삭제되지 않는다.
     * 컨텍스트는 SpringExtension 의 afterAll(@DirtiesContext 처리)에서 닫히고, after 콜백은 등록 역순이므로
     * 이 확장을 @SpringBootTest 보다 먼저 선언해 가장 마지막에 돌게 한다.
     */
    static class TmpCleanup implements AfterAllCallback {
        @Override
        public void afterAll(ExtensionContext ctx) throws IOException {
            deleteRecursively(TMP);
        }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                Files.delete(f);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException {
                Files.delete(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
