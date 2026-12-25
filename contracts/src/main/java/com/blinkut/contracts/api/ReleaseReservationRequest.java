package com.blinkut.contracts.api;

import jakarta.validation.constraints.NotBlank;

public record ReleaseReservationRequest(@NotBlank String reason) {
}
