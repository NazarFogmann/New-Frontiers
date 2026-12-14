package com.newfrontiers.market;

public enum OfferStatus {
    OPEN,
    EXHAUSTED,
    EXPIRED,
    CANCELLED;

    public boolean isOpen() {
        return this == OPEN;
    }
}
