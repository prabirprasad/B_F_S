package com.blinkut.catalog.consumer;

import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

@Component
public class CatalogLagTracker {

    private final AtomicLong recordsLagMax = new AtomicLong(0);

    public void setRecordsLagMax(long lag) {
        recordsLagMax.set(Math.max(lag, 0));
    }

    public long recordsLagMax() {
        return recordsLagMax.get();
    }
}
