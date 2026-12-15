package com.trade101.global.sse;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.event.EventAudience;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class MemberSseController {
    private final SseTransport transport;
    private final SseMemberIdentity identity;
    private final SseConnectionRegistry registry;

    MemberSseController(SseTransport transport, ObjectProvider<SseMemberIdentity> identity,
            SseConnectionRegistry registry) {
        this.transport = transport;
        this.registry = registry;
        this.identity = identity.getIfAvailable(() -> request -> OptionalLong.empty());
    }

    @GetMapping(value = "/api/sse/member", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "회원 전용 실시간 이벤트 스트림", responses = {
        @ApiResponse(responseCode = "200", description = "해당 회원의 이벤트 스트림",
                content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE)),
        @ApiResponse(responseCode = "401", description = "회원 인증 필요",
                content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE)),
        @ApiResponse(responseCode = "409", description = "이미 회원 전용 스트림이 열려 있음",
                content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE)),
        @ApiResponse(responseCode = "500", description = "스트림 초기화 실패",
                content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE))
    })
    void stream(HttpServletRequest request, HttpServletResponse response) {
        try (var registration = registry.beginMemberRegistration()) {
            var owner = identity.authenticatedOwner(request)
                    .orElseThrow(() -> new BusinessException(ErrorCode.SSE_AUTHENTICATION_REQUIRED));
            String resume = request.getParameter("resume");
            if ("true".equals(request.getParameter("stockDetail")) && resume != null) {
                UUID previous;
                try {
                    previous = UUID.fromString(resume);
                } catch (IllegalArgumentException failure) {
                    throw new BusinessException(ErrorCode.INVALID_INPUT);
                }
                registry.replaceMemberStream(owner, previous);
            }
            transport.open(request, response, EventAudience.member(owner.memberId()), owner, registration,
                    identity.streamAuthorization(request));
        }
    }
}
