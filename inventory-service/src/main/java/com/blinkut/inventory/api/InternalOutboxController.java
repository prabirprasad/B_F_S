package com.blinkut.inventory.api;

import com.blinkut.inventory.jdbc.InventoryRepository;
import com.blinkut.inventory.service.OutboxRelay;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.blinkut.platform.observability.PoolPressure;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.util.Map;

@RestController
@RequestMapping("/internal/outbox")
@Tag(name = "Internal outbox")
@SecurityRequirement(name = "internalAuth")
public class InternalOutboxController {

    private final InventoryRepository repository;
    private final ObjectProvider<OutboxRelay> relay;
    private final DataSource dataSource;

    public InternalOutboxController(
            InventoryRepository repository,
            ObjectProvider<OutboxRelay> relay,
            DataSource dataSource
    ) {
        this.repository = repository;
        this.relay = relay;
        this.dataSource = dataSource;
    }

    @GetMapping
    @Operation(summary = "Outbox relay lag")
    public Map<String, Object> status() {
        return Map.of(
                "unpublished", repository.unpublishedOutboxCount(),
                "poolWaiting", PoolPressure.waitingThreads(dataSource),
                "relayEnabled", relay.getIfAvailable() != null
        );
    }

    @PostMapping("/replay")
    @Operation(summary = "Republish every outbox event in id order for consumer replay")
    public Map<String, Object> replay() {
        OutboxRelay outboxRelay = relay.getIfAvailable();
        if (outboxRelay == null) {
            return Map.of("replayed", 0, "relayEnabled", false);
        }
        return Map.of("replayed", outboxRelay.replayAll(), "relayEnabled", true);
    }
}
