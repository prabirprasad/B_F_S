package com.blinkut.inventory.api;

import com.blinkut.contracts.api.HoldReservationRequest;
import com.blinkut.contracts.api.ReleaseReservationRequest;
import com.blinkut.contracts.api.ReservationView;
import com.blinkut.inventory.service.InventoryService;
import com.blinkut.platform.api.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/internal/reservations")
@Tag(name = "Internal reservations")
@SecurityRequirement(name = "internalAuth")
public class InternalReservationController {

    private final InventoryService inventoryService;

    public InternalReservationController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @GetMapping("/{id}")
    @Operation(summary = "Read a reservation for checkout")
    public ReservationView get(@PathVariable("id") String id) {
        return inventoryService.get(parseId(id));
    }

    @PostMapping("/{id}/hold")
    @Operation(summary = "Bind an active reservation to an order")
    public ReservationView hold(@PathVariable("id") String id, @Valid @RequestBody HoldReservationRequest request) {
        return inventoryService.hold(parseId(id), request.userId(), request.orderId());
    }

    @PostMapping("/{id}/confirm")
    @Operation(summary = "Confirm a held reservation after payment")
    public ReservationView confirm(@PathVariable("id") String id) {
        return inventoryService.confirm(parseId(id));
    }

    @PostMapping("/{id}/release")
    @Operation(summary = "Release an open reservation and restore available stock")
    public ReservationView release(@PathVariable("id") String id, @Valid @RequestBody ReleaseReservationRequest request) {
        return inventoryService.release(parseId(id), request.reason());
    }

    private static UUID parseId(String id) {
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("reservation id must be a UUID");
        }
    }
}
