package com.trade101.domain.tutor.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.tutor.dto.LearningReportResponse;
import com.trade101.domain.tutor.report.ReportNarrative;
import com.trade101.domain.tutor.report.ReportSnapshot;
import com.trade101.domain.tutor.service.LearningReportService;
import com.trade101.global.config.SecurityConfig;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@WebMvcTest(TutorReportController.class)
@Import({SecurityConfig.class, TutorControllerTest.SecurityTestConfig.class})
class TutorReportControllerTest {
    private static final String REPORTS = "/api/me/tutor/reports";
    private final Identity identity = new Identity(7, 1, "session");
    @Autowired MockMvc mvc;
    @MockitoBean MemberSessionService memberSessionService;
    @MockitoBean LearningReportService learningReportService;

    @Test
    @DisplayName("생성과 조회는 세션 회원의 같은 리포트를 공통 응답과 캐시 금지 헤더로 반환한다")
    void generate_returnsReport_authenticatedMember() throws Exception {
        // given
        when(memberSessionService.touch(identity)).thenReturn(true);
        var snapshot = new ReportSnapshot(Map.of(), new ReportSnapshot.Evaluation(null, null, null, List.of(), List.of()));
        var report = LearningReportResponse.from(Instant.parse("2026-12-22T00:00:00Z"), snapshot,
                new ReportNarrative("종합", "강점", "보완", null, "조언"));
        when(learningReportService.generate(7)).thenReturn(report);
        when(learningReportService.findLatest(7)).thenReturn(report);

        // when
        var generated = mvc.perform(post(REPORTS).with(member()).with(csrf()).param("memberId", "99"));
        var latest = mvc.perform(get(REPORTS + "/latest").with(member()));

        // then
        for (var result : List.of(generated, latest)) {
            result.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(jsonPath("$.success").value(true)).andExpect(jsonPath("$.error").isEmpty())
                    .andExpect(jsonPath("$.data.generatedAt").value("2026-12-22T00:00:00Z"))
                    .andExpect(jsonPath("$.data.sections.length()").value(4))
                    .andExpect(jsonPath("$.data.sections[0].key").value("SUMMARY"))
                    .andExpect(jsonPath("$.data.evaluation.concepts").isArray());
        }
        verify(learningReportService).generate(7);
        verify(learningReportService).findLatest(7);
    }

    @Test
    @DisplayName("저장된 리포트가 없으면 공통 형식의 404를 반환한다")
    void findLatest_returnsNotFound_noStoredReport() throws Exception {
        // given
        when(memberSessionService.touch(identity)).thenReturn(true);
        when(learningReportService.findLatest(7)).thenThrow(new BusinessException(ErrorCode.TUTOR_REPORT_NOT_FOUND));

        // when
        var result = mvc.perform(get(REPORTS + "/latest").with(member()));

        // then
        result.andExpect(status().isNotFound()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.success").value(false)).andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.error.code").value("TUTOR_REPORT_NOT_FOUND"));
    }

    @Test
    @DisplayName("생성 요청에 CSRF 토큰이 없으면 서비스를 호출하지 않고 403을 반환한다")
    void generate_rejectsRequest_missingCsrf() throws Exception {
        // given
        when(memberSessionService.touch(identity)).thenReturn(true);

        // when
        var result = mvc.perform(post(REPORTS).with(member()));

        // then
        result.andExpect(status().isForbidden()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.success").value(false)).andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.error.code").value("CSRF_INVALID"));
        verifyNoInteractions(learningReportService);
    }

    @Test
    @DisplayName("비회원과 만료된 세션은 생성·조회 시 인증 오류를 받고 서비스를 호출하지 않는다")
    void generate_requiresLogin_invalidSession() throws Exception {
        // given
        when(memberSessionService.touch(identity)).thenReturn(false);

        // when
        var results = List.of(mvc.perform(get(REPORTS + "/latest")),
                mvc.perform(post(REPORTS).with(csrf())),
                mvc.perform(get(REPORTS + "/latest").with(member())),
                mvc.perform(post(REPORTS).with(member()).with(csrf())));

        // then
        for (var result : results) {
            result.andExpect(status().isUnauthorized()).andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(jsonPath("$.success").value(false)).andExpect(jsonPath("$.data").isEmpty())
                    .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        }
        verifyNoInteractions(learningReportService);
    }

    @ParameterizedTest
    @EnumSource(value = ErrorCode.class, names = {"TUTOR_REPORT_NOT_ELIGIBLE", "TUTOR_REPORT_GENERATION_FAILED"})
    @DisplayName("발행 불가와 작성 실패는 정해진 상태 코드와 공통 오류 응답을 반환한다")
    void generate_returnsError_contractFailure(ErrorCode code) throws Exception {
        // given
        when(memberSessionService.touch(identity)).thenReturn(true);
        when(learningReportService.generate(7)).thenThrow(new BusinessException(code));

        // when
        var result = mvc.perform(post(REPORTS).with(member()).with(csrf()));

        // then
        result.andExpect(status().is(code.getStatus().value())).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.success").value(false)).andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.error.code").value(code.name()))
                .andExpect(jsonPath("$.error.message").value(code.getMessage()));
    }

    private RequestPostProcessor member() {
        return authentication(new UsernamePasswordAuthenticationToken(identity, null, List.of()));
    }
}
