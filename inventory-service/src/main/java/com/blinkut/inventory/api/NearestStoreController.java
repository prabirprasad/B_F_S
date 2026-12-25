package com.blinkut.inventory.api;

import com.blinkut.contracts.api.NearestStoresResponse;
import com.blinkut.contracts.api.ReserveNearestRequest;
import com.blinkut.contracts.api.ReserveNearestResponse;
import com.blinkut.inventory.security.ShopperAuthFilter;
import com.blinkut.inventory.service.InventoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Nearest store")
public class NearestStoreController {

    private final InventoryService inventoryService;

    public NearestStoreController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @GetMapping("/api/products/{productId}/nearest")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Rank stores that sell a product by distance. Availability comes from inventory.")
    public NearestStoresResponse nearest(
            @PathVariable String productId,
            @RequestParam double lat,
            @RequestParam double lng
    ) {
        return inventoryService.nearestStores(productId, lat, lng);
    }

    @PostMapping("/api/cart/reserve-nearest")
    @ResponseStatus(HttpStatus.CREATED)
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Reserve from the nearest store that still has stock")
    public ReserveNearestResponse reserveNearest(
            @Valid @RequestBody ReserveNearestRequest request,
            HttpServletRequest httpRequest
    ) {
        String userId = (String) httpRequest.getAttribute(ShopperAuthFilter.USER_ID_ATTRIBUTE);
        return inventoryService.reserveNearest(
                userId,
                request.productId(),
                request.quantityOrDefault(),
                request.lat(),
                request.lng()
        );
    }
}
