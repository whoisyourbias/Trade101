package com.trade101.infra.kiwoom.auth;

import com.trade101.domain.member.gateway.KiwoomCredentialVerifier;
import com.trade101.domain.member.gateway.MemberCredentialProtection.Keys;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.time.Clock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Slf4j
@Component
public class KiwoomMemberCredentialVerifier implements KiwoomCredentialVerifier {
    private final KiwoomAuthApi auth;
    private final RestClient mock;
    private final Clock clock;

    public KiwoomMemberCredentialVerifier(KiwoomAuthApi auth,
            @Qualifier("kiwoomMemberMockRestClient") RestClient mock, Clock clock) {
        this.auth = auth;
        this.mock = mock;
        this.clock = clock;
    }

    @Override
    public void verify(Keys candidate) {
        try {
            var token = auth.issueWith(mock, new KiwoomCredential(candidate.appKey(), candidate.secretKey()),
                    KiwoomAuthApi.memberDeadline());
            if (!token.expiresAt().isAfter(clock.instant())) {
                log.warn("키움 회원 자격증명 검증 실패 apiId=au10001 reason=TOKEN_EXPIRED");
                throw KiwoomException.upstream();
            }
        } catch (KiwoomException failure) {
            log.warn("키움 회원 자격증명 검증 실패 apiId=au10001 errorCode={} returnCode={} responseReadTimeout={}",
                    failure.getErrorCode(), failure.getReturnCode(), failure.isResponseReadTimeout());
            throw failure;
        }
    }
}
