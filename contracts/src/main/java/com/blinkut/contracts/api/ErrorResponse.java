package com.blinkut.contracts.api;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(
        ErrorCode code,
        String message,
        String correlationId,
        Integer position
) {
    public ErrorResponse(ErrorCode code, String message, String correlationId) {
        this(code, message, correlationId, null);
    }
}
