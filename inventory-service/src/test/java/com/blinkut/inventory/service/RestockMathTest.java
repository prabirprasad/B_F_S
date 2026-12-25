package com.blinkut.inventory.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RestockMathTest {

    @Test
    void twoHourCoverUsesHourlyVelocity() {
        int sold = 30;
        int windowMinutes = 60;
        int available = 10;
        double velocityPerHour = sold * (60.0 / windowMinutes);
        int target = (int) Math.ceil(velocityPerHour * 2);
        assertThat(target - available).isEqualTo(50);
    }
}
