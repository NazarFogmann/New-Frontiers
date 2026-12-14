package com.newfrontiers.railway;

/** Persistent lifecycle of an automatic station survey. */
public enum RailwayStationSurveyStatus {
    PROPOSED,
    SELECTED,
    BUILT,
    REJECTED;

    public static RailwayStationSurveyStatus parse(String value) {
        if (value == null) {
            return PROPOSED;
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return PROPOSED;
        }
    }
}
