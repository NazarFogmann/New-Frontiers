package com.newfrontiers.settlement;

/** Raised when persisted settlement data is malformed, unsupported or cannot be mutated safely. */
public class SettlementDataException extends Exception {
    public SettlementDataException(String message) {
        super(message);
    }

    public SettlementDataException(String message, Throwable cause) {
        super(message, cause);
    }
}
