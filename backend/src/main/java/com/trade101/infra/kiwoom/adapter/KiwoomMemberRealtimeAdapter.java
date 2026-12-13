package com.trade101.infra.kiwoom.adapter;

import com.trade101.domain.stock.gateway.MemberRealtimeGateway;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.event.EventAudience;
import com.trade101.global.event.RealtimeEvent;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import com.trade101.infra.kiwoom.websocket.KiwoomWebSocketClient;
import com.trade101.infra.kiwoom.websocket.KiwoomWebSocketClient.LoginRejection;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Slf4j
@Component
public class KiwoomMemberRealtimeAdapter implements MemberRealtimeGateway {
    private static final URI MOCK_SOCKET = URI.create("wss://mockapi.kiwoom.com:10000/api/websocket");
    private final HttpClient http;
    private final KiwoomRealtimeAdapter parser = new KiwoomRealtimeAdapter();
    private final KiwoomCredentialProvider credentials;
    private final KiwoomTokenProvider tokens;

    @Autowired
    public KiwoomMemberRealtimeAdapter(KiwoomCredentialProvider credentials, KiwoomTokenProvider tokens) {
        this(credentials, tokens, HttpClient.newHttpClient());
    }

    KiwoomMemberRealtimeAdapter(KiwoomCredentialProvider credentials, KiwoomTokenProvider tokens, HttpClient http) {
        this.credentials = credentials;
        this.tokens = tokens;
        this.http = http;
    }

    @Override
    public Subscription open(long memberId, long connectionVersion, List<String> symbols, Runnable requireCurrent,
            FrameDispatch frameDispatch, Consumer<RealtimeEvent> events, Consumer<Throwable> ended) {
        log.info("키움 회원 WebSocket 연결 요청 memberId={} connectionVersion={}", memberId, connectionVersion);
        requireCurrent.run();
        var credential = currentCredential(memberId, connectionVersion);
        var stream = new MemberStream(memberId, credential, symbols, requireCurrent, frameDispatch, events, ended);
        stream.start(true);
        return stream;
    }

    private final class MemberStream implements Subscription {
        private final long memberId;
        private final KiwoomCredential credential;
        private final List<String> symbols;
        private final Runnable requireCurrent;
        private final FrameDispatch frameDispatch;
        private final Consumer<RealtimeEvent> events;
        private final Consumer<Throwable> ended;
        private final AtomicBoolean stopped = new AtomicBoolean();
        private final AtomicReference<KiwoomWebSocketClient> active = new AtomicReference<>();

        private MemberStream(long memberId, KiwoomCredential credential, List<String> symbols, Runnable requireCurrent,
                FrameDispatch frameDispatch, Consumer<RealtimeEvent> events, Consumer<Throwable> ended) {
            this.memberId = memberId;
            this.credential = credential;
            this.symbols = symbols;
            this.requireCurrent = requireCurrent;
            this.frameDispatch = frameDispatch;
            this.events = events;
            this.ended = ended;
        }

        private void start(boolean canRefresh) {
            requireCurrent.run();
            if (stopped.get()) {
                return;
            }
            var attempt = new Attempt(canRefresh);
            active.set(attempt.socket);
            if (stopped.get()) {
                closeSocket();
                return;
            }
            attempt.socket.connect();
            attempt.socket.authentication().thenAccept(ignored -> {
                try {
                    requireCurrent.run();
                    attempt.socket.register("1", "1", symbols, List.of("0B"))
                            .exceptionally(failure -> {
                                attempt.finish(LoginRejection.NONE);
                                return null;
                            });
                } catch (RuntimeException failure) {
                    attempt.failure.set(subscriptionFailure(failure));
                    attempt.finish(LoginRejection.NONE);
                }
            });
        }

        @Override
        public void close() {
            stopped.set(true);
            closeSocket();
        }

        private void closeSocket() {
            var socket = active.getAndSet(null);
            if (socket != null) {
                CompletableFuture.runAsync(socket::close);
            }
        }

        private void end(BusinessException failure) {
            if (stopped.compareAndSet(false, true)) {
                closeSocket();
                log.warn("키움 회원 WebSocket 연결 종료 memberId={} errorCode={}", memberId, failure.getErrorCode());
                ended.accept(failure);
            }
        }

        private final class Attempt implements KiwoomWebSocketClient.Events {
            private final boolean canRefresh;
            private final AtomicBoolean finished = new AtomicBoolean();
            private final AtomicReference<AccessToken> used = new AtomicReference<>();
            private final AtomicReference<BusinessException> failure = new AtomicReference<>();
            private final KiwoomWebSocketClient socket;

            private Attempt(boolean canRefresh) {
                this.canRefresh = canRefresh;
                this.socket = new KiwoomWebSocketClient(http, MOCK_SOCKET, this::token, Duration.ofSeconds(5),
                        this, transmission -> {
                            try {
                                return frameDispatch.send(transmission);
                            } catch (BusinessException rejected) {
                                failure.set(rejected);
                                return CompletableFuture.failedFuture(rejected);
                            }
                        });
            }

            private AccessToken token() {
                try {
                    requireCurrent.run();
                    var token = tokens.get(credential);
                    requireCurrent.run();
                    used.set(token);
                    return token;
                } catch (BusinessException rejected) {
                    failure.set(rejected);
                    throw rejected;
                }
            }

            @Override
            public void connected() {
                log.info("키움 회원 WebSocket 접속 완료 memberId={}", memberId);
            }

            @Override
            public void authenticated() {
                log.info("키움 회원 WebSocket LOGIN 완료 memberId={}", memberId);
            }

            @Override
            public void real(JsonNode message) {
                parser.convert(message, EventAudience.member(memberId)).events().forEach(events);
            }

            @Override
            public void closed(int status) {
                log.info("키움 회원 WebSocket 소켓 종료 memberId={} closeStatus={}", memberId, status);
                finish(LoginRejection.NONE);
            }

            @Override
            public void failed(KiwoomWebSocketClient.Failure rejected) {
                log.warn("키움 회원 WebSocket 실패 memberId={} reason={} loginRejection={}",
                        memberId, rejected.getMessage(), rejected.loginRejection());
                finish(rejected.loginRejection());
            }

            private void finish(LoginRejection rejection) {
                if (!finished.compareAndSet(false, true)) {
                    return;
                }
                // WebSocket 콜백이 놓이기 전에 새 소켓을 열거나 상위 종료 콜백을 호출하지 않는다.
                CompletableFuture.runAsync(() -> recoverOrEnd(rejection));
            }

            private void recoverOrEnd(LoginRejection rejection) {
                if (rejection != LoginRejection.NONE && used.get() != null) {
                    tokens.invalidate(credential, used.get());
                }
                if (stopped.get()) {
                    return;
                }
                if (rejection == LoginRejection.TOKEN_INVALID && canRefresh) {
                    log.info("키움 회원 WebSocket 토큰 갱신 후 재시도 memberId={}", memberId);
                    try {
                        start(false);
                        return;
                    } catch (RuntimeException failure) {
                        end(subscriptionFailure(failure));
                        return;
                    }
                }
                BusinessException cause = failure.get();
                end(cause != null ? cause : new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR));
            }
        }
    }

    private static BusinessException subscriptionFailure(RuntimeException failure) {
        return failure instanceof BusinessException business
                ? business : new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR);
    }

    private KiwoomCredential currentCredential(long memberId, long version) {
        try {
            var credential = credentials.getMemberCredential(memberId);
            if (credential.memberScope() != null && credential.memberScope().version() == version) {
                return credential;
            }
        } catch (KiwoomCredentialNotFoundException exception) {
            throw new BusinessException(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
        }
        throw new BusinessException(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
    }
}
