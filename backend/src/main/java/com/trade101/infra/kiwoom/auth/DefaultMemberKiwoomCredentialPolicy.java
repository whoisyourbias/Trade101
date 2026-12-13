package com.trade101.infra.kiwoom.auth;

import com.trade101.domain.member.gateway.MemberCredentialProtection;
import com.trade101.domain.member.gateway.MemberKiwoomCredentialPolicy;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import java.security.MessageDigest;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("!local")
public class DefaultMemberKiwoomCredentialPolicy implements MemberKiwoomCredentialPolicy {
    private final KiwoomProperties settings;
    private final MemberCredentialProtection protection;

    public DefaultMemberKiwoomCredentialPolicy(KiwoomProperties settings, MemberCredentialProtection protection) {
        this.settings = settings;
        this.protection = protection;
    }

    @Override
    public boolean conflictsWithService(String appKey) {
        return MessageDigest.isEqual(protection.fingerprint(appKey), protection.fingerprint(settings.getAppKey()));
    }
}
