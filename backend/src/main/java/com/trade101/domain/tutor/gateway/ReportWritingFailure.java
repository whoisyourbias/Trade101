package com.trade101.domain.tutor.gateway;

public final class ReportWritingFailure extends RuntimeException {
    private final FailureType failureType;

    public ReportWritingFailure(FailureType failureType) {
        super(failureType.name());
        this.failureType = failureType;
    }

    public FailureType getFailureType() {
        return failureType;
    }

    public enum FailureType {
        CONFIGURATION_MISSING,
        INVALID_INPUT,
        INPUT_TOO_LONG,
        AUTHENTICATION_FAILED,
        RATE_LIMITED,
        TIMEOUT,
        PROVIDER_FAILURE,
        INVALID_RESPONSE,
        INVALID_NARRATIVE
    }
}
