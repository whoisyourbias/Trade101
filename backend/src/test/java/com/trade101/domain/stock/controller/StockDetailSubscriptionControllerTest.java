package com.trade101.domain.stock.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.service.StockDetailSelectionService;
import com.trade101.domain.stock.service.StockDetailChartService;
import com.trade101.global.config.SecurityConfig;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(StockDetailSubscriptionController.class)
@Import({SecurityConfig.class, StockDetailSubscriptionControllerTest.WebSecurity.class})
class StockDetailSubscriptionControllerTest {
    private static final String PATH = "/api/stocks/detail-subscription";
    private static final UUID EPOCH = UUID.fromString("8fefa324-eabd-4f62-a62c-5f31284c9482");
    private final Identity identity = new Identity(7, 1, "login");
    private final UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());

    @Autowired MockMvc mvc;
    @MockitoBean MemberSessionService sessions;
    @MockitoBean StockDetailSelectionService selections;
    @MockitoBean StockDetailChartService charts;

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebSecurity
    static class WebSecurity {}

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource
    @DisplayName("여섯 주기의 회원 선택은 공통 응답으로 접수 번호만 반환한다")
    void select_returnsOnlyConfirmation_authenticatedRequest(Interval interval) throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        when(selections.select(eq(identity), any())).thenReturn(CompletableFuture.completedFuture(null));

        // when
        var result = mvc.perform(put(PATH).with(authentication(auth)).with(csrf())
                .contentType("application/json").content(body().replace("DAY", interval.name()))).andExpect(request().asyncStarted()).andReturn();

        // then
        mvc.perform(asyncDispatch(result)).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.selectionVersion").value(1))
                .andExpect(jsonPath("$.data.currentPrice").doesNotExist());
    }

    @Test
    @DisplayName("권한 없는 변경을 막고 현재 세션의 선택만 해제한다")
    void remove_requiresSessionAndCsrf_authenticatedRequest() throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);

        // when / then
        mvc.perform(put(PATH).contentType("application/json").content(body()))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete(PATH).with(authentication(auth)).contentType("application/json").content(body()))
                .andExpect(status().isForbidden());
        mvc.perform(delete(PATH).with(authentication(auth)).with(csrf())
                .contentType("application/json").content(body())).andExpect(status().isOk());
        verify(selections).remove(identity, EPOCH, 1);
    }

    @Test
    @DisplayName("교체된 스트림의 요청은 별도 409 코드로 반환한다")
    void select_returnsStaleStreamCode_inactiveEpoch() throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        when(selections.select(eq(identity), any())).thenThrow(new BusinessException(ErrorCode.STOCK_DETAIL_STREAM_STALE));

        // when
        var result = mvc.perform(put(PATH).with(authentication(auth)).with(csrf())
                .contentType("application/json").content(body()));

        // then
        result.andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("STOCK_DETAIL_STREAM_STALE"));
    }

    @Test
    @DisplayName("과거 봉 제어 요청은 세션과 CSRF를 요구하고 데이터는 SSE에서만 보낸다")
    void history_requiresSessionAndCsrf_andReturnsOnlyConfirmation() throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        var path = PATH + "/history";
        String payload = """
                {"streamEpoch":"%s","selectionVersion":1,"syncVersion":3,"before":"2026-11-14"}
                """.formatted(EPOCH);

        // when / then
        mvc.perform(post(path).contentType("application/json").content(payload))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(path).with(authentication(auth)).contentType("application/json").content(payload))
                .andExpect(status().isForbidden());
        mvc.perform(post(path).with(authentication(auth)).with(csrf()).contentType("application/json").content(payload))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.selectionVersion").value(1))
                .andExpect(jsonPath("$.data.bars").doesNotExist());
        verify(charts).history(identity, EPOCH, 1, 3, LocalDate.parse("2026-11-14"));
    }

    @Test
    @DisplayName("지표 계산용 과거 조회는 날짜형과 시간형을 각각 계산용 조회로 넘기고 목적을 생략하면 표시용으로 처리한다")
    void history_routesContextPurpose_contextRequest() throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        var path = PATH + "/history";
        String dated = """
                {"streamEpoch":"%s","selectionVersion":1,"syncVersion":3,"before":"2026-10-01","purpose":"CONTEXT"}
                """.formatted(EPOCH);
        String timed = """
                {"streamEpoch":"%s","selectionVersion":1,"syncVersion":3,"beforeTime":"2026-12-14T00:00:00Z","purpose":"CONTEXT"}
                """.formatted(EPOCH);
        String display = """
                {"streamEpoch":"%s","selectionVersion":1,"syncVersion":3,"before":"2026-10-01","purpose":"DISPLAY"}
                """.formatted(EPOCH);

        // when
        for (String payload : List.of(dated, timed, display)) {
            mvc.perform(post(path).with(authentication(auth)).with(csrf()).contentType("application/json").content(payload))
                    .andExpect(status().isAccepted());
        }

        // then
        verify(charts).contextHistory(identity, EPOCH, 1, 3, LocalDate.parse("2026-10-01"));
        verify(charts).contextTickHistory(identity, EPOCH, 1, 3, java.time.Instant.parse("2026-12-14T00:00:00Z"));
        verify(charts).history(identity, EPOCH, 1, 3, LocalDate.parse("2026-10-01"));
    }

    @Test
    @DisplayName("1초봉 계산용 조회와 간극 보충 계산용 조회는 입력 오류로 거절한다")
    void history_rejectsContextPurpose_secondIntervalOrGap() throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        var path = PATH + "/history";
        when(charts.contextTickHistory(identity, EPOCH, 1, 3, java.time.Instant.parse("2026-12-14T00:00:00Z")))
                .thenThrow(new BusinessException(ErrorCode.INVALID_INPUT));
        String second = """
                {"streamEpoch":"%s","selectionVersion":1,"syncVersion":3,"beforeTime":"2026-12-14T00:00:00Z","purpose":"CONTEXT"}
                """.formatted(EPOCH);
        String gap = """
                {"streamEpoch":"%s","selectionVersion":1,"syncVersion":3,"gapId":"gap-1","purpose":"CONTEXT"}
                """.formatted(EPOCH);

        // when / then
        for (String payload : List.of(second, gap)) {
            mvc.perform(post(path).with(authentication(auth)).with(csrf()).contentType("application/json").content(payload))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = ErrorCode.class,
            names = {"INVALID_INPUT", "REALTIME_SUBSCRIPTION_NOT_READY", "STOCK_DETAIL_SELECTION_CONFLICT"})
    @DisplayName("검증 불가한 기간·구독 준비 중·선택 순서 충돌을 각각 응답 코드로 구별한다")
    void select_preservesValidationAndConflictCodes(ErrorCode code) throws Exception {
        when(sessions.touch(identity)).thenReturn(true);
        when(selections.select(eq(identity), any())).thenThrow(new BusinessException(code));

        mvc.perform(put(PATH).with(authentication(auth)).with(csrf())
                .contentType("application/json").content(body()))
                .andExpect(status().is(code.getStatus().value()))
                .andExpect(jsonPath("$.error.code").value(code.name()));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"LIVE", "UNSUPPORTED"})
    @DisplayName("폐지되거나 알 수 없는 주기는 상세 선택에 전달하지 않는다")
    void select_rejectsUnsupportedInterval(String interval) throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);

        // when / then
        mvc.perform(put(PATH).with(authentication(auth)).with(csrf()).contentType("application/json")
                .content(body().replace("DAY", interval)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        org.mockito.Mockito.verifyNoInteractions(selections);
    }

    private String body() {
        return """
                {"streamEpoch":"%s","selectionVersion":1,"stockCode":"005930","interval":"DAY","rangeMonths":1}
                """.formatted(EPOCH);
    }
}
