package com.newfrontiers.construction;

/** Raised when construction data is malformed or an operation cannot be represented safely. */
public class ConstructionDataException extends Exception {
    public ConstructionDataException(String message) {
        super(message);
    }

    public ConstructionDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
