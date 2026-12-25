package com.blinkut.notify.api;

import com.blinkut.notify.domain.NotificationRecord;
import com.blinkut.notify.jdbc.NotifyRepository;
import com.blinkut.notify.service.NotificationProcessor;
import com.blinkut.platform.api.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/internal/notifications")
@Tag(name = "Internal notifications")
@SecurityRequirement(name = "internalAuth")
public class InternalNotifyController {

    private final NotifyRepository repository;
    private final NotificationProcessor processor;

    public InternalNotifyController(NotifyRepository repository, NotificationProcessor processor) {
        this.repository = repository;
        this.processor = processor;
    }

    @GetMapping
    @Operation(summary = "List notifications, optionally filtered by status")
    public Map<String, Object> list(@RequestParam(value = "status", required = false) String status) {
        List<NotificationRecord> rows = status == null || status.isBlank()
                ? repository.findRetryable(100)
                : repository.findByStatus(status, 100);
        return Map.of(
                "pending", repository.countByStatus(NotificationRecord.PENDING),
                "failed", repository.countByStatus(NotificationRecord.FAILED),
                "dead", repository.countByStatus(NotificationRecord.DEAD),
                "sent", repository.countByStatus(NotificationRecord.SENT),
                "items", rows
        );
    }

    @PostMapping("/{id}/replay")
    @Operation(summary = "Replay one dead or failed notification")
    public NotificationRecord replayOne(@PathVariable("id") String id) {
        try {
            return processor.replay(UUID.fromString(id));
        } catch (IllegalArgumentException ex) {
            throw ApiException.notFound("Notification not found");
        }
    }

    @PostMapping("/dlq/replay")
    @Operation(summary = "Replay every dead notification")
    public Map<String, Object> replayDead() {
        int replayed = 0;
        for (NotificationRecord dead : repository.findByStatus(NotificationRecord.DEAD, 500)) {
            processor.replay(dead.id());
            replayed++;
        }
        return Map.of("replayed", replayed);
    }
}
