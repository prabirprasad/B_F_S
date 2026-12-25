package com.blinkut.payment.service;

import com.blinkut.contracts.api.CreatePaymentRequest;
import com.blinkut.contracts.api.PaymentResponse;
import com.blinkut.payment.config.PaymentProperties;
import com.blinkut.payment.domain.PaymentRecord;
import com.blinkut.payment.jdbc.PaymentRepository;
import com.blinkut.platform.api.ApiException;
import com.blinkut.platform.correlation.CorrelationIds;
import org.slf4j.MDC;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class PaymentService {

    private final PaymentRepository repository;
    private final PaymentProperties properties;

    public PaymentService(PaymentRepository repository, PaymentProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    @Transactional
    public PaymentResponse create(CreatePaymentRequest request) {
        UUID orderId = parseId(request.orderId(), "order_id");
        PaymentRecord existing = repository.findByOrderId(orderId).orElse(null);
        if (existing != null) {
            return toResponse(existing);
        }
        PaymentRecord created = new PaymentRecord(
                UUID.randomUUID(),
                orderId,
                request.amount(),
                PaymentRecord.CREATED,
                0,
                null,
                MDC.get(CorrelationIds.MDC_KEY)
        );
        try {
            repository.insert(created, properties.delayMs());
        } catch (DuplicateKeyException ex) {
            return toResponse(repository.findByOrderId(orderId)
                    .orElseThrow(() -> ApiException.conflict("Payment already exists")));
        }
        return toResponse(repository.findById(created.id()).orElse(created));
    }

    @Transactional
    public PaymentResponse refund(String paymentIdRaw) {
        UUID paymentId = parseId(paymentIdRaw, "payment id");
        PaymentRecord payment = repository.lockById(paymentId)
                .orElseThrow(() -> ApiException.notFound("Payment not found"));
        if (PaymentRecord.REFUNDED.equals(payment.status())) {
            return toResponse(payment);
        }
        repository.markRefunded(paymentId);
        return toResponse(repository.findById(paymentId).orElse(payment));
    }

    private static PaymentResponse toResponse(PaymentRecord payment) {
        return new PaymentResponse(payment.id().toString(), payment.orderId().toString(), payment.status());
    }

    private static UUID parseId(String raw, String field) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation(field + " must be a UUID");
        }
    }
}
