package com.trade101.global.sse;

import com.trade101.global.event.EventAudience;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PublicSseController {
    private final SseTransport transport;

    PublicSseController(SseTransport transport) {
        this.transport = transport;
    }

    @GetMapping(value = "/api/sse/public", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "공용 실시간 시세 스트림", responses = {
        @ApiResponse(responseCode = "200", description = "공용 시세 이벤트 스트림",
                content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE)),
        @ApiResponse(responseCode = "500", description = "스트림 초기화 실패",
                content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE))
    })
    void stream(HttpServletRequest request, HttpServletResponse response) {
        transport.open(request, response, EventAudience.service());
    }
}
