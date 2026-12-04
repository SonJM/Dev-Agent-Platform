package io.github.forgestead.spike;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** ⓒ 메인 앱 platform/ChildEnv.clean 과 같은 방식: 자식 프로세스 환경에서 앱 비밀 변수를 지운다. */
public final class ChildEnv {

    public static final List<String> SECRET_KEYS = List.of("SPIKE_SECRET_TOKEN");

    private ChildEnv() {
    }

    public static ProcessBuilder clean(ProcessBuilder pb) {
        SECRET_KEYS.forEach(k -> pb.environment().remove(k));
        return pb;
    }

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    public static String run(List<String> cmd) throws IOException, InterruptedException {
        Process p = clean(new ProcessBuilder(cmd).redirectErrorStream(true)).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!p.waitFor(20, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IOException("child timeout: " + cmd.get(0));
        }
        return out;
    }
}
