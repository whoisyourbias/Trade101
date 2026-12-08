package com.trade101.domain.member.service;

import com.trade101.domain.member.entity.MemberAuthLink.Purpose;
import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MemberSignupService {
    private final MemberRepository members;
    private final MemberAuthLinkService links;
    private final MemberRateLimiter limits;
    private final PasswordEncoder passwords;
    private final Clock clock;

    public MemberSignupService(MemberRepository members, MemberAuthLinkService links, MemberRateLimiter limits,
            PasswordEncoder passwords, Clock clock) {
        this.members = members;
        this.links = links;
        this.limits = limits;
        this.passwords = passwords;
        this.clock = clock;
    }

    @Transactional
    public void request(String email, String ip, boolean create) {
        MemberEmail address = MemberEmail.parse(email);
        limits.mail(Purpose.SIGNUP.name(), address.lookup(), ip);
        if (create) {
            members.createPending(address.delivery(), address.lookup());
        }
        members.lockByEmail(address.lookup()).filter(member -> !member.verified())
                .ifPresent(member -> links.issue(member, Purpose.SIGNUP));
    }

    public void confirm(String token, String password) {
        validatePassword(password);
        links.consume(token, Purpose.SIGNUP, member -> {
            if (member.verified()) {
                throw new BusinessException(ErrorCode.AUTH_LINK_INVALID);
            }
            member.verify(passwords.encode(password), clock.instant());
        });
    }

    static void validatePassword(String password) {
        if (password == null || password.length() > 256) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        int length = password.codePointCount(0, password.length());
        if (length < 15 || length > 128) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "비밀번호를 15~128자로 입력해 주세요.");
        }
    }
}
