package com.trade101.domain.member.service;

import com.trade101.domain.member.dto.KiwoomConnectionResponse;
import com.trade101.domain.member.entity.Member;
import com.trade101.domain.member.entity.MemberKiwoomConnection;
import com.trade101.domain.member.gateway.KiwoomCredentialVerifier;
import com.trade101.domain.member.gateway.MemberCredentialProtection;
import com.trade101.domain.member.gateway.MemberCredentialProtection.Keys;
import com.trade101.domain.member.repository.MemberKiwoomConnectionRepository;
import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class MemberKiwoomConnectionService {
    public record ConnectionChanged(long memberId, long previousVersion) {
    }

    private final MemberRepository members;
    private final MemberKiwoomConnectionRepository connections;
    private final KiwoomCredentialVerifier verifier;
    private final MemberCredentialProtection protection;
    private final MemberSessionService sessions;
    private final MemberLifecycle lifecycle;
    private final MemberRateLimiter limits;
    private final PasswordEncoder passwords;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final String egressIp;

    public MemberKiwoomConnectionService(MemberRepository members, MemberKiwoomConnectionRepository connections,
            KiwoomCredentialVerifier verifier, MemberCredentialProtection protection, MemberSessionService sessions,
            MemberLifecycle lifecycle, MemberRateLimiter limits, PasswordEncoder passwords, TransactionTemplate tx,
            ApplicationEventPublisher events, Clock clock, @Value("${trade101.member.server-egress-ip}") String egressIp) {
        this.members = members;
        this.connections = connections;
        this.verifier = verifier;
        this.protection = protection;
        this.sessions = sessions;
        this.lifecycle = lifecycle;
        this.limits = limits;
        this.passwords = passwords;
        this.tx = tx;
        this.events = events;
        this.clock = clock;
        this.egressIp = egressIp;
    }

    public KiwoomConnectionResponse get(Identity identity) {
        sessions.requireCurrent(identity);
        return new KiwoomConnectionResponse(connections.existsById(identity.memberId()) ? "CONNECTED" : "DISCONNECTED", egressIp);
    }

    public void connect(Identity identity, String password, Keys keys) {
        long version = reauthenticate(identity, password);
        long memberId = identity.memberId();
        byte[] fingerprint = protection.fingerprint(keys.appKey());
        requireAvailable(keys, memberId, fingerprint);
        verifier.verify(keys);
        var encrypted = protection.protect(memberId, keys);

        try {
            lifecycle.ordered(memberId, () -> tx.execute(status -> {
                Member member = requireUnchanged(identity, version);
                requireAvailable(keys, memberId, fingerprint);
                var connection = connections.findById(memberId).orElseGet(() -> new MemberKiwoomConnection(memberId));
                connection.replace(fingerprint, encrypted.ciphertext(), encrypted.nonce(), encrypted.keyId(), clock.instant());
                connections.saveAndFlush(connection);
                sessions.requireCurrent(identity);
                member.advanceConnection();
                return null;
            }));
        } catch (DataIntegrityViolationException exception) {
            throw new BusinessException(ErrorCode.KIWOOM_CONNECTION_CONFLICT);
        }
        events.publishEvent(new ConnectionChanged(memberId, version));
    }

    public void disconnect(Identity identity, String password) {
        long version = reauthenticate(identity, password);
        long memberId = identity.memberId();
        boolean removed = Boolean.TRUE.equals(lifecycle.ordered(memberId, () -> tx.execute(status -> {
            Member member = requireUnchanged(identity, version);
            var connection = connections.findById(memberId);
            if (connection.isEmpty()) {
                return false;
            }
            connections.delete(connection.get());
            member.advanceConnection();
            return true;
        })));
        if (removed) {
            events.publishEvent(new ConnectionChanged(memberId, version));
        }
    }

    private long reauthenticate(Identity identity, String password) {
        sessions.requireCurrent(identity);
        Runnable success = limits.reauth(identity.memberId());
        Member member = members.findById(identity.memberId())
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_REQUIRED));
        if (member.getAuthVersion() != identity.authVersion()) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        if (!passwords.matches(password, member.getPasswordHash())) {
            throw new BusinessException(ErrorCode.REAUTHENTICATION_FAILED);
        }
        success.run();
        return member.getConnectionVersion();
    }

    private Member requireUnchanged(Identity identity, long version) {
        Member member = members.lockById(identity.memberId()).orElseThrow(() -> new BusinessException(ErrorCode.AUTH_REQUIRED));
        sessions.requireCurrent(identity);
        if (member.getConnectionVersion() != version) {
            throw new BusinessException(ErrorCode.KIWOOM_CONNECTION_CONFLICT);
        }
        return member;
    }

    private void requireAvailable(Keys keys, long memberId, byte[] fingerprint) {
        if (protection.conflictsWithService(keys.appKey())
                || connections.existsByAppKeyFingerprintAndMemberIdNot(fingerprint, memberId)) {
            throw new BusinessException(ErrorCode.KIWOOM_CONNECTION_CONFLICT);
        }
    }
}
