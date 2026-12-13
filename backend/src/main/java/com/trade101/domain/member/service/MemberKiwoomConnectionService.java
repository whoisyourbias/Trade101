package com.trade101.domain.member.service;

import com.trade101.domain.member.dto.KiwoomConnectionResponse;
import com.trade101.domain.member.entity.Member;
import com.trade101.domain.member.entity.MemberKiwoomConnection;
import com.trade101.domain.member.gateway.KiwoomCredentialVerifier;
import com.trade101.domain.member.gateway.MemberCredentialProtection;
import com.trade101.domain.member.gateway.MemberKiwoomCredentialPolicy;
import com.trade101.domain.member.gateway.MemberCredentialProtection.Keys;
import com.trade101.domain.member.repository.MemberKiwoomConnectionRepository;
import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Service
public class MemberKiwoomConnectionService {
    public record ConnectionChanged(long memberId, long previousVersion) {
    }

    private final MemberKiwoomCredentialPolicy policy;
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
            ApplicationEventPublisher events, Clock clock, MemberKiwoomCredentialPolicy policy,
            @Value("${trade101.member.server-egress-ip}") String egressIp) {
        this.policy = policy;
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
        String status = connections.existsById(identity.memberId()) ? "CONNECTED" : "DISCONNECTED";
        log.debug("키움 자격증명 등록 상태 조회 memberId={} status={} serverEgressIpConfigured={} websocketStatusChecked=false",
                identity.memberId(), status, !egressIp.isBlank());
        return new KiwoomConnectionResponse(status, egressIp);
    }

    public void connect(Identity identity, String password, Keys keys) {
        String stage = "REAUTHENTICATE";
        log.info("키움 자격증명 연결 요청 memberId={} serverEgressIpConfigured={}",
                identity == null ? null : identity.memberId(), !egressIp.isBlank());
        try {
            long version = reauthenticate(identity, password);
            long memberId = identity.memberId();
            stage = "FINGERPRINT";
            byte[] fingerprint = protection.fingerprint(keys.appKey());
            stage = "AVAILABILITY";
            requireAvailable(keys, memberId, fingerprint);
            stage = "VERIFY_CREDENTIAL";
            verifier.verify(keys);
            stage = "ENCRYPT";
            var encrypted = protection.protect(memberId, keys);
            stage = "SAVE_CONNECTION";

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
            stage = "PUBLISH_CONNECTION_CHANGED";
            events.publishEvent(new ConnectionChanged(memberId, version));
            log.info("키움 자격증명 연결 완료 memberId={} websocketOpened=false", memberId);
        } catch (BusinessException failure) {
            log.warn("키움 자격증명 연결 실패 memberId={} stage={} errorCode={}",
                    identity == null ? null : identity.memberId(), stage, failure.getErrorCode());
            throw failure;
        } catch (RuntimeException failure) {
            // 예외 메시지와 원인에는 외부 응답이나 자격증명이 포함될 수 있다.
            log.error("키움 자격증명 연결 실패 memberId={} stage={} errorCode=INTERNAL_ERROR exceptionType={}",
                    identity == null ? null : identity.memberId(), stage, failure.getClass().getSimpleName());
            throw failure;
        }
    }

    public void disconnect(Identity identity, String password) {
        long version = reauthenticate(identity, password);
        long memberId = identity.memberId();
        lifecycle.ordered(memberId, () -> tx.execute(status -> {
            Member member = requireUnchanged(identity, version);
            connections.findById(memberId).ifPresent(connections::delete);
            member.advanceConnection();
            return null;
        }));
        events.publishEvent(new ConnectionChanged(memberId, version));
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
        if (policy.conflictsWithService(keys.appKey())) {
            log.warn("키움 자격증명 연결 충돌 memberId={} reason=SERVICE_APP_KEY", memberId);
            throw new BusinessException(ErrorCode.KIWOOM_CONNECTION_CONFLICT);
        }
        if (connections.existsByAppKeyFingerprintAndMemberIdNot(fingerprint, memberId)) {
            log.warn("키움 자격증명 연결 충돌 memberId={} reason=OTHER_MEMBER_APP_KEY", memberId);
            throw new BusinessException(ErrorCode.KIWOOM_CONNECTION_CONFLICT);
        }
    }
}
