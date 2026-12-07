package io.github.forgestead.boot;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BootstrapTest {

    @Test
    void readEnvHandlesCommentsQuotesAndBlanks(@TempDir Path dir) throws Exception {
        Path f = dir.resolve(".env");
        Files.writeString(f, String.join("\n",
                "# 주석", "", "ISSUE_URL=http://git.example  # 뒤 주석", "QUOTED=\"a b\"", "EMPTY=", "  SPACED = v ", "# OFF=1", "no-equals"),
                StandardCharsets.UTF_8);
        Map<String, String> m = Bootstrap.readEnv(f);
        assertEquals("http://git.example", m.get("ISSUE_URL"));
        assertEquals("a b", m.get("QUOTED"));
        assertEquals("", m.get("EMPTY"));
        assertEquals("v", m.get("SPACED"));
        assertFalse(m.containsKey("OFF"));
        assertTrue(Bootstrap.readEnv(dir.resolve("missing")).isEmpty());
    }

    @Test
    void envTemplateHasNoValuesForSecrets() {
        Map<String, String> m = Bootstrap.readEnv(Path.of("src", "main", "resources", "dist", "env.template"));
        for (String k : List.of("GITHUB_TOKEN", "ISSUE_PROJECTS")) {
            assertEquals("", m.getOrDefault(k, ""), k + " 에 값이 들어 있다");
        }
        assertEquals("false", m.get("ISSUE_ENABLED"));
    }
}
