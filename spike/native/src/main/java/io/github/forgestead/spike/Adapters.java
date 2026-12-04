package io.github.forgestead.spike;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ⓔ 어댑터 시험.
 * - Cond*: {@code @ConditionalOnProperty} (메인 앱 현재 방식, 02 D-16 이전). native 에서는 빌드 때 평가되는지 본다.
 * - Rt*: 둘 다 항상 등록하고 실행 때 설정으로 고른다 (02 D-16 목표 구조).
 */
public final class Adapters {

    private Adapters() {
    }

    public interface CondAdapter {
        String id();
    }

    public interface RtAdapter {
        String id();
    }

    @Component
    @ConditionalOnProperty(name = "spike.cond", havingValue = "a")
    public static class CondA implements CondAdapter {
        @Override
        public String id() {
            return "A";
        }
    }

    @Component
    @ConditionalOnProperty(name = "spike.cond", havingValue = "b")
    public static class CondB implements CondAdapter {
        @Override
        public String id() {
            return "B";
        }
    }

    @Component
    public static class RtA implements RtAdapter {
        @Override
        public String id() {
            return "A";
        }
    }

    @Component
    public static class RtB implements RtAdapter {
        @Override
        public String id() {
            return "B";
        }
    }
}
