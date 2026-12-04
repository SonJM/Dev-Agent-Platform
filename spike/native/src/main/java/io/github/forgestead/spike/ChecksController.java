package io.github.forgestead.spike;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** ⓑ~ⓗ 확인을 실행해 {@code CHECK <이름> PASS|FAIL <상세>} 줄로 돌려준다. ⓐ 는 스크립트가 curl 로 확인. */
@RestController
public class ChecksController {

    private final Checks checks;

    public ChecksController(Checks checks) {
        this.checks = checks;
    }

    @GetMapping(value = "/checks", produces = MediaType.TEXT_PLAIN_VALUE)
    public String run() {
        return String.join("\n", checks.runAll()) + "\n";
    }
}
