package com.trade101.domain.member.controller;

import com.trade101.domain.member.dto.AuthRequests.EmailRequest;
import com.trade101.domain.member.dto.AuthRequests.ResetRequest;
import com.trade101.domain.member.service.PasswordResetService;
import com.trade101.global.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth/password-reset")
public class PasswordResetController {
    private final PasswordResetService reset;

    public PasswordResetController(PasswordResetService reset) {
        this.reset = reset;
    }

    @PostMapping("/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<Map<String, String>> request(@Valid @RequestBody EmailRequest input,
            HttpServletRequest request) {
        reset.request(input.email(), request.getRemoteAddr());
        return ApiResponse.ok(Map.of("message", "확인된 이메일이라면 비밀번호 재설정 메일을 보내드립니다."));
    }

    @PostMapping("/confirm")
    public ApiResponse<Map<String, String>> confirm(@Valid @RequestBody ResetRequest input) {
        reset.confirm(input.token(), input.newPassword());
        return ApiResponse.ok(Map.of("message", "비밀번호를 바꿨습니다. 새 비밀번호로 로그인해 주세요."));
    }
}
