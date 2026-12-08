package com.trade101.infra.kiwoom.auth;

import com.trade101.domain.member.gateway.MemberCredentialProtection;
import com.trade101.domain.member.gateway.MemberCredentialProtection.ProtectedKeys;
import com.trade101.domain.member.repository.MemberKiwoomConnectionRepository;
import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.domain.member.service.MemberLifecycle;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import org.springframework.stereotype.Component;

@Component
public class MemberKiwoomCredentialProvider implements KiwoomCredentialProvider {
    private final KiwoomCredential service;
    private final MemberRepository members;
    private final MemberKiwoomConnectionRepository connections;
    private final MemberCredentialProtection protection;
    private final MemberLifecycle lifecycle;

    public MemberKiwoomCredentialProvider(KiwoomProperties settings, MemberRepository members,
            MemberKiwoomConnectionRepository connections, MemberCredentialProtection protection, MemberLifecycle lifecycle) {
        this.service = new KiwoomCredential(settings.getAppKey(), settings.getSecretKey());
        this.members = members;
        this.connections = connections;
        this.protection = protection;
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
            var row = connections.findById(memberId).orElseThrow(KiwoomCredentialNotFoundException::new);
            var keys = protection.open(memberId, new ProtectedKeys(
                    row.getCredentialCiphertext(), row.getNonce(), row.getEncryptionKeyId()));
            if (service.appKey().equals(keys.appKey())) {
                throw new KiwoomCredentialNotFoundException();
            }
            return new KiwoomCredential(keys.appKey(), keys.secretKey(), new KiwoomCredential.MemberScope(memberId, version),
                    () -> members.connectionVersion(memberId).orElse(-1L) == version, lifecycle);
        });
    }
}
