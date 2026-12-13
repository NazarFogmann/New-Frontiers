package com.newfrontiers.infrastructure;

/** Evaluation state of one deterministic infrastructure need. */
public enum NeedStatus {
    AVAILABLE,
    PROJECT_ACTIVE,
    RETRY_REQUIRED,
    SATISFIED,
    MISSING_DEFINITION,
    BLOCKED_PROJECT_CAP
}
