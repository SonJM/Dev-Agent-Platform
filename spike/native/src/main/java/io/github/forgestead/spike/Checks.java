package io.github.forgestead.spike;

import io.github.forgestead.spike.Adapters.CondAdapter;
import io.github.forgestead.spike.Adapters.RtAdapter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** ⓑ~ⓗ 시험 본체. 항목마다 예외(링크 오류 포함)를 FAIL 줄로 바꾼다. */
@Component
public class Checks {

    private static final ReentrantLock WRITE_LOCK = new ReentrantLock();
    private static final int THREADS = 8;
    private static final int ROWS_PER_THREAD = 500;

    private record Result(boolean ok, String detail) {
    }

    private interface Body {
        Result run() throws Exception;
    }

    private final AtomicReference<String> firstError = new AtomicReference<>("");
    private final Environment env;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final TickCounter ticks;
    private final ObjectProvider<CondAdapter> condAdapters;
    private final Collection<RtAdapter> rtAdapters;

    public Checks(Environment env, JdbcClient jdbc, JsonMapper json, TickCounter ticks,
                  ObjectProvider<CondAdapter> condAdapters, Collection<RtAdapter> rtAdapters) {
        this.env = env;
        this.jdbc = jdbc;
        this.json = json;
        this.ticks = ticks;
        this.condAdapters = condAdapters;
        this.rtAdapters = rtAdapters;
    }

    public List<String> runAll() {
        List<String> lines = new ArrayList<>();
        lines.add(check("b-sse", this::sse));
        lines.add(check("c-child-process", this::child));
        lines.add(check("d-sqlite-concurrent-write", () -> db(false)));
        lines.add(check("d-sqlite-single-writer-workaround", () -> db(true)));
        lines.add(check("e-conditional-at-build", this::conditional));
        lines.add(check("e-runtime-select", this::runtimeSelect));
        lines.add(check("f-dotenv", this::dotenv));
        lines.add(check("g-jackson-record", this::jackson));
        lines.add(check("h-scheduled", this::scheduled));
        return lines;
    }

    private String check(String name, Body body) {
        try {
            Result r = body.run();
            return "CHECK " + name + " " + (r.ok() ? "PASS" : "FAIL") + " " + r.detail();
        } catch (Throwable t) {
            String msg = String.valueOf(t.getMessage()).replace('\n', ' ');
            return "CHECK " + name + " FAIL " + t.getClass().getSimpleName() + ": " + msg;
        }
    }

    private Result sse() throws Exception {
        String port = env.getRequiredProperty("local.server.port");
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/events")).build();
        HttpResponse<Stream<String>> resp = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofLines());
        try (Stream<String> lines = resp.body()) {
            long n = lines.filter(l -> l.startsWith("data:")).limit(3).count();
            return new Result(n == 3, "events=" + n);
        }
    }

    private Result child() throws Exception {
        String key = ChildEnv.SECRET_KEYS.get(0);
        String version = ChildEnv.run(List.of("git", "--version")).trim();
        List<String> dumpCmd = ChildEnv.isWindows() ? List.of("cmd", "/c", "set") : List.of("env");
        String dump = ChildEnv.run(dumpCmd);
        boolean parentHasSecret = System.getenv(key) != null;
        boolean childHasSecret = dump.contains(key + "=");
        boolean ok = version.startsWith("git version") && parentHasSecret && !childHasSecret;
        return new Result(ok, version + " parentHasSecret=" + parentHasSecret + " childHasSecret=" + childHasSecret);
    }

    /** serialized=true 면 쓰기를 앱 안의 잠금 하나로 직렬화한다(우회책: 단일 writer). */
    private Result db(boolean serialized) throws Exception {
        jdbc.sql("drop table if exists t_spike").update();
        jdbc.sql("create table t_spike(id integer primary key autoincrement, th integer not null, seq integer not null)")
                .update();
        String mode = jdbc.sql("pragma journal_mode").query(String.class).single();
        int busyTimeout = jdbc.sql("pragma busy_timeout").query(Integer.class).single();
        AtomicInteger busy = new AtomicInteger();
        AtomicInteger otherErrors = new AtomicInteger();
        firstError.set("");
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        long start = System.nanoTime();
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) {
            int th = t;
            futures.add(pool.submit(() -> insertRows(th, busy, otherErrors, serialized)));
        }
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();
        long ms = (System.nanoTime() - start) / 1_000_000;
        int count = jdbc.sql("select count(*) from t_spike").query(Integer.class).single();
        boolean ok = count == THREADS * ROWS_PER_THREAD && busy.get() == 0 && otherErrors.get() == 0
                && "wal".equalsIgnoreCase(mode);
        return new Result(ok, "rows=" + count + " busy=" + busy + " otherErrors=" + otherErrors
                + " journal_mode=" + mode + " busy_timeout=" + busyTimeout + " elapsedMs=" + ms
                + (firstError.get().isEmpty() ? "" : " firstError=" + firstError.get()));
    }

    private void insertRows(int th, AtomicInteger busy, AtomicInteger otherErrors, boolean serialized) {
        for (int i = 0; i < ROWS_PER_THREAD; i++) {
            if (serialized) {
                WRITE_LOCK.lock();
            }
            try {
                jdbc.sql("insert into t_spike(th, seq) values (:th, :seq)").param("th", th).param("seq", i).update();
            } catch (Exception e) {
                String m = String.valueOf(e.getMessage());
                firstError.compareAndSet("", m.replace('\n', ' '));
                if (m.contains("BUSY") || m.contains("locked")) {
                    busy.incrementAndGet();
                } else {
                    otherErrors.incrementAndGet();
                }
            } finally {
                if (serialized) {
                    WRITE_LOCK.unlock();
                }
            }
        }
    }

    /** ⓔ 빌드 때 고정 여부(OI-60 ①): 실행 때 요청한 값과 실제 뜬 어댑터가 다르면 빌드 때 고정된 것. */
    private Result conditional() {
        List<CondAdapter> active = condAdapters.orderedStream().toList();
        String requested = env.getProperty("spike.cond", "(none)");
        String id = active.size() == 1 ? active.get(0).id() : "count=" + active.size();
        boolean fixed = !id.equalsIgnoreCase(requested);
        return new Result(active.size() == 1, "active=" + id + " requestedAtRuntime=" + requested
                + " fixedAtBuild=" + fixed);
    }

    /** ⓔ 02 D-16 구조: 둘 다 등록해 두고 실행 때 설정으로 고른다. */
    private Result runtimeSelect() {
        String want = env.getProperty("spike.adapter", "a");
        RtAdapter chosen = rtAdapters.stream().filter(a -> a.id().equalsIgnoreCase(want)).findFirst().orElse(null);
        String id = chosen == null ? "none" : chosen.id();
        return new Result(chosen != null, "selected=" + id + " requested=" + want + " registered=" + rtAdapters.size());
    }

    private Result dotenv() {
        String v = env.getProperty("SPIKE_DOTENV");
        return new Result("from-dotenv".equals(v), "SPIKE_DOTENV=" + v);
    }

    private Result jackson() {
        SampleDto in = new SampleDto("spike", 3, List.of("a", "b"), Instant.parse("2026-12-04T00:00:00Z"),
                new SampleDto.Nested(true, 1.5));
        String s = json.writeValueAsString(in);
        SampleDto out = json.readValue(s, SampleDto.class);
        return new Result(in.equals(out) && s.contains("\"name\":\"spike\""), "bytes=" + s.length()
                + " jackson=" + json.version());
    }

    private Result scheduled() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3_000;
        while (ticks.count() < 3 && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        return new Result(ticks.count() >= 3, "ticks=" + ticks.count());
    }
}
