package com.trade101.domain.member.service;

import com.trade101.domain.member.entity.Member;
import com.trade101.domain.member.repository.MemberKiwoomConnectionRepository;
import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class MemberLoginService {
    public record Login(long memberId, long authVersion, String connectionStatus, boolean showOnboarding) {
    }

    private final MemberRepository members;
    private final MemberKiwoomConnectionRepository connections;
    private final PasswordEncoder passwords;
    private final TransactionTemplate tx;
    private final MemberRateLimiter limits;
    private final Clock clock;
    private final String dummyHash;

    public MemberLoginService(MemberRepository members, MemberKiwoomConnectionRepository connections,
            PasswordEncoder passwords, TransactionTemplate tx, MemberRateLimiter limits, Clock clock) {
        this.members = members;
        this.connections = connections;
        this.passwords = passwords;
        this.tx = tx;
        this.limits = limits;
        this.clock = clock;
        this.dummyHash = passwords.encode(java.util.UUID.randomUUID().toString());
    }

    public Login login(String email, String password, String ip) {
        String lookup;
        try {
            lookup = MemberEmail.parse(email).lookup();
        } catch (BusinessException exception) {
            throw invalid();
        }
        Runnable success = limits.login(lookup, ip);
        Member member = members.findByEmailLookup(lookup).orElse(null);
        boolean verified = member != null && member.verified();
        String hash = verified ? member.getPasswordHash() : dummyHash;
        if (password == null || password.length() > 256 || !passwords.matches(password, hash) || !verified) {
            throw invalid();
        }
        Login login = tx.execute(status -> {
            Member current = members.lockById(member.getId()).orElseThrow(this::invalid);
            if (member.getAuthVersion() != current.getAuthVersion()) {
                throw invalid();
            }
            String connection = connectionStatus(current.getId());
            boolean first = current.recordLogin(clock.instant());
            return new Login(current.getId(), current.getAuthVersion(), connection, first && "DISCONNECTED".equals(connection));
        });
        success.run();
        return login;
    }

    public String connectionStatus(long memberId) {
        return connections.existsById(memberId) ? "CONNECTED" : "DISCONNECTED";
    }

    private BusinessException invalid() {
        return new BusinessException(ErrorCode.AUTH_INVALID_CREDENTIALS);
    }
}
