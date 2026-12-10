package com.trade101.infra.gms.error;

import java.io.IOException;
import java.util.OptionalInt;

/** 메시지에는 실패 유형과 HTTP 상태만 담는다. 키·입력·응답 본문이 섞이지 않도록 원인은 I/O 예외만 받는다. */
public final class GmsException extends RuntimeException {
    private final GmsFailureType failureType;
    private final Integer httpStatus;

    public GmsException(GmsFailureType failureType) {
        super(failureType.name());
        this.failureType = failureType;
        this.httpStatus = null;
    }

    public GmsException(GmsFailureType failureType, int httpStatus) {
        super(failureType.name() + " (status " + httpStatus + ")");
        this.failureType = failureType;
        this.httpStatus = httpStatus;
    }

    public GmsException(GmsFailureType failureType, IOException cause) {
        super(failureType.name(), cause);
        this.failureType = failureType;
        this.httpStatus = null;
    }

    public GmsFailureType getFailureType() {
        return failureType;
    }

    public OptionalInt getHttpStatus() {
        if (httpStatus == null) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(httpStatus);
    }

    @Override
    public String toString() {
        return "GmsException[" + getMessage() + "]";
    }
}
