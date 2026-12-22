package com.trade101.global.error;

import org.springframework.http.HttpStatus;

public enum ErrorCode {
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "잘못된 요청입니다."),
    AUTH_REQUIRED(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."),
    AUTH_INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "이메일과 비밀번호를 확인해 주세요."),
    AUTH_LINK_INVALID(HttpStatus.BAD_REQUEST, "사용할 수 없는 링크입니다. 메일을 다시 요청해 주세요."),
    AUTH_RATE_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 시도해 주세요."),
    CSRF_INVALID(HttpStatus.FORBIDDEN, "보안 확인을 갱신한 뒤 다시 제출해 주세요."),
    REAUTHENTICATION_FAILED(HttpStatus.FORBIDDEN, "현재 비밀번호를 확인해 주세요."),
    KIWOOM_CONNECTION_REQUIRED(HttpStatus.FORBIDDEN, "키움 모의투자 계좌를 연결해 주세요."),
    KIWOOM_CONNECTION_CONFLICT(HttpStatus.CONFLICT, "현재 연결 상태와 등록할 키를 확인해 주세요."),
    KIWOOM_CREDENTIAL_INVALID(HttpStatus.BAD_REQUEST, "키움 자격증명을 다시 등록해 주세요."),
    KIWOOM_IP_UNREGISTERED(HttpStatus.FORBIDDEN, "키움에 서버 IP를 등록해 주세요."),
    KIWOOM_RATE_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 시도해 주세요."),
    KIWOOM_UPSTREAM_ERROR(HttpStatus.BAD_GATEWAY, "키움 요청을 처리할 수 없습니다."),
    KIWOOM_REVOCATION_UNCONFIRMED(HttpStatus.GATEWAY_TIMEOUT, "접근 토큰 폐기 결과를 확인할 수 없습니다."),
    POPULAR_RANKING_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "인기 종목 순위를 불러오지 못했습니다."),
    POPULAR_RANKING_NOT_READY(HttpStatus.SERVICE_UNAVAILABLE, "인기 종목을 준비하고 있습니다."),
    STOCK_SEARCH_NOT_READY(HttpStatus.SERVICE_UNAVAILABLE, "종목 목록을 준비하고 있습니다."),
    SSE_AUTHENTICATION_REQUIRED(HttpStatus.UNAUTHORIZED, "회원 로그인이 필요합니다."),
    REALTIME_SUBSCRIPTION_BUSY(HttpStatus.TOO_MANY_REQUESTS, "실시간 구독 요청이 많습니다. 잠시 후 다시 시도해 주세요."),
    REALTIME_SUBSCRIPTION_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS,
            "실시간 구독 종목 수가 한도에 도달했습니다. 다른 종목을 해제한 뒤 다시 시도해 주세요."),
    REALTIME_SUBSCRIPTION_NOT_READY(HttpStatus.CONFLICT, "실시간 구독을 시작할 수 없습니다."),
    STOCK_DETAIL_STREAM_STALE(HttpStatus.CONFLICT, "종목 상세 연결을 다시 열어 주세요."),
    STOCK_DETAIL_SELECTION_CONFLICT(HttpStatus.CONFLICT, "종목 상세 선택이 변경됐습니다."),
    SSE_CONNECTION_EXISTS(HttpStatus.CONFLICT, "이미 회원 전용 스트림이 열려 있습니다."),
    SSE_INITIALIZATION_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "이벤트 스트림을 시작할 수 없습니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 리소스를 찾을 수 없습니다."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 HTTP 메서드입니다."),
    IDEMPOTENCY_KEY_CONFLICT(HttpStatus.CONFLICT, "같은 요청 키에 다른 주문 내용이 사용되었습니다."),
    ORDER_PROCESSING(HttpStatus.CONFLICT, "주문을 처리 중입니다. 잠시 후 같은 요청 키로 확인해 주세요."),
    ORDER_RESULT_UNKNOWN(HttpStatus.BAD_GATEWAY, "주문 결과를 확인하지 못했습니다. 주문이 접수되었을 수 있으니 주문 내역을 확인해 주세요."),
    ORDER_REJECTED(HttpStatus.UNPROCESSABLE_ENTITY, "주문이 거절되었습니다. 주문 내용을 확인해 주세요."),
    ORDER_MARKET_CLOSED(HttpStatus.UNPROCESSABLE_ENTITY, "장 운영 시간이 아니어서 주문할 수 없습니다. 장 운영 시간에 다시 주문해 주세요."),
    ORDER_NOTHING_TO_CHANGE(HttpStatus.UNPROCESSABLE_ENTITY, "정정·취소할 수량이 없습니다. 주문 내역을 확인해 주세요."),
    ORDER_CHANGE_QUANTITY_EXCEEDED(HttpStatus.UNPROCESSABLE_ENTITY, "정정·취소 가능 수량을 초과했습니다. 남은 수량을 확인해 주세요."),
    TUTOR_ACTION_LOG_INVALID(HttpStatus.BAD_REQUEST, "튜토리얼 진행 기록이 올바르지 않습니다. 처음부터 다시 시작해 주세요."),
    TUTOR_QUIZ_LOCKED(HttpStatus.CONFLICT, "퀴즈는 튜토리얼을 완료한 직후 한 번 풀 수 있습니다. 튜토리얼을 다시 진행해 주세요."),
    TUTOR_REPORT_NOT_FOUND(HttpStatus.NOT_FOUND, "아직 만든 학습 리포트가 없어요."),
    TUTOR_REPORT_NOT_ELIGIBLE(HttpStatus.UNPROCESSABLE_ENTITY, "학습 리포트는 튜토리얼을 한 번 이상 완료하면 볼 수 있어요."),
    TUTOR_REPORT_GENERATING(HttpStatus.CONFLICT, "학습 리포트를 만드는 중이에요. 잠시 후 다시 시도해 주세요."),
    TUTOR_REPORT_GENERATION_FAILED(HttpStatus.BAD_GATEWAY, "학습 리포트를 만들지 못했어요. 잠시 후 다시 시도해 주세요."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 발생했습니다.");

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getMessage() {
        return message;
    }
}
