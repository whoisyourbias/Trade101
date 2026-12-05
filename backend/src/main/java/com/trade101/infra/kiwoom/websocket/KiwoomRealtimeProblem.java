package com.trade101.infra.kiwoom.websocket;

/** index=-1은 개별 항목이 아닌 REAL 봉투의 구조 오류다. */
public record KiwoomRealtimeProblem(int index, Reason reason) {
    public enum Reason {
        INVALID_STRUCTURE,
        UNSUPPORTED_TYPE,
        MISSING_REQUIRED_FIELD,
        INVALID_VALUE,
        CONFLICTING_VALUES,
        OWNER_MISMATCH
    }
}
