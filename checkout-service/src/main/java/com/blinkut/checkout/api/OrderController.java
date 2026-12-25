package com.blinkut.checkout.api;

import com.blinkut.checkout.security.ShopperAuthFilter;
import com.blinkut.checkout.service.CheckoutService;
import com.blinkut.contracts.api.OrderResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Orders")
public class OrderController {

    private final CheckoutService checkoutService;

    public OrderController(CheckoutService checkoutService) {
        this.checkoutService = checkoutService;
    }

    @GetMapping("/api/orders/{id}")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Read order status")
    public OrderResponse get(@PathVariable("id") String id, HttpServletRequest httpRequest) {
        String userId = (String) httpRequest.getAttribute(ShopperAuthFilter.USER_ID_ATTRIBUTE);
        return checkoutService.getOrder(userId, id);
    }
}
