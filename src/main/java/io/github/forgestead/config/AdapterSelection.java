package io.github.forgestead.config;

import io.github.forgestead.admin.SettingService;
import io.github.forgestead.agent.CodingAgent;
import io.github.forgestead.agent.claude.ClaudeCliAgent;
import io.github.forgestead.llm.UsageService;
import io.github.forgestead.mcp.McpConfigService;
import io.github.forgestead.messenger.MessengerPort;
import io.github.forgestead.messenger.none.NoMessengerAdapter;
import io.github.forgestead.messenger.telegram.TelegramMessengerAdapter;
import io.github.forgestead.skill.SkillService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 어댑터를 실행 때 설정값으로 고르는 선택 빈(02 D-16). 조건부 빈 어노테이션은 native(AOT)에서 빌드 때 굳으므로 쓰지 않는다.
 * 어댑터는 컴포넌트가 아니라 여기서 <b>선택된 것만</b> 직접 만든다 — 선택되지 않은 어댑터는 만들어지지 않아
 * 외부 호출·스레드(Telegram 감시 스레드 등)·스케줄이 전혀 없다. 코어는 포트({@link MessengerPort}·{@link CodingAgent})만 주입받는다.
 * 값은 앞뒤 공백을 떼고 대소문자를 무시한다(2.x 의 조건부 빈과 같다). 모르는 값이면 키 이름과 허용 값을 담아 기동을 멈춘다.
 * 새 어댑터는 아래 후보 맵에 항목 하나를 추가한다(허용 값 목록과 생성이 한 곳이라 어긋나지 않는다).
 * 어댑터는 생명주기 어노테이션({@code @PostConstruct}·{@code @Scheduled}·{@code @Value} 등)을 쓰지 않는다(AOT·직접 생성).
 */
@Configuration(proxyBeanMethods = false)
public class AdapterSelection {

    static final String KEY_MESSENGER = "platform.messenger";
    static final String KEY_CODING_AGENT = "platform.coding-agent";
    static final String CODING_AGENT_CLAUDE_CLI = "claude-cli";
    /** 오류 메시지에 싣는 입력 값의 최대 길이(긴 값·제어 문자가 로그를 어지럽히지 않게). */
    static final int MAX_ECHO = 40;

    @Bean
    MessengerPort messengerPort(@Value("${platform.messenger:none}") String kind, TelegramProperties telegram) {
        return messenger(kind, telegram);
    }

    @Bean
    CodingAgent codingAgent(@Value("${platform.coding-agent:claude-cli}") String kind, ClaudeProperties claude, IssueProperties props,
                            McpConfigService mcp, SettingService settings, UsageService usage, SkillService skills,
                            @Value("${server.port:8777}") int adminPort) {
        return select(KEY_CODING_AGENT, kind, Map.of(
                CODING_AGENT_CLAUDE_CLI, () -> new ClaudeCliAgent(claude, props, mcp, settings, usage, skills, adminPort)));
    }

    static MessengerPort messenger(String kind, TelegramProperties telegram) {
        return select(KEY_MESSENGER, kind, Map.of(
                NoMessengerAdapter.PROVIDER, NoMessengerAdapter::new,
                TelegramMessengerAdapter.PROVIDER, () -> new TelegramMessengerAdapter(telegram)));
    }

    /** 값(공백 제거·소문자)에 맞는 후보 하나만 만든다. 후보 맵의 키는 소문자여야 한다. */
    static <T> T select(String key, String kind, Map<String, Supplier<T>> candidates) {
        String k = kind == null ? "" : kind.strip().toLowerCase(Locale.ROOT);
        Supplier<T> factory = candidates.get(k);
        if (factory == null) {
            throw unknown(key, kind, candidates);
        }
        return factory.get();
    }

    private static IllegalStateException unknown(String key, String value, Map<String, ?> candidates) {
        String shown = value == null ? "" : value.strip();
        if (shown.length() > MAX_ECHO) {
            shown = shown.substring(0, MAX_ECHO) + "...";
        }
        String allowed = String.join(" | ", candidates.keySet().stream().sorted().toList());
        return new IllegalStateException(key + " 값 '" + shown + "' 을(를) 알 수 없다. 허용 값: " + allowed);
    }
}
