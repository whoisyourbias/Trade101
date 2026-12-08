package com.trade101.domain.member.controller;

import com.trade101.domain.member.dto.AuthRequests.ConfirmRequest;
import com.trade101.domain.member.dto.AuthRequests.EmailRequest;
import com.trade101.domain.member.dto.AuthRequests.LoginRequest;
import com.trade101.domain.member.dto.AuthSessionResponse;
import com.trade101.domain.member.dto.LoginResponse;
import com.trade101.domain.member.service.MemberLoginService;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.member.service.MemberSignupService;
import com.trade101.global.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.CookieClearingLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final MemberSignupService signup;
    private final MemberLoginService login;
    private final MemberSessionService sessions;
    private final HttpSessionSecurityContextRepository contexts;
    private final HttpSessionCsrfTokenRepository csrf;

    public AuthController(MemberSignupService signup, MemberLoginService login, MemberSessionService sessions,
            HttpSessionSecurityContextRepository contexts, HttpSessionCsrfTokenRepository csrf) {
        this.signup = signup;
        this.login = login;
        this.sessions = sessions;
        this.contexts = contexts;
        this.csrf = csrf;
    }

    @GetMapping("/csrf")
    public ApiResponse<Map<String, String>> csrf(CsrfToken token, HttpServletResponse response) {
        noStore(response);
        return ApiResponse.ok(Map.of("token", token.getToken(), "headerName", token.getHeaderName()));
    }

    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<Map<String, String>> signup(@Valid @RequestBody EmailRequest input, HttpServletRequest request) {
        signup.request(input.email(), request.getRemoteAddr(), true);
        return signupRequested();
    }

    @PostMapping("/email-verification/resend")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<Map<String, String>> resend(@Valid @RequestBody EmailRequest input, HttpServletRequest request) {
        signup.request(input.email(), request.getRemoteAddr(), false);
        return signupRequested();
    }

    @PostMapping("/email-verification/confirm")
    public ApiResponse<Map<String, String>> confirm(@Valid @RequestBody ConfirmRequest input) {
        signup.confirm(input.token(), input.password());
        return ApiResponse.ok(Map.of("message", "이메일 확인이 완료되었습니다. 로그인해 주세요."));
    }

    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(@Valid @RequestBody LoginRequest input, HttpServletRequest request,
            HttpServletResponse response) {
        noStore(response);
        var result = login.login(input.email(), input.password(), request.getRemoteAddr());
        Identity identity = sessions.open(request, result.memberId(), result.authVersion());
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(identity, null, java.util.List.of()));
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        csrf.saveToken(null, request, response);
        return ApiResponse.ok(new LoginResponse(true, Long.toString(result.memberId()), result.connectionStatus(),
                result.showOnboarding()));
    }

    @GetMapping("/session")
    public ApiResponse<AuthSessionResponse> session(@AuthenticationPrincipal Identity identity, HttpServletResponse response) {
        noStore(response);
        if (identity == null || !sessions.isCurrent(identity)) {
            return ApiResponse.ok(AuthSessionResponse.anonymous());
        }
        return ApiResponse.ok(new AuthSessionResponse(true, Long.toString(identity.memberId()),
                login.connectionStatus(identity.memberId())));
    }

    @PostMapping("/logout")
    public ApiResponse<Map<String, Boolean>> logout(@AuthenticationPrincipal Identity identity, HttpServletRequest request,
            HttpServletResponse response) {
        noStore(response);
        if (identity != null) {
            sessions.revoke(identity);
        }
        var session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        new CookieClearingLogoutHandler("JSESSIONID").logout(request, response, null);
        return ApiResponse.ok(Map.of("authenticated", false));
    }

    private ApiResponse<Map<String, String>> signupRequested() {
        return ApiResponse.ok(Map.of("message", "확인이 필요한 이메일이라면 가입 확인 메일을 보내드립니다."));
    }

    private void noStore(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }
}
