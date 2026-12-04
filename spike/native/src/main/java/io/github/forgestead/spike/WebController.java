package io.github.forgestead.spike;

import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** ⓐ /status ⓑ /events(SSE 이벤트 3개). 메인 앱 AgentMonitorController 대응. */
@RestController
public class WebController {

    private static final int EVENT_COUNT = 3;
    private final ExecutorService executor = Executors.newCachedThreadPool();

    @GetMapping("/status")
    public Map<String, String> status() {
        return Map.of("status", "ok");
    }

    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events() {
        SseEmitter emitter = new SseEmitter(10_000L);
        executor.submit(() -> {
            try {
                for (int i = 1; i <= EVENT_COUNT; i++) {
                    emitter.send(SseEmitter.event().name("tick").data("event-" + i));
                    Thread.sleep(100);
                }
                emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        });
        return emitter;
    }
}
