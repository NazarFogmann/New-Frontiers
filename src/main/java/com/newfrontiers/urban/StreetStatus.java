package com.newfrontiers.urban;

public enum StreetStatus {
    PLANNED,
    BUILDING,
    CONSTRUCTED,
    PAUSED,
    FAILED;

    public boolean isTerminal() {
        return this == CONSTRUCTED || this == FAILED;
    }
}
