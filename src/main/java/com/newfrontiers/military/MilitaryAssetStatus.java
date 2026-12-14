package com.newfrontiers.military;

/** Observed lifecycle of a persisted reference to a real entity. */
public enum MilitaryAssetStatus {
    /** Never observed since association. */
    UNRESOLVED,
    /** Observed alive in a loaded chunk. */
    ACTIVE,
    /** The chunk holding the entity is not loaded; status unknown, never treated as dead. */
    UNLOADED,
    /** The chunk is loaded and the entity is confirmed absent/alive=false. */
    DEAD
}
