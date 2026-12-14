package com.trade101.global.config;

import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.response.ApiResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class SecurityConfig {
    private static final PathPatternRequestMatcher MEMBER_API =
            PathPatternRequestMatcher.withDefaults().matcher("/api/me/**");

    private static final PathPatternRequestMatcher STOCK_DETAIL_API =
            PathPatternRequestMatcher.withDefaults().matcher("/api/stocks/detail-subscription/**");

    @Bean
    Clock memberClock() {
        return Clock.systemUTC();
    }

    @Bean
    PasswordEncoder memberPasswordEncoder() {
        return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    @Bean
    HttpSessionSecurityContextRepository memberSecurityContexts() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    HttpSessionCsrfTokenRepository memberCsrfTokens() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, HttpSessionSecurityContextRepository contexts,
            HttpSessionCsrfTokenRepository tokens, MemberSessionService sessions, ObjectMapper json) throws Exception {
        http.securityContext(config -> config.securityContextRepository(contexts))
                .csrf(config -> config.csrfTokenRepository(tokens))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .addFilterBefore(new MemberSessionFilter(sessions), CsrfFilter.class)
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) ->
                                writeError(response, json, ErrorCode.AUTH_REQUIRED))
                        .accessDeniedHandler((request, response, exception) ->
                                writeError(response, json, accessError(request, exception))))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(MEMBER_API, STOCK_DETAIL_API).authenticated()
                        .anyRequest().permitAll());
        return http.build();
    }

    private ErrorCode accessError(HttpServletRequest request, Exception exception) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if ((MEMBER_API.matches(request) || STOCK_DETAIL_API.matches(request))
                && (authentication == null || !(authentication.getPrincipal() instanceof MemberSessionService.Identity))) {
            return ErrorCode.AUTH_REQUIRED;
        }
        return exception instanceof CsrfException ? ErrorCode.CSRF_INVALID : ErrorCode.AUTH_REQUIRED;
    }

    private void writeError(HttpServletResponse response, ObjectMapper json, ErrorCode code) throws IOException {
        response.setStatus(code.getStatus().value());
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        json.writeValue(response.getOutputStream(), ApiResponse.fail(code, code.getMessage()));
    }

    private static final class MemberSessionFilter extends OncePerRequestFilter {
        private final MemberSessionService sessions;

        private MemberSessionFilter(MemberSessionService sessions) {
            this.sessions = sessions;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (request.getRequestURI().startsWith(request.getContextPath() + "/api/")) {
                var context = SecurityContextHolder.getContext();
                var authentication = context.getAuthentication();
                if (authentication != null && authentication.getPrincipal() instanceof MemberSessionService.Identity id
                        && !sessions.touch(id)) {
                    SecurityContextHolder.clearContext();
                    var session = request.getSession(false);
                    if (session != null) {
                        try {
                            session.invalidate();
                        } catch (IllegalStateException ignored) {
                            // 다른 요청이 같은 세션을 먼저 무효화할 수 있다.
                        }
                    }
                }
            }
            chain.doFilter(request, response);
        }
    }
}
