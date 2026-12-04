package com.trade101.infra.kiwoom.auth;

import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;

/** 초기 개발용 공급자. 고정 회원에게만 서비스와 같은 키 쌍을 공급한다. */
public final class EnvironmentKiwoomCredentialProvider implements KiwoomCredentialProvider {

    private final Long fixedMemberId;
    private final KiwoomCredential credential;

    public EnvironmentKiwoomCredentialProvider(KiwoomProperties properties) {
        this.fixedMemberId = properties.getFixedMemberId();
        this.credential = new KiwoomCredential(properties.getAppKey(), properties.getSecretKey());
    }

    @Override
    public KiwoomCredential getServiceCredential() {
        return credential;
    }

    @Override
    public KiwoomCredential getMemberCredential(Long memberId) {
        if (memberId == null || !fixedMemberId.equals(memberId)) {
            throw new KiwoomCredentialNotFoundException();
        }
        return credential;
    }
}
