package com.newfrontiers.railway;

/** Physical engineering character of a planned railway route. */
public enum RailwaySegmentKind {
    TRACK,
    BRIDGE,
    TUNNEL,
    MIXED;

    public static RailwaySegmentKind parse(String value) {
        if (value == null) {
            return TRACK;
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return TRACK;
        }
    }
}
