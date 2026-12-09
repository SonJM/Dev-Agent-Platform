package io.github.forgestead.config;

import io.github.forgestead.messenger.MessengerPort;
import io.github.forgestead.messenger.none.NoMessengerAdapter;
import io.github.forgestead.messenger.telegram.TelegramMessengerAdapter;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** T-058 TC-053 ①~④: 어댑터를 설정값으로 고르는 선택 로직(Spring 컨텍스트 없이). ⑤ 는 ContextSmoke*Test. */
class AdapterSelectionTest {

    private static final TelegramProperties NO_TOKEN = new TelegramProperties("", "", null);

    @Test
    void messengerNone_returnsNoMessengerAdapter_TC053() {
        MessengerPort p = AdapterSelection.messenger("none", NO_TOKEN);
        assertInstanceOf(NoMessengerAdapter.class, p);
        assertEquals("none", p.provider());
    }

    @Test
    void messengerTelegram_returnsTelegramAdapter_TC053() {
        MessengerPort p = AdapterSelection.messenger("telegram", NO_TOKEN);
        assertInstanceOf(TelegramMessengerAdapter.class, p);
        assertEquals("telegram", p.provider());
    }

    /** 2.x 의 조건부 빈은 대소문자를 무시하고 앞뒤 공백은 환경 변수 처리에서 남을 수 있다. */
    @Test
    void valuesIgnoreCaseAndSurroundingSpaces_TC053() {
        assertInstanceOf(TelegramMessengerAdapter.class, AdapterSelection.messenger("Telegram", NO_TOKEN));
        assertInstanceOf(NoMessengerAdapter.class, AdapterSelection.messenger("NONE", NO_TOKEN));
        assertInstanceOf(NoMessengerAdapter.class, AdapterSelection.messenger(" none ", NO_TOKEN));
        Map<String, Supplier<String>> agents = Map.of(AdapterSelection.CODING_AGENT_CLAUDE_CLI, () -> "made");
        assertEquals("made", AdapterSelection.select(AdapterSelection.KEY_CODING_AGENT, "Claude-CLI", agents));
    }

    @Test
    void unknownMessenger_failsWithKeyAndAllowedValues_TC053() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> AdapterSelection.messenger("slack", NO_TOKEN));
        assertTrue(e.getMessage().contains("platform.messenger"), e.getMessage());
        assertTrue(e.getMessage().contains("none | telegram"), e.getMessage());
        assertTrue(e.getMessage().contains("slack"), e.getMessage());
    }

    @Test
    void blankMessenger_fails_TC053() {
        assertThrows(IllegalStateException.class, () -> AdapterSelection.messenger("", NO_TOKEN));
        assertThrows(IllegalStateException.class, () -> AdapterSelection.messenger(null, NO_TOKEN));
    }

    @Test
    void unknownCodingAgent_failsWithKeyAndAllowedValues_TC053() {
        Map<String, Supplier<String>> agents = Map.of(AdapterSelection.CODING_AGENT_CLAUDE_CLI, () -> "made");
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> AdapterSelection.select(AdapterSelection.KEY_CODING_AGENT, "gpt", agents));
        assertTrue(e.getMessage().contains("platform.coding-agent"), e.getMessage());
        assertTrue(e.getMessage().contains("claude-cli"), e.getMessage());
    }

    @Test
    void longInvalidValueIsTruncatedInMessage_TC053() {
        String longValue = "x".repeat(500);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> AdapterSelection.messenger(longValue, NO_TOKEN));
        assertFalse(e.getMessage().contains("x".repeat(AdapterSelection.MAX_ECHO + 1)), e.getMessage());
        assertTrue(e.getMessage().contains("x".repeat(AdapterSelection.MAX_ECHO)), e.getMessage());
    }

    /**
     * 선택되지 않은 Telegram 은 만들어지지 않는다 — 부모 위임을 끊은 새 ClassLoader 에서 none 을 고르고,
     * 그 로더가 TelegramHttpApi(정적 감시 스레드를 가진 클래스)를 읽지도 않았음을 확인한다.
     */
    @Test
    void notSelectedTelegram_doesNotLoadTelegramHttpApi_TC053() throws Exception {
        URL[] urls = Stream.of(System.getProperty("java.class.path").split(java.io.File.pathSeparator))
                .map(s -> {
                    try {
                        return Paths.get(s).toUri().toURL();
                    } catch (java.net.MalformedURLException e) {
                        throw new IllegalStateException(e);
                    }
                }).toArray(URL[]::new);
        try (ProbeLoader loader = new ProbeLoader(urls)) {
            Class<?> selection = loader.loadClass(AdapterSelection.class.getName());
            assertFalse(selection == AdapterSelection.class, "새 로더가 클래스를 직접 읽어야 한다");
            Method m = null;
            for (Method c : selection.getDeclaredMethods()) {
                if (c.getName().equals("messenger")) {
                    m = c;
                }
            }
            assertNotNull(m);
            m.setAccessible(true);
            Object port = m.invoke(null, "none", null);
            assertEquals("io.github.forgestead.messenger.none.NoMessengerAdapter", port.getClass().getName());
            assertFalse(loader.isLoaded("io.github.forgestead.messenger.telegram.TelegramHttpApi"));
        }
    }

    @Test
    void sourceHasNoConditionalOnProperty_TC053() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            String hits = files.filter(f -> f.toString().endsWith(".java"))
                    .filter(f -> contains(f, "@ConditionalOnProperty"))
                    .map(Path::toString).collect(Collectors.joining(", "));
            assertEquals("", hits);
        }
    }

    private static boolean contains(Path f, String s) {
        try {
            return Files.readString(f).contains(s);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 플랫폼 로더만 부모로 두어 앱 클래스를 부모에서 빌리지 않고, 읽힌 클래스를 조회할 수 있게 한다. */
    private static final class ProbeLoader extends URLClassLoader {
        ProbeLoader(URL[] urls) {
            super(urls, ClassLoader.getPlatformClassLoader());
        }

        boolean isLoaded(String name) {
            return findLoadedClass(name) != null;
        }
    }
}
