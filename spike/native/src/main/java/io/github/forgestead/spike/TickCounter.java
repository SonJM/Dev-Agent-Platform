package io.github.forgestead.spike;

import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** ⓗ {@code @Scheduled} 틱 시험. */
@Component
public class TickCounter {

    private final AtomicInteger ticks = new AtomicInteger();

    @Scheduled(fixedRate = 200)
    void tick() {
        ticks.incrementAndGet();
    }

    public int count() {
        return ticks.get();
    }
}
