package edu.pesit.bustracker.service;

import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Real-time Server-Sent Events (SSE) broadcaster for live driver GPS updates.
 * Streams authenticated driver coordinates directly to connected Admin & Student clients.
 */
@Service
public class LiveLocationStreamService {

    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService keepaliveScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "sse-keepalive");
        t.setDaemon(true);
        return t;
    });

    public LiveLocationStreamService() {
        keepaliveScheduler.scheduleAtFixedRate(() -> {
            if (emitters.isEmpty()) return;
            for (SseEmitter emitter : emitters) {
                try {
                    emitter.send(SseEmitter.event().name("ping").data("ok"));
                } catch (Exception e) {
                    emitters.remove(emitter);
                }
            }
        }, 15, 15, TimeUnit.SECONDS);
    }

    @PreDestroy
    public void shutdown() {
        keepaliveScheduler.shutdownNow();
    }

    public SseEmitter subscribe() {
        SseEmitter emitter = new SseEmitter(0L);
        emitters.add(emitter);
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> emitters.remove(emitter));
        emitter.onError(e -> emitters.remove(emitter));
        try {
            emitter.send(SseEmitter.event().name("connected").data(Map.of("status", "subscribed")));
        } catch (IOException e) {
            emitters.remove(emitter);
        }
        return emitter;
    }

    public void broadcastLocation(Map<String, Object> payload) {
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("bus-location").data(payload));
            } catch (Exception e) {
                emitters.remove(emitter);
            }
        }
    }
}
