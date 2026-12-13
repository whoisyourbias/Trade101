package com.trade101.infra.kiwoom.auth;

import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.domain.member.service.MemberLifecycle;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("local")
public class LocalKiwoomCredentialProvider implements KiwoomCredentialProvider {
    private final KiwoomCredential service;
    private final MemberRepository members;
    private final MemberLifecycle lifecycle;

    public LocalKiwoomCredentialProvider(KiwoomProperties settings, MemberRepository members, MemberLifecycle lifecycle) {
        this.service = new KiwoomCredential(settings.getAppKey(), settings.getSecretKey());
        this.members = members;
        this.lifecycle = lifecycle;
    }

    @Override
    public KiwoomCredential getServiceCredential() {
        return service;
    }

    @Override
    public KiwoomCredential getMemberCredential(Long memberId) {
        if (memberId == null) {
            throw new KiwoomCredentialNotFoundException();
        }
        return lifecycle.ordered(memberId, () -> {
            long version = members.connectionVersion(memberId).orElseThrow(KiwoomCredentialNotFoundException::new);
            return new KiwoomCredential(service.appKey(), service.secretKey(),
                    new KiwoomCredential.MemberScope(memberId, version),
                    () -> members.connectionVersion(memberId).orElse(-1L) == version, lifecycle);
        });
    }
}
