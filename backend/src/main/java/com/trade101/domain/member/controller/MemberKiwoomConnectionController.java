package com.trade101.domain.member.controller;

import com.trade101.domain.member.dto.KiwoomConnectionRequests.ConnectRequest;
import com.trade101.domain.member.dto.KiwoomConnectionRequests.DisconnectRequest;
import com.trade101.domain.member.dto.KiwoomConnectionResponse;
import com.trade101.domain.member.gateway.MemberCredentialProtection.Keys;
import com.trade101.domain.member.service.MemberKiwoomConnectionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.global.response.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/me/kiwoom-connection")
public class MemberKiwoomConnectionController {
    private final MemberKiwoomConnectionService connections;

    public MemberKiwoomConnectionController(MemberKiwoomConnectionService connections) {
        this.connections = connections;
    }

    @GetMapping
    public ApiResponse<KiwoomConnectionResponse> status(@AuthenticationPrincipal Identity identity,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(connections.get(identity));
    }

    @PutMapping
    public ApiResponse<Map<String, String>> connect(@AuthenticationPrincipal Identity identity,
            @Valid @RequestBody ConnectRequest request) {
        connections.connect(identity, request.currentPassword(), new Keys(request.appKey(), request.secretKey()));
        return ApiResponse.ok(Map.of("status", "CONNECTED"));
    }

    @PostMapping("/disconnect")
    public ApiResponse<Map<String, String>> disconnect(@AuthenticationPrincipal Identity identity,
            @Valid @RequestBody DisconnectRequest request) {
        connections.disconnect(identity, request.currentPassword());
        return ApiResponse.ok(Map.of("status", "DISCONNECTED"));
    }
}
