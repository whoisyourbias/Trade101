package com.trade101.domain.tutor.controller;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.tutor.dto.TutorHomeResponse;
import com.trade101.domain.tutor.service.TutorHomeService;
import com.trade101.global.response.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class TutorHomeController implements TutorHomeApi {
    private final TutorHomeService tutorHomeService;

    public TutorHomeController(TutorHomeService tutorHomeService) {
        this.tutorHomeService = tutorHomeService;
    }

    @Override
    @GetMapping(value = "/api/me/tutor/home", produces = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<TutorHomeResponse> getTutorHome(@AuthenticationPrincipal Identity identity) {
        return ApiResponse.ok(tutorHomeService.getTutorHome(identity.memberId()));
    }

    @ModelAttribute
    private void disableCaching(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }
}
