package com.trade101.infra.kiwoom.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredential.MemberScope;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.TransientDataAccessResourceException;

@ExtendWith(OutputCaptureExtension.class)
class KiwoomMemberRealtimeAdapterTest {
    private static final String REJECTED = """
            {"trnm":"LOGIN","return_code":3,"return_msg":"CODE=8005"}
            """;
    private static final String ACCEPTED = """
            {"trnm":"LOGIN","return_code":0}
            """;
    private static final Instant EXPIRY = Instant.EPOCH.plusSeconds(3600);

    private final HttpClient http = mock(HttpClient.class);
    private final WebSocket.Builder builder = mock(WebSocket.Builder.class);
    private final KiwoomAuthApi auth = mock(KiwoomAuthApi.class);
    private final KiwoomCredentialProvider credentials = mock(KiwoomCredentialProvider.class);
    private final KiwoomCredential credential = new KiwoomCredential("demo", "secret", new MemberScope(1, 1), () -> true);
    private final AtomicBoolean current = new AtomicBoolean(true);
    private final AtomicBoolean stateLookupFails = new AtomicBoolean();
    private final BlockingQueue<Socket> opened = new LinkedBlockingQueue<>();
    private final BlockingQueue<Throwable> ended = new LinkedBlockingQueue<>();

    @Test
    @DisplayName("확인된 토큰 오류는 한 번 갱신하고 새 토큰으로 구독한다")
    void open_registersWithFreshToken_whenLoginTokenIsRejected() throws Exception {
        // given
        var adapter = adapter();
        when(auth.issue(credential)).thenReturn(new AccessToken("first-token", EXPIRY),
                new AccessToken("replacement-token", EXPIRY));

        // when
        try (var stream = open(adapter)) {
            var first = nextSocket();
            assertThat(first.nextFrame()).contains("first-token");
            first.reply(REJECTED);
            var second = nextSocket();
            assertThat(second.nextFrame()).contains("replacement-token");
            second.reply(ACCEPTED);

            // then
            assertThat(second.nextFrame()).contains("\"trnm\":\"REG\"");
            assertThat(ended).isEmpty();
        }
    }

    @Test
    @DisplayName("원인을 판별할 수 없는 로그인 거절은 알림 한 번과 다음 시도의 새 토큰으로 이어진다")
    void open_discardsOnlyRejectedToken_whenLoginCauseIsUnknown(CapturedOutput output) throws Exception {
        // given
        var adapter = adapter();
        when(auth.issue(credential)).thenReturn(new AccessToken("first-token", EXPIRY),
                new AccessToken("replacement-token", EXPIRY));

        // when
        try (var stream = open(adapter)) {
            var first = nextSocket();
            assertThat(first.nextFrame()).contains("first-token");
            first.reply("{\"trnm\":\"LOGIN\",\"return_code\":3,\"return_msg\":\"private-upstream-message\"}");
            assertEnd(ErrorCode.KIWOOM_UPSTREAM_ERROR);
        }

        // then
        assertThat(output.getAll()).contains("키움 회원 WebSocket 실패 memberId=1",
                        "reason=Authentication rejected", "loginRejection=UNKNOWN", "errorCode=KIWOOM_UPSTREAM_ERROR")
                .doesNotContain("first-token", "replacement-token", "private-upstream-message");
        assertThat(opened).isEmpty();
        assertThat(ended).isEmpty();
        try (var retry = open(adapter)) {
            assertThat(nextSocket().nextFrame()).contains("replacement-token");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("토큰 갱신 중 세션 종료와 확인된 무효 키를 각각 전달하고 로그인 프레임을 보류한다")
    void open_stopsBeforeRetryLogin_whenSessionEndsOrCredentialsAreInvalid(boolean revoke) throws Exception {
        // given
        var adapter = adapter();
        var issuing = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        when(auth.issue(credential)).thenReturn(new AccessToken("first-token", EXPIRY)).thenAnswer(call -> {
            issuing.countDown();
            assertThat(resume.await(5, TimeUnit.SECONDS)).isTrue();
            if (!revoke) {
                throw new BusinessException(ErrorCode.KIWOOM_CREDENTIAL_INVALID);
            }
            return new AccessToken("replacement-token", EXPIRY);
        });

        // when
        try (var stream = open(adapter)) {
            var first = nextSocket();
            assertThat(first.nextFrame()).contains("first-token");
            first.reply(REJECTED);
            var retry = nextSocket();
            assertThat(issuing.await(5, TimeUnit.SECONDS)).isTrue();
            if (revoke) {
                current.set(false);
            }
            resume.countDown();

            // then
            assertEnd(revoke ? ErrorCode.AUTH_REQUIRED : ErrorCode.KIWOOM_CREDENTIAL_INVALID);
            assertThat(retry.frames()).isEmpty();
            assertThat(ended).isEmpty();
        } finally {
            resume.countDown();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("갱신 시작 또는 재등록 전 상태 조회에 실패하면 구독을 한 번 종료한다")
    void open_reportsRetryableFailure_whenStateLookupFailsDuringRefresh(boolean beforeReconnect) throws Exception {
        // given
        var adapter = adapter();
        when(auth.issue(credential)).thenReturn(new AccessToken("first-token", EXPIRY),
                new AccessToken("replacement-token", EXPIRY));

        // when
        try (var stream = open(adapter)) {
            var first = nextSocket();
            assertThat(first.nextFrame()).contains("first-token");
            stateLookupFails.set(beforeReconnect);
            first.reply(REJECTED);
            if (!beforeReconnect) {
                var retry = nextSocket();
                assertThat(retry.nextFrame()).contains("replacement-token");
                stateLookupFails.set(true);
                retry.reply(ACCEPTED);
            }

            // then
            assertEnd(ErrorCode.KIWOOM_UPSTREAM_ERROR);
            stateLookupFails.set(false);
            first.reply(REJECTED);
            assertThat(ended).isEmpty();
            assertThat(opened).isEmpty();
        }
    }

    private KiwoomMemberRealtimeAdapter adapter() {
        when(credentials.getMemberCredential(1L)).thenReturn(credential);
        when(http.newWebSocketBuilder()).thenReturn(builder);
        when(builder.connectTimeout(any())).thenReturn(builder);
        when(builder.buildAsync(any(), any())).thenAnswer(call -> {
            WebSocket.Listener listener = call.getArgument(1);
            var transport = mock(WebSocket.class);
            var frames = new LinkedBlockingQueue<String>();
            when(transport.sendText(any(), anyBoolean())).thenAnswer(send -> {
                frames.add(send.getArgument(0).toString());
                return CompletableFuture.completedFuture(transport);
            });
            when(transport.sendClose(anyInt(), any())).thenReturn(CompletableFuture.completedFuture(transport));
            listener.onOpen(transport);
            opened.add(new Socket(listener, transport, frames));
            return CompletableFuture.completedFuture(transport);
        });
        var tokens = new KiwoomTokenProvider(auth, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        return new KiwoomMemberRealtimeAdapter(credentials, tokens, http);
    }

    private com.trade101.domain.stock.gateway.MemberRealtimeGateway.Subscription open(KiwoomMemberRealtimeAdapter adapter) {
        return adapter.open(1, 1, List.of("005930"), () -> {
            if (stateLookupFails.get()) {
                throw new TransientDataAccessResourceException("test database unavailable");
            }
            if (!current.get()) {
                throw new BusinessException(ErrorCode.AUTH_REQUIRED);
            }
        }, Supplier::get, event -> {}, ended::add);
    }

    private Socket nextSocket() throws InterruptedException {
        Socket socket = opened.poll(5, TimeUnit.SECONDS);
        assertThat(socket).isNotNull();
        return socket;
    }

    private void assertEnd(ErrorCode code) throws InterruptedException {
        assertThat(ended.poll(5, TimeUnit.SECONDS)).isInstanceOfSatisfying(BusinessException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(code));
    }

    private record Socket(WebSocket.Listener listener, WebSocket transport, BlockingQueue<String> frames) {
        void reply(String text) {
            listener.onText(transport, text, true);
        }

        String nextFrame() throws InterruptedException {
            return frames.poll(5, TimeUnit.SECONDS);
        }
    }
}
