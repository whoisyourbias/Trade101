package com.trade101.infra.gms.error;

public enum GmsFailureType {
    CONFIGURATION_MISSING,
    INVALID_INPUT,
    INPUT_TOO_LONG,
    AUTHENTICATION_FAILED,
    RATE_LIMITED,
    TIMEOUT,
    PROVIDER_FAILURE,
    INVALID_RESPONSE
}
