package com.trade101.domain.member.service;

import com.trade101.domain.member.entity.Member;
import com.trade101.domain.member.entity.MemberAuthLink.Purpose;
import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PasswordResetService {
    public record PasswordReset(long memberId) {
    }

    private final ApplicationEventPublisher events;
    private final MemberRepository members;
    private final MemberAuthLinkService links;
    private final MemberRateLimiter limits;
    private final PasswordEncoder passwords;

    public PasswordResetService(MemberRepository members, MemberAuthLinkService links, MemberRateLimiter limits,
            PasswordEncoder passwords, ApplicationEventPublisher events) {
        this.events = events;
        this.members = members;
        this.links = links;
        this.limits = limits;
        this.passwords = passwords;
    }

    @Transactional
    public void request(String email, String ip) {
        MemberEmail address = MemberEmail.parse(email);
        limits.mail(Purpose.PASSWORD_RESET.name(), address.lookup(), ip);
        members.lockByEmail(address.lookup()).filter(Member::verified)
                .ifPresent(member -> links.issue(member, Purpose.PASSWORD_RESET));
    }

    public void confirm(String token, String password) {
        MemberSignupService.validatePassword(password);
        long memberId = links.consume(token, Purpose.PASSWORD_RESET, member -> {
            if (!member.verified()) {
                throw new BusinessException(ErrorCode.AUTH_LINK_INVALID);
            }
            member.resetPassword(passwords.encode(password));
        });
        events.publishEvent(new PasswordReset(memberId));
    }
}
