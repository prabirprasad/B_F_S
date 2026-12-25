package com.blinkut.inventory.api;

import com.blinkut.inventory.service.InventoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/internal/inventory")
@Tag(name = "Internal inventory")
@SecurityRequirement(name = "internalAuth")
public class RestockController {

    private final InventoryService inventoryService;

    public RestockController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @GetMapping("/restock-suggestions")
    @Operation(summary = "Suggest restock quantities from confirmed sales velocity")
    public Map<String, Object> restock(@RequestParam(defaultValue = "60") int windowMinutes) {
        List<Map<String, Object>> suggestions = inventoryService.restockSuggestions(windowMinutes);
        return Map.of("suggestions", suggestions);
    }
}
