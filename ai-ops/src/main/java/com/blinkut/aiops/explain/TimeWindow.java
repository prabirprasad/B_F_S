package com.blinkut.aiops.explain;

import java.time.Instant;

public record TimeWindow(Instant from, Instant to, String label) {
}
