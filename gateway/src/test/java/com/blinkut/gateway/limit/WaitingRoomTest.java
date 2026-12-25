package com.blinkut.gateway.limit;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class WaitingRoomTest {

    @Test
    void retryAfterGrowsWithQueuePosition() {
        assertThat(WaitingRoom.retryAfterSeconds(0, 10)).isEqualTo(1);
        assertThat(WaitingRoom.retryAfterSeconds(10, 10)).isEqualTo(1);
        assertThat(WaitingRoom.retryAfterSeconds(25, 10)).isEqualTo(2);
        assertThat(WaitingRoom.retryAfterSeconds(40, 10)).isEqualTo(4);
    }
}
