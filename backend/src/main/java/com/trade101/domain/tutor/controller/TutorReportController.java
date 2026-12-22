package com.trade101.domain.tutor.controller;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.tutor.dto.LearningReportResponse;
import com.trade101.domain.tutor.service.LearningReportService;
import com.trade101.global.response.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(value = "/api/me/tutor/reports", produces = MediaType.APPLICATION_JSON_VALUE)
public class TutorReportController implements TutorReportApi {
    private final LearningReportService learningReportService;

    public TutorReportController(LearningReportService learningReportService) {
        this.learningReportService = learningReportService;
    }

    @Override
    @GetMapping("/latest")
    public ApiResponse<LearningReportResponse> findLatest(@AuthenticationPrincipal Identity identity) {
        return ApiResponse.ok(learningReportService.findLatest(identity.memberId()));
    }

    @Override
    @PostMapping
    public ApiResponse<LearningReportResponse> generate(@AuthenticationPrincipal Identity identity) {
        return ApiResponse.ok(learningReportService.generate(identity.memberId()));
    }

    @ModelAttribute
    private void disableCaching(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }
}
