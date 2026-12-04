package com.trade101.infra.kiwoom.auth;

/** 자격증명의 저장 위치를 호출자로부터 숨긴다. 토큰 발급과 사용자 인증은 담당하지 않는다. */
public interface KiwoomCredentialProvider {

    KiwoomCredential getServiceCredential();

    /** @throws com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException 자격증명이 없는 경우 */
    KiwoomCredential getMemberCredential(Long memberId);
}
