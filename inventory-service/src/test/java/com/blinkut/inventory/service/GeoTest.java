package com.blinkut.inventory.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GeoTest {

    @Test
    void nearerStoreHasSmallerDistance() {
        double central = Geo.distanceKm(12.9716, 77.5946, 12.9716, 77.5946);
        double east = Geo.distanceKm(12.9716, 77.5946, 12.9352, 77.6245);
        assertThat(central).isEqualTo(0.0);
        assertThat(east).isGreaterThan(1.0);
    }
}
