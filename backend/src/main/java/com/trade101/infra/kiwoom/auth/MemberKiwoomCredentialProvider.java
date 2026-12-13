package com.trade101.infra.kiwoom.auth;

import com.trade101.domain.member.gateway.MemberCredentialProtection;
import com.trade101.domain.member.gateway.MemberKiwoomCredentialPolicy;
import com.trade101.domain.member.gateway.MemberCredentialProtection.ProtectedKeys;
import com.trade101.domain.member.repository.MemberKiwoomConnectionRepository;
import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.domain.member.service.MemberLifecycle;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@Profile("!local")
public class MemberKiwoomCredentialProvider implements KiwoomCredentialProvider {
    private final MemberKiwoomCredentialPolicy policy;
    private final KiwoomCredential service;
    private final MemberRepository members;
    private final MemberKiwoomConnectionRepository connections;
    private final MemberCredentialProtection protection;
    private final MemberLifecycle lifecycle;

    public MemberKiwoomCredentialProvider(KiwoomProperties settings, MemberRepository members,
            MemberKiwoomConnectionRepository connections, MemberCredentialProtection protection,
            MemberLifecycle lifecycle, MemberKiwoomCredentialPolicy policy) {
        this.policy = policy;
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
            throw unavailable(memberId, "MEMBER_ID_MISSING");
        }
        return lifecycle.ordered(memberId, () -> {
            long version = members.connectionVersion(memberId).orElseThrow(() -> unavailable(memberId, "MEMBER_NOT_FOUND"));
            var row = connections.findById(memberId).orElseThrow(() -> unavailable(memberId, "CONNECTION_NOT_FOUND"));
            var keys = protection.open(memberId, new ProtectedKeys(
                    row.getCredentialCiphertext(), row.getNonce(), row.getEncryptionKeyId()));
            if (policy.conflictsWithService(keys.appKey())) {
                throw unavailable(memberId, "SERVICE_APP_KEY_CONFLICT");
            }
            return new KiwoomCredential(keys.appKey(), keys.secretKey(), new KiwoomCredential.MemberScope(memberId, version),
                    () -> members.connectionVersion(memberId).orElse(-1L) == version, lifecycle);
        });
    }

    private KiwoomCredentialNotFoundException unavailable(Long memberId, String reason) {
        log.warn("키움 회원 자격증명 조회 거부 memberId={} reason={}", memberId, reason);
        return new KiwoomCredentialNotFoundException();
    }
}
