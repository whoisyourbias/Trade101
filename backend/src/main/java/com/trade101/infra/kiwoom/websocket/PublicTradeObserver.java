package com.trade101.infra.kiwoom.websocket;

import java.time.Instant;

/** 수신 지연 검증 시에만 등록한다. 인증·회원 메시지와 원문은 전달하지 않는다. */
public interface PublicTradeObserver {
    void received(String code, String price, Instant at);
}
