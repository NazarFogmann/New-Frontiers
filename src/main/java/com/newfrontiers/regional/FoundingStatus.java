package com.newfrontiers.regional;

public enum FoundingStatus {
    PLANNED,
    IN_PROGRESS,
    WAITING_FOR_CHUNK,
    WAITING_FOR_MATERIALS,
    COMPLETED,
    FAILED,
    CANCELLED;

    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }
}
