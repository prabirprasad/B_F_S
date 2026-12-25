package com.blinkut.gateway.limit;

import com.blinkut.gateway.config.GatewayProperties;
import org.springframework.stereotype.Component;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Component
public class Bulkheads {

    private final Semaphore inventory;
    private final Semaphore checkout;
    private final Semaphore catalog;

    public Bulkheads(GatewayProperties properties) {
        this.inventory = new Semaphore(Math.max(properties.inventoryBulkhead(), 1));
        this.checkout = new Semaphore(Math.max(properties.checkoutBulkhead(), 1));
        this.catalog = new Semaphore(Math.max(properties.catalogBulkhead(), 1));
    }

    public boolean tryInventory() {
        return tryAcquire(inventory);
    }

    public boolean tryCheckout() {
        return tryAcquire(checkout);
    }

    public boolean tryCatalog() {
        return tryAcquire(catalog);
    }

    public void releaseInventory() {
        inventory.release();
    }

    public void releaseCheckout() {
        checkout.release();
    }

    public void releaseCatalog() {
        catalog.release();
    }

    private static boolean tryAcquire(Semaphore semaphore) {
        try {
            return semaphore.tryAcquire(50, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
