package com.trade101.domain.tutor.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.dto.ConceptResponse;
import com.trade101.domain.tutor.dto.TutorHomeAreaResponse;
import com.trade101.domain.tutor.dto.TutorHomeResponse;
import com.trade101.domain.tutor.dto.TutorHomeTutorialResponse;
import com.trade101.domain.tutor.dto.TutorialStatus;
import com.trade101.domain.tutor.service.TutorHomeService;
import com.trade101.global.config.SecurityConfig;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;

@WebMvcTest(TutorHomeController.class)
@Import({SecurityConfig.class, TutorControllerTest.SecurityTestConfig.class})
class TutorHomeControllerTest {
    private static final String HOME = "/api/me/tutor/home";
    private final Identity identity = new Identity(7, 1, "session");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean MemberSessionService memberSessionService;
    @MockitoBean TutorHomeService tutorHomeService;

    @Test
    @DisplayName("세션의 회원 ID로만 조회하고 목록과 상태 외의 개인 정보나 학습 결과를 공개하지 않는다")
    void getTutorHome_returnsOnlyPublicFields_authenticatedMember() throws Exception {
        // given
        when(memberSessionService.touch(identity)).thenReturn(true);
        var lesson = new TutorHomeTutorialResponse("id", 1, "제목", "소개",
                List.of(new ConceptResponse("concept", "개념")), 5, TutorialStatus.COMPLETED);
        var area = new TutorHomeAreaResponse(LearningArea.BASIC, List.of(lesson));
        when(tutorHomeService.getTutorHome(7)).thenReturn(new TutorHomeResponse(List.of(area)));

        // when
        var result = mvc.perform(get(HOME).with(member()).param("memberId", "99").param("status", "INCOMPLETE"));

        // then
        var response = result.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.areas[0].tutorials[0].status").value("COMPLETED")).andReturn().getResponse();
        var body = json.readTree(response.getContentAsString());
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("success", "data", "error");
        assertThat(body.path("error").isNull()).isTrue();
        assertThat(body.path("data").propertyNames()).containsExactly("areas");
        assertThat(body.at("/data/areas/0").propertyNames()).containsExactlyInAnyOrder("area", "tutorials");
        var tutorial = body.at("/data/areas/0/tutorials/0");
        assertThat(tutorial.propertyNames()).containsExactlyInAnyOrder(
                "id", "order", "title", "description", "concepts", "estimatedMinutes", "status");
        assertThat(tutorial.at("/concepts/0").propertyNames()).containsExactlyInAnyOrder("id", "name");
        verify(tutorHomeService).getTutorHome(7);
        verifyNoMoreInteractions(tutorHomeService);
    }

    @Test
    @DisplayName("로그인하지 않았거나 세션이 만료되면 홈을 조회하지 않고 인증 오류를 반환한다")
    void getTutorHome_requiresLogin_invalidSession() throws Exception {
        // given
        when(memberSessionService.touch(identity)).thenReturn(false);

        // when
        var anonymous = mvc.perform(get(HOME));
        var expired = mvc.perform(get(HOME).with(member()));

        // then
        for (var result : List.of(anonymous, expired)) {
            var response = result.andExpect(status().isUnauthorized()).andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED")).andReturn().getResponse();
            assertThat(json.readTree(response.getContentAsString()).path("data").isNull()).isTrue();
        }
        verifyNoInteractions(tutorHomeService);
    }

    @Test
    @DisplayName("조회 실패 응답에는 회원의 수업, 예외 원문이나 임의의 진행 상태가 없다")
    @ExtendWith(OutputCaptureExtension.class)
    void getTutorHome_returnsInternalError_lookupFailure(CapturedOutput output) throws Exception {
        // given
        when(memberSessionService.touch(identity)).thenReturn(true);
        when(tutorHomeService.getTutorHome(7)).thenThrow(new IllegalStateException("private failure"));

        // when
        var result = mvc.perform(get(HOME).with(member()));

        // then
        var response = result.andExpect(status().isInternalServerError())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR")).andReturn().getResponse();
        assertThat(json.readTree(response.getContentAsString()).path("data").isNull()).isTrue();
        assertThat(response.getContentAsString()).doesNotContain("private failure");
        assertThat(output.getAll()).contains("IllegalStateException", "/api/me/tutor/home")
                .doesNotContain("private failure");
    }

    private RequestPostProcessor member() {
        return authentication(new UsernamePasswordAuthenticationToken(identity, null, List.of()));
    }
}
