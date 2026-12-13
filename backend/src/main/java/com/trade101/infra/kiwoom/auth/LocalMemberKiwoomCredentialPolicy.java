package com.trade101.infra.kiwoom.auth;

import com.trade101.domain.member.gateway.MemberKiwoomCredentialPolicy;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("local")
public class LocalMemberKiwoomCredentialPolicy implements MemberKiwoomCredentialPolicy {
    @Override
    public boolean conflictsWithService(String appKey) {
        return false;
    }
}
