package com.newfrontiers.economy;

/** Raised when persisted economic data is malformed or cannot be mutated safely. */
public class EconomyDataException extends Exception {
    public EconomyDataException(String message) {
        super(message);
    }

    public EconomyDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
