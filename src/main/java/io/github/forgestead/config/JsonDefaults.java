package io.github.forgestead.config;

import tools.jackson.databind.json.JsonMapper;

/**
 * 직접 만드는 Jackson 3 매퍼를 3.3.5 때의 `new ObjectMapper()`(Jackson 2 기본값)와 같게 맞춘다.
 * Jackson 3 기본값(속성 알파벳 정렬, 후행 토큰 오류, 원시형 null 오류 등)이 JSON 출력·읽기 동작을 바꾸지 않게
 * `configureForJackson2()` 로 되돌린다. Spring 이 주입하는 매퍼는 `spring.jackson.use-jackson2-defaults: true`
 * (application.yml)가 같은 일을 한다.
 */
public final class JsonDefaults {

    private JsonDefaults() {
    }

    public static JsonMapper mapper() {
        return JsonMapper.builder().configureForJackson2().build();
    }
}
