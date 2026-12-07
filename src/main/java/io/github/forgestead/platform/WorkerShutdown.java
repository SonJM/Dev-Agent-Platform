package io.github.forgestead.platform;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 종료 때 워커 풀을 상한 있는 시간 안에 내린다(03 §7.5 규칙 4): DB 체크포인트·닫기 전에 쓰기 중인 워커가 끝나도록.
 * 새 작업을 받지 않고({@code shutdown}) 상한까지 기다린 뒤 남으면 인터럽트({@code shutdownNow}) + WARN.
 */
public final class WorkerShutdown {

    private static final Logger log = LoggerFactory.getLogger(WorkerShutdown.class);

    /** 풀 전체가 함께 쓰는 대기 상한(10 s 이하). */
    public static final long AWAIT_LIMIT_MS = 8_000;

    private WorkerShutdown() {
    }

    public static void stop(String name, ExecutorService... pools) {
        stop(name, AWAIT_LIMIT_MS, pools);
    }

    public static void stop(String name, long limitMs, ExecutorService... pools) {
        for (ExecutorService p : pools) {
            p.shutdown();
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limitMs);
        for (ExecutorService p : pools) {
            if (!awaitUntil(p, deadline)) {
                log.warn("{} 워커가 {} ms 안에 끝나지 않아 중단합니다", name, limitMs);
                p.shutdownNow();
            }
        }
    }

    private static boolean awaitUntil(ExecutorService p, long deadlineNanos) {
        try {
            return p.awaitTermination(Math.max(0, deadlineNanos - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
