package com.trade101.infra.kiwoom.error;

/** 어댑터에서 사용자 응답용 오류로 변환한다. 회원 인증 여부와는 별개다. */
public class KiwoomCredentialNotFoundException extends RuntimeException {

    public KiwoomCredentialNotFoundException() {
        super("Kiwoom member credentials are not registered");
    }
}
