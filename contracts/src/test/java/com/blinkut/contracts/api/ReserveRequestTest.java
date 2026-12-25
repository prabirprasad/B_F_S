package com.blinkut.contracts.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReserveRequestTest {

    @Test
    void defaultsQtyToOne() {
        ReserveRequest request = new ReserveRequest("store-1", "sku-1", null);
        assertEquals(1, request.quantityOrDefault());
    }
}
