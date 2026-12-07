package io.github.forgestead.platform;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** R4: 워커 종료는 상한 있는 대기 뒤 인터럽트한다(DB 체크포인트 전에 끝나야 한다). */
class WorkerShutdownTest {

    @Test
    void waitsForShortTaskThenReturns() throws Exception {
        ExecutorService ex = Executors.newSingleThreadExecutor();
        AtomicBoolean done = new AtomicBoolean();
        ex.submit(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException ignored) {
                return;
            }
            done.set(true);
        });
        WorkerShutdown.stop("test", 2_000, ex);
        assertTrue(done.get(), "짧은 작업은 끝까지 기다린다");
        assertTrue(ex.isTerminated());
    }

    @Test
    void interruptsLongTaskAfterLimit() throws Exception {
        ExecutorService ex = Executors.newSingleThreadExecutor();
        CountDownLatch started = new CountDownLatch(1);
        ex.submit(() -> {
            started.countDown();
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException ignored) {
                // interrupted by shutdownNow
            }
        });
        assertTrue(started.await(2, TimeUnit.SECONDS));
        long t0 = System.nanoTime();
        WorkerShutdown.stop("test", 300, ex);
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        assertTrue(ms < 5_000, "took " + ms);
        assertTrue(ex.awaitTermination(2, TimeUnit.SECONDS));
    }
}
