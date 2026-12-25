package com.blinkut.payment.api;

import com.blinkut.contracts.api.CreatePaymentRequest;
import com.blinkut.contracts.api.PaymentResponse;
import com.blinkut.payment.service.PaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/payments")
@Tag(name = "Internal payments")
@SecurityRequirement(name = "internalAuth")
public class InternalPaymentController {

    private final PaymentService paymentService;

    public InternalPaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping
    @Operation(summary = "Create a payment intent for an order")
    public PaymentResponse create(@Valid @RequestBody CreatePaymentRequest request) {
        return paymentService.create(request);
    }

    @PostMapping("/{id}/refund")
    @Operation(summary = "Refund a payment after a late success")
    public PaymentResponse refund(@PathVariable("id") String id) {
        return paymentService.refund(id);
    }
}
