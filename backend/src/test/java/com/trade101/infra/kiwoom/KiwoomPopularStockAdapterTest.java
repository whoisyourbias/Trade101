package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.*;

import com.trade101.global.time.CollectionDeadline;
import com.trade101.domain.stock.gateway.PopularStockGateway.RankingReadTimeout;
import com.trade101.infra.kiwoom.adapter.KiwoomPopularStockAdapter;
import com.trade101.infra.kiwoom.api.stock.KiwoomStockApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.io.IOException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

class KiwoomPopularStockAdapterTest extends KiwoomBusinessTestSupport {
    KiwoomPopularStockAdapterTest() throws IOException {}

    @Test
    @DisplayName("순위 응답 한 건에서 기준 시점 주가와 등락률을 변환한다")
    void getRanking_mapsReferenceValues_whenKiwoomReturnsRanking() {
        // given
        var credentials = mock(KiwoomCredentialProvider.class);
        when(credentials.getServiceCredential()).thenReturn(credential);
        var adapter = new KiwoomPopularStockAdapter(new KiwoomStockApi(client), credentials);
        enqueueToken("unique-placeholder-token");
        server.enqueue(200, """
                {"return_code":0,"item_inq_rank":[
                  {"stk_cd":"005930","stk_nm":"삼성전자","bigd_rank":"01","past_curr_prc":"-70000",
                   "base_comp_chgr":"-1.41","prev_base_chgr":"0.00","dt":"20261206","tm":"100000"},
                  {"stk_cd":"000660","stk_nm":"SK하이닉스","bigd_rank":"02","past_curr_prc":"",
                   "base_comp_chgr":"invalid","dt":"20260230","tm":"100000"}]}
                """, Map.of("cont-yn", "Y", "next-key", "next"));
        server.enqueue(200, """
                {"return_code":9000,"return_msg":"unique-placeholder-token"}
                """, Duration.ZERO);

        // when
        var page = adapter.getRanking(Optional.empty(), deadline());
        var failure = catchThrowable(() -> adapter.getRanking(page.nextKey(), deadline()));

        // then
        assertThat(page.items()).hasSize(2);
        var first = page.items().get(0);
        assertThat(first.stockCode()).isEqualTo("005930");
        assertThat(first.rank()).isEqualTo(1);
        assertThat(first.referencePrice()).isEqualByComparingTo("70000");
        assertThat(first.baseChangeRatePercent()).isEqualByComparingTo("-1.41");
        assertThat(first.previousBaseChangeRatePercent()).isEqualByComparingTo("0");
        assertThat(first.referenceAt()).isEqualTo(LocalDateTime.parse("2026-12-06T10:00:00"));
        var missing = page.items().get(1);
        assertThat(missing.referencePrice()).isNull();
        assertThat(missing.baseChangeRatePercent()).isNull();
        assertThat(missing.previousBaseChangeRatePercent()).isNull();
        assertThat(missing.referenceAt()).isNull();
        assertThat(page.nextKey()).contains("next");
        assertThat(failure).isInstanceOf(KiwoomException.class)
                .hasMessageNotContaining("unique-placeholder-token");

        var requests = server.requests();
        assertThat(requests).hasSize(3);
        assertThat(requests.subList(1, 3)).allSatisfy(
                request -> assertThat(request.headers().getFirst("api-id")).isEqualTo("ka00198"));
        assertThat(mapper.readTree(requests.get(1).body()).path("qry_tp").stringValue()).isEqualTo("1");
        assertThat(requests.get(2).headers().getFirst("next-key")).isEqualTo("next");
        verify(credentials, times(2)).getServiceCredential();
        verifyNoMoreInteractions(credentials);
    }

    @Test
    @DisplayName("서비스 키로 여러 종목의 시세를 한 번에 요청하고 전일 대비 부호를 보존한다")
    void getQuotes_mapsRequestedQuotes_whenKiwoomReturnsPartialRows() {
        // given
        var credentials = mock(KiwoomCredentialProvider.class);
        when(credentials.getServiceCredential()).thenReturn(credential);
        var adapter = new KiwoomPopularStockAdapter(new KiwoomStockApi(client), credentials);
        enqueueToken("unique-placeholder-token");
        server.enqueue(200, """
                {"return_code":0,"atn_stk_infr":[
                  {"stk_cd":"005930","cur_prc":"-71000","pred_pre":"-1000","flu_rt":"-1.39"},
                  {"stk_cd":"000660","cur_prc":"","pred_pre":"0","flu_rt":"0.00"},
                  {"stk_cd":"111111","cur_prc":"","pred_pre":"","flu_rt":""},
                  {"stk_cd":"222222","cur_prc":"100"}]}
                """, Duration.ZERO);

        // when
        var quotes = adapter.getQuotes(List.of("005930", "000660", "111111"), deadline());

        // then
        assertThat(quotes).containsOnlyKeys("005930", "000660");
        assertThat(quotes.get("005930").currentPrice()).isEqualByComparingTo("71000");
        assertThat(quotes.get("005930").changeAmount()).isEqualByComparingTo("-1000");
        assertThat(quotes.get("005930").changeRatePercent()).isEqualByComparingTo("-1.39");
        assertThat(quotes.get("000660").currentPrice()).isNull();
        assertThat(quotes.get("000660").changeAmount()).isEqualByComparingTo("0");
        assertThat(quotes.get("000660").changeRatePercent()).isEqualByComparingTo("0");
        assertThat(server.requests()).hasSize(2);
        var request = server.requests().get(1);
        assertThat(request.headers().getFirst("api-id")).isEqualTo("ka10095");
        assertThat(mapper.readTree(request.body()).path("stk_cd").stringValue())
                .isEqualTo("005930|000660|111111");
    }

    @Test
    @DisplayName("인기 순위 응답 본문 읽기 시간 초과를 재시도 가능한 오류로 변환한다")
    void getRanking_throwsReadTimeout_whenBodyStallsAfterSuccessfulStatus() {
        // given
        var factory = new SimpleClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofMillis(500));
        var rankingHttp = RestClient.builder().baseUrl(server.baseUrl()).requestFactory(factory).build();
        var rankingClient = new KiwoomRestClient(rankingHttp, limiter, mapper, tokens);
        var credentials = mock(KiwoomCredentialProvider.class);
        when(credentials.getServiceCredential()).thenReturn(credential);
        var adapter = new KiwoomPopularStockAdapter(new KiwoomStockApi(rankingClient), credentials);
        var releaseBody = new CountDownLatch(1);
        enqueueToken("unique-placeholder-token");
        server.enqueue(200, """
                {"return_code":0,"item_inq_rank":[]}
                """, () -> {
            try {
                releaseBody.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
            }
        });

        // when
        Throwable failure;
        try {
            failure = catchThrowable(() -> adapter.getRanking(Optional.empty(), deadline()));
        } finally {
            releaseBody.countDown();
        }

        // then
        assertThat(failure).isInstanceOf(RankingReadTimeout.class).hasNoCause();
        assertThat(server.requests()).hasSize(2);
    }

    private static CollectionDeadline deadline() {
        return CollectionDeadline.after(Duration.ofSeconds(15), System::nanoTime);
    }
}
