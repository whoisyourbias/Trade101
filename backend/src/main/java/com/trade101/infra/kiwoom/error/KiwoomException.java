package com.trade101.infra.kiwoom.error;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;

public final class KiwoomException extends BusinessException {
    private boolean definitelyNotSent;
    private final Integer returnCode;
    private final boolean responseReadTimeout;

    private KiwoomException(ErrorCode error, Integer returnCode) {
        this(error, returnCode, false);
    }

    private KiwoomException(ErrorCode error, Integer returnCode, boolean responseReadTimeout) {
        super(error);
        this.returnCode = returnCode;
        this.responseReadTimeout = responseReadTimeout;
    }

    public boolean isDefinitelyNotSent() {
        return definitelyNotSent;
    }

    public static KiwoomException orderFailure(ErrorCode error, boolean definitelyNotSent) {
        KiwoomException failure = new KiwoomException(error, null);
        failure.definitelyNotSent = definitelyNotSent;
        return failure;
    }

    public static KiwoomException responseReadTimeout() {
        return new KiwoomException(ErrorCode.KIWOOM_UPSTREAM_ERROR, null, true);
    }

    public boolean isResponseReadTimeout() {
        return responseReadTimeout;
    }

    public static KiwoomException upstream() {
        return new KiwoomException(ErrorCode.KIWOOM_UPSTREAM_ERROR, null);
    }

    public static KiwoomException revocationUnconfirmed() {
        return new KiwoomException(ErrorCode.KIWOOM_REVOCATION_UNCONFIRMED, null);
    }

    public static void check(boolean successfulHttp, Integer code) {
        if (code == null || (code == 0 && !successfulHttp)) {
            throw upstream();
        }
        if (code != 0) {
            ErrorCode error = switch (code) {
                case 8001, 8002, 8030 -> ErrorCode.KIWOOM_CREDENTIAL_INVALID;
                case 8050 -> ErrorCode.KIWOOM_IP_UNREGISTERED;
                case 1700, 1701, 1702 -> ErrorCode.KIWOOM_RATE_LIMIT;
                case 1902, 1903 -> ErrorCode.INVALID_INPUT;
                default -> ErrorCode.KIWOOM_UPSTREAM_ERROR;
            };
            throw new KiwoomException(error, code);
        }
    }

    public boolean isInvalidToken() {
        return Integer.valueOf(8005).equals(returnCode);
    }

    public Integer getReturnCode() {
        return returnCode;
    }
}
