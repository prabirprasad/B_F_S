package com.blinkut.contracts.event;

public final class EventTypes {

    public static final String INVENTORY_TOPIC = "inventory.events.v1";
    public static final String CHECKOUT_TOPIC = "checkout.orders.v1";
    public static final String NOTIFY_DLQ_TOPIC = "notify.dlq.v1";

    public static final String STOCK_ADJUSTED = "inventory.stock-adjusted";
    public static final String RESERVATION_CREATED = "inventory.reservation-created";
    public static final String RESERVATION_HELD = "inventory.reservation-held";
    public static final String RESERVATION_CONFIRMED = "inventory.reservation-confirmed";
    public static final String RESERVATION_RELEASED = "inventory.reservation-released";
    public static final String SOLD_OUT = "inventory.sold-out";

    public static final String ORDER_PLACED = "order.placed";
    public static final String ORDER_CONFIRMED = "order.confirmed";
    public static final String ORDER_FAILED = "order.failed";
    public static final String ORDER_PAYMENT_REFUNDED = "order.payment-refunded";

    private EventTypes() {
    }
}
