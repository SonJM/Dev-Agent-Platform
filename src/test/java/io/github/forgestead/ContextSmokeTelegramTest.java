package io.github.forgestead;

import io.github.forgestead.agent.CodingAgent;
import io.github.forgestead.agent.claude.ClaudeCliAgent;
import io.github.forgestead.messenger.MessengerPort;
import io.github.forgestead.messenger.telegram.TelegramMessengerAdapter;
import io.github.forgestead.platform.PortHealth;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * T-058 TC-053 ⑤: {@link ContextSmokeTest} 와 같은 격리에서 메신저만 {@code telegram}(토큰·대화 id 없음)으로 띄운다.
 * 토큰이 없으면 어댑터가 외부 호출을 하지 않으므로 컨텍스트 기동이 막히지 않는다(실제 토큰은 어디서도 읽지 않는다).
 */
@ExtendWith(ContextSmokeTelegramTest.TmpCleanup.class)
@SpringBootTest(properties = {
        "platform.messenger=telegram",
        "telegram.bot-token=",
        "telegram.chat-id=",
        "issue.enabled=false",
        "research.enabled=false",
        "maintain.enabled=false",
        "platform.ops.notify-on-startup=false",
        "springdotenv.enabled=false",
        "logging.file.name="
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ContextSmokeTelegramTest {

    private static final Path TMP = createTmp();

    private static Path createTmp() {
        try {
            return Files.createTempDirectory("forgestead-smoke-tg-");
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

    @Test
    void contextLoadsWithTelegramAndNoToken_TC053() {
        assertInstanceOf(TelegramMessengerAdapter.class, messenger);
        assertInstanceOf(ClaudeCliAgent.class, agent);
        assertEquals("telegram", messenger.provider());
        assertEquals(PortHealth.DOWN, messenger.health().status());
    }

    /** 컨텍스트(SQLite)가 닫힌 뒤에 임시 디렉터리를 지운다(ContextSmokeTest 와 같은 이유). */
    static class TmpCleanup implements AfterAllCallback {
        @Override
        public void afterAll(ExtensionContext ctx) throws IOException {
            if (!Files.exists(TMP)) {
                return;
            }
            Files.walkFileTree(TMP, new SimpleFileVisitor<>() {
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
}
