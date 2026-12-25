package com.blinkut.contracts.event;

public final class ReleaseReasons {

    public static final String TTL_EXPIRED = "TTL_EXPIRED";
    public static final String PAYMENT_FAILED = "PAYMENT_FAILED";
    public static final String PAYMENT_TIMEOUT = "PAYMENT_TIMEOUT";
    public static final String CHECKOUT_FAILED = "CHECKOUT_FAILED";
    public static final String USER_CANCELLED = "USER_CANCELLED";
    public static final String EVAL_RESET = "EVAL_RESET";

    private ReleaseReasons() {
    }

    public static boolean isKnown(String reason) {
        return TTL_EXPIRED.equals(reason)
                || PAYMENT_FAILED.equals(reason)
                || PAYMENT_TIMEOUT.equals(reason)
                || CHECKOUT_FAILED.equals(reason)
                || USER_CANCELLED.equals(reason)
                || EVAL_RESET.equals(reason);
    }
}
