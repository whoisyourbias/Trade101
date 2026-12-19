package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.trade101.domain.stock.gateway.MarketDataGateway;
import com.trade101.domain.stock.gateway.MarketDataGateway.Direction;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.adapter.KiwoomMarketDataAdapter;
import com.trade101.infra.kiwoom.adapter.KiwoomPopularStockAdapter;
import com.trade101.infra.kiwoom.adapter.KiwoomStockMasterAdapter;
import com.trade101.infra.kiwoom.api.stock.KiwoomStockApi;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.client.KiwoomRateLimiter;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import com.trade101.infra.kiwoom.config.KiwoomConfig;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import com.trade101.infra.kiwoom.support.KiwoomStubServer;
import com.trade101.infra.kiwoom.support.KiwoomTestTime;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("국내 모의투자 주식기본정보 조회")
class KiwoomMarketDataAdapterTest {
    private static final long FIRST_MEMBER = 11L;
    private static final long SECOND_MEMBER = 12L;
    private static final String STOCK_CODE = "005930_NX";
    private static final KiwoomCredential FIRST_KEY = new KiwoomCredential("member-one-app", "member-one-secret");
    private static final KiwoomCredential SECOND_KEY = new KiwoomCredential("member-two-app", "member-two-secret");

    private final KiwoomStubServer server = new KiwoomStubServer();
    private final KiwoomTestTime time = new KiwoomTestTime(Instant.EPOCH);
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final KiwoomCredentialProvider credentials = mock(KiwoomCredentialProvider.class);
    private MarketDataGateway gateway;
    private KiwoomStockApi api;

    KiwoomMarketDataAdapterTest() throws IOException {}

    @BeforeEach
    void setUp() {
        var properties = new KiwoomProperties();
        properties.setBaseUrl(server.baseUrl());
        var http = new KiwoomConfig(properties).kiwoomRestClient();
        // Keep the domestic mock-trading policy when directing the HTTP client to loopback.
        var limiter = new KiwoomRateLimiter(time::nanoTime, time::advance);
        var tokens = new KiwoomTokenProvider(new KiwoomAuthApi(http, limiter, mapper), time);
        api = new KiwoomStockApi(new KiwoomRestClient(http, limiter, mapper, tokens));
        gateway = new KiwoomMarketDataAdapter(credentials, api);
        when(credentials.getMemberCredential(FIRST_MEMBER)).thenReturn(FIRST_KEY);
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    @Test
    @DisplayName("공개 순위와 종목 마스터는 서비스 키를 사용하고 개인 조회는 회원마다 분리된다")
    void getPage_usesServiceToken_whenPublicDataAndMemberDataShareClient() {
        // given
        var service = new KiwoomCredential("service-app", "service-secret");
        when(credentials.getServiceCredential()).thenReturn(service);
        when(credentials.getMemberCredential(SECOND_MEMBER)).thenReturn(SECOND_KEY);
        enqueueToken("service-token");
        server.enqueue(200, """
                {"return_code":0,"list":[{"code":"005930","name":"삼성전자"}]}
                """, Map.of("cont-yn", "Y", "next-key", "next-page"));
        server.enqueue(200, "{\"return_code\":0,\"item_inq_rank\":[]}", Duration.ZERO);
        enqueueToken("first-token");
        server.enqueue(200, "{\"return_code\":0,\"cur_prc\":\"100\"}", Duration.ZERO);
        enqueueToken("second-token");
        server.enqueue(200, "{\"return_code\":0,\"cur_prc\":\"200\"}", Duration.ZERO);

        // when
        var page = new KiwoomStockMasterAdapter(api, credentials).getPage("0", Optional.empty());
        new KiwoomPopularStockAdapter(api, credentials).getRanking(Optional.empty(), null);
        gateway.getStockBasicInfo(FIRST_MEMBER, STOCK_CODE);
        gateway.getStockBasicInfo(SECOND_MEMBER, STOCK_CODE);

        // then
        assertThat(page.items()).singleElement().satisfies(stock -> {
            assertThat(stock.code()).isEqualTo("005930");
            assertThat(stock.name()).isEqualTo("삼성전자");
        });
        assertThat(page.nextKey()).contains("next-page");
        var requests = server.requests();
        assertThat(requests).hasSize(7);
        assertTokenRequest(requests.get(0), service);
        assertThat(requests.get(1).headers().getFirst("api-id")).isEqualTo("ka10099");
        assertThat(mapper.readTree(requests.get(1).body()).path("mrkt_tp").stringValue()).isEqualTo("0");
        assertThat(requests.get(2).headers().getFirst("api-id")).isEqualTo("ka00198");
        assertThat(requests.subList(1, 3)).allSatisfy(request ->
                assertThat(request.headers().getFirst("Authorization")).isEqualTo("Bearer service-token"));
        assertTokenRequest(requests.get(3), FIRST_KEY);
        assertStockRequest(requests.get(4), "first-token", STOCK_CODE);
        assertTokenRequest(requests.get(5), SECOND_KEY);
        assertStockRequest(requests.get(6), "second-token", STOCK_CODE);
    }

    @Test
    void issuesAndUsesEachMembersOwnToken() {
        when(credentials.getMemberCredential(SECOND_MEMBER)).thenReturn(SECOND_KEY);
        enqueueToken("first-token");
        server.enqueue(200, "{\"return_code\":0,\"cur_prc\":\"+181400\"}", Duration.ZERO);
        enqueueToken("second-token");
        server.enqueue(200, "{\"return_code\":0,\"cur_prc\":\"-91200\"}", Duration.ZERO);

        gateway.getStockBasicInfo(FIRST_MEMBER, STOCK_CODE);
        gateway.getStockBasicInfo(SECOND_MEMBER, "005930_AL");

        var requests = server.requests();
        assertThat(requests).hasSize(4);
        assertTokenRequest(requests.get(0), FIRST_KEY);
        assertStockRequest(requests.get(1), "first-token", STOCK_CODE);
        assertTokenRequest(requests.get(2), SECOND_KEY);
        assertStockRequest(requests.get(3), "second-token", "005930_AL");
        verify(credentials, never()).getServiceCredential();
    }

    @Test
    @DisplayName("토큰 발급과 시세 조회 요청 본문을 바이트 길이가 정해진 HTTP 메시지로 전송한다")
    void getStockBasicInfo_sendsContentLength_forTokenAndStockRequests() {
        // given
        enqueueToken("first-token");
        server.enqueue(200, "{\"return_code\":0,\"cur_prc\":\"+181400\"}", Duration.ZERO);

        // when
        gateway.getStockBasicInfo(FIRST_MEMBER, STOCK_CODE);

        // then
        assertThat(server.requests()).hasSize(2).allSatisfy(request -> {
            assertThat(request.headers().getFirst("Transfer-Encoding")).isNull();
            assertThat(request.headers().getFirst("Content-Length"))
                    .isEqualTo(Integer.toString(request.body().getBytes(StandardCharsets.UTF_8).length));
        });
    }

    @Test
    void limitsDomesticMockStockRequestsToOnePerSecondForTheSameAppKey() {
        enqueueToken("first-token");
        server.enqueue(200, "{\"return_code\":0,\"cur_prc\":\"+181400\"}", Duration.ZERO);
        server.enqueue(200, "{\"return_code\":0,\"cur_prc\":\"-91200\"}", Duration.ZERO);

        gateway.getStockBasicInfo(FIRST_MEMBER, STOCK_CODE);
        assertThat(server.requests()).hasSize(2);
        assertThat(time.instant()).isEqualTo(Instant.EPOCH);

        gateway.getStockBasicInfo(FIRST_MEMBER, STOCK_CODE);
        var requests = server.requests();
        assertThat(requests).hasSize(3);
        assertStockRequest(requests.get(1), "first-token", STOCK_CODE);
        assertStockRequest(requests.get(2), "first-token", STOCK_CODE);
        assertThat(time.instant()).isEqualTo(Instant.EPOCH.plusSeconds(1));
    }

    @Test
    void sendsNothingWhenMemberHasNoCredentials() {
        when(credentials.getMemberCredential(SECOND_MEMBER)).thenThrow(new KiwoomCredentialNotFoundException());

        var error = catchThrowableOfType(BusinessException.class,
                () -> gateway.getStockBasicInfo(SECOND_MEMBER, STOCK_CODE));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
        assertThat(server.requests()).isEmpty();
        verify(credentials, never()).getServiceCredential();
    }

    @ParameterizedTest
    @CsvSource({"+181400,181400,UP", "-91200,91200,DOWN", "0.00,0.00,UNSPECIFIED", "105.25,105.25,UNSPECIFIED"})
    void returnsRequestedCodePriceMagnitudeAndDirection(String rawPrice, String price, Direction direction) {
        enqueueToken("first-token");
        server.enqueue(200, """
                {"return_code":0,"stk_cd":"005930","cur_prc":"%s"}
                """.formatted(rawPrice), Duration.ZERO);

        var quote = gateway.getStockBasicInfo(FIRST_MEMBER, STOCK_CODE);

        assertThat(quote.stockCode()).isEqualTo(STOCK_CODE);
        assertThat(quote.currentPrice()).isEqualByComparingTo(price);
        assertThat(quote.direction()).isEqualTo(direction);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"return_code\":0}",
            "{\"return_code\":0,\"cur_prc\":null}",
            "{\"return_code\":0,\"cur_prc\":\"\"}",
            "{\"return_code\":0,\"cur_prc\":\"  \"}",
            "{\"return_code\":0,\"cur_prc\":\"not-a-price\"}",
            "{\"return_code\":0,\"cur_prc\":91200}"
    })
    void rejectsUnusablePrice(String response) {
        enqueueToken("first-token");
        server.enqueue(200, response, Duration.ZERO);

        var error = catchThrowableOfType(BusinessException.class,
                () -> gateway.getStockBasicInfo(FIRST_MEMBER, STOCK_CODE));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_UPSTREAM_ERROR);
        assertThat(error).hasMessage(ErrorCode.KIWOOM_UPSTREAM_ERROR.getMessage()).hasNoCause();
        assertThat(server.requests()).hasSize(2);
    }

    @Test
    @DisplayName("종목 마스터 응답에서 종목코드나 종목명이 비어 있는 행은 건너뛴다")
    void getPage_skipsRowsWithoutCodeOrName_blankRowsInList() {
        // given
        when(credentials.getServiceCredential()).thenReturn(FIRST_KEY);
        enqueueToken("service-token");
        server.enqueue(200, """
                {"return_code":0,"list":[
                  {"code":"005930","name":"삼성전자"},
                  {"code":"","name":"코드없음"},
                  {"code":"000660","name":"  "},
                  {"name":"코드필드없음"},
                  {"code":null,"name":"코드널"},
                  {"code":" 0015G0 ","name":" 그린광학 "}
                ]}
                """, Duration.ZERO);

        // when
        var page = new KiwoomStockMasterAdapter(api, credentials).getPage("10", Optional.empty());

        // then
        assertThat(page.items()).extracting(stock -> stock.code() + ":" + stock.name())
                .containsExactly("005930:삼성전자", "0015G0:그린광학");
        assertThat(page.nextKey()).isEmpty();
    }

    @Test
    @DisplayName("종목 마스터 응답에 종목 리스트 배열이 없으면 키움 응답 오류로 처리한다")
    void getPage_throwsUpstreamError_listMissing() {
        // given
        when(credentials.getServiceCredential()).thenReturn(FIRST_KEY);
        enqueueToken("service-token");
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);

        // when
        var error = catchThrowableOfType(BusinessException.class,
                () -> new KiwoomStockMasterAdapter(api, credentials).getPage("0", Optional.empty()));

        // then
        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_UPSTREAM_ERROR);
    }

    private void enqueueToken(String token) {
        server.enqueue(200, """
                {"return_code":0,"token_type":"bearer","token":"%s","expires_dt":"20261205120000"}
                """.formatted(token), Duration.ZERO);
    }

    private void assertTokenRequest(KiwoomStubServer.Request request, KiwoomCredential key) {
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/oauth2/token");
        assertThat(request.headers().getFirst("Authorization")).isNull();
        assertThat(mapper.readTree(request.body())).isEqualTo(mapper.valueToTree(Map.of(
                "grant_type", "client_credentials", "appkey", key.appKey(), "secretkey", key.secretKey())));
    }

    private void assertStockRequest(KiwoomStubServer.Request request, String token, String stockCode) {
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/api/dostk/stkinfo");
        assertThat(request.headers().getFirst("api-id")).isEqualTo("ka10001");
        assertThat(request.headers().getFirst("Authorization")).isEqualTo("Bearer " + token);
        assertThat(mapper.readTree(request.body())).isEqualTo(mapper.valueToTree(Map.of("stk_cd", stockCode)));
    }
}
