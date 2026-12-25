package com.blinkut.inventory.api;

import com.blinkut.contracts.api.ReserveRequest;
import com.blinkut.contracts.api.ReserveResponse;
import com.blinkut.inventory.security.ShopperAuthFilter;
import com.blinkut.inventory.service.InventoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Cart")
public class ReserveController {

    private final InventoryService inventoryService;

    public ReserveController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @PostMapping("/api/cart/reserve")
    @ResponseStatus(HttpStatus.CREATED)
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Reserve stock for the authenticated shopper")
    public ReserveResponse reserve(@Valid @RequestBody ReserveRequest request, HttpServletRequest httpRequest) {
        String userId = (String) httpRequest.getAttribute(ShopperAuthFilter.USER_ID_ATTRIBUTE);
        return inventoryService.reserve(
                userId,
                request.storeId(),
                request.productId(),
                request.quantityOrDefault()
        );
    }
}
