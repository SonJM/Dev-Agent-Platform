package io.github.forgestead.spike;

import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/** T-045 native 시험 앱. 메인 앱의 native 위험 요소(ⓐ~ⓗ)를 작게 재현한다. */
@SpringBootApplication
@EnableScheduling
// ⓖ Jackson 이 직접 호출(writeValueAsString)로만 쓰는 타입은 AOT 가 모르므로 힌트를 준다
@RegisterReflectionForBinding({SampleDto.class, SampleDto.Nested.class})
public class SpikeApplication {

    public static void main(String[] args) {
        SpringApplication.run(SpikeApplication.class, args);
    }
}
