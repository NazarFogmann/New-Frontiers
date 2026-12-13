package com.newfrontiers.npc;

/** Raised when persisted NPC data is malformed or cannot be changed safely. */
public class NpcDataException extends Exception {
    public NpcDataException(String message) {
        super(message);
    }

    public NpcDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
