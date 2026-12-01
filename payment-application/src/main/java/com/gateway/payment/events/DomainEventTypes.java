package com.gateway.payment.events;

public final class DomainEventTypes {
    private DomainEventTypes() {}

    public static final String PAYMENT_SUCCEEDED = "payment.succeeded";
    public static final String PAYMENT_FAILED = "payment.failed";
    public static final String PAYMENT_CANCELLED = "payment.cancelled";
    public static final String NOTIFICATION_REQUESTED = "notification.requested";
    /** Ordre de virement à consommer par omnicanal. La référence est le paymentId. */
    public static final String OMNICANAL_TRANSFER_REQUESTED = "omnicanal.transfer.requested";

    /** Ouvre / rafraîchit une entrée inbox « À faire ». */
    public static final String PARTY_ACTION_OPEN = "party.action.open";
    /** Clôture une entrée inbox (DONE / DISMISSED / EXPIRED). */
    public static final String PARTY_ACTION_COMPLETE = "party.action.complete";
}
