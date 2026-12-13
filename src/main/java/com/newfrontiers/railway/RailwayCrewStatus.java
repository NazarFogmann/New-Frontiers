package com.newfrontiers.railway;

/** Persistent lifecycle of an NPC railway construction crew. */
public enum RailwayCrewStatus {
    IDLE,
    ASSIGNED,
    CONSTRUCTING,
    BLOCKED,
    RELEASED;

    public static RailwayCrewStatus parse(String value) {
        if (value == null) {
            return IDLE;
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return IDLE;
        }
    }
}
