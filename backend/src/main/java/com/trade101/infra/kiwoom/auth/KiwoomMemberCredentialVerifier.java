package com.trade101.infra.kiwoom.auth;

import com.trade101.domain.member.gateway.KiwoomCredentialVerifier;
import com.trade101.domain.member.gateway.MemberCredentialProtection.Keys;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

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
        var token = auth.issueWith(mock, new KiwoomCredential(candidate.appKey(), candidate.secretKey()),
                KiwoomAuthApi.memberDeadline());
        if (!token.expiresAt().isAfter(clock.instant())) {
            throw KiwoomException.upstream();
        }
    }
}
