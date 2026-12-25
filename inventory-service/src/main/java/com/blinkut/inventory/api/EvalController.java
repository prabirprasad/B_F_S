package com.blinkut.inventory.api;

import com.blinkut.contracts.api.EvalSetupRequest;
import com.blinkut.contracts.api.EvalSetupResponse;
import com.blinkut.inventory.service.InventoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(prefix = "blinkut.inventory", name = "eval-enabled", havingValue = "true")
@Tag(name = "Eval")
public class EvalController {

    private final InventoryService inventoryService;

    public EvalController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @PostMapping("/api/eval/setup")
    @Operation(summary = "Seed stock and issue shopper tokens. Registered only when EVAL_ENABLED=true.")
    public EvalSetupResponse setup(@Valid @RequestBody EvalSetupRequest request) {
        return inventoryService.seed(
                request.storeId(),
                request.productId(),
                request.stock(),
                request.users()
        );
    }
}
