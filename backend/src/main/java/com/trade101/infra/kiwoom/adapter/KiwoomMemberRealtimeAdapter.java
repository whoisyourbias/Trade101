package com.trade101.infra.kiwoom.adapter;

import com.trade101.domain.stock.gateway.MemberRealtimeGateway;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.event.EventAudience;
import com.trade101.global.event.RealtimeEvent;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import com.trade101.infra.kiwoom.websocket.KiwoomWebSocketClient;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public class KiwoomMemberRealtimeAdapter implements MemberRealtimeGateway {
    private final HttpClient http = HttpClient.newHttpClient();
    private final KiwoomRealtimeAdapter parser = new KiwoomRealtimeAdapter();
    private static final URI MOCK_SOCKET = URI.create("wss://mockapi.kiwoom.com:10000/api/websocket");
    private final KiwoomCredentialProvider credentials;
    private final KiwoomTokenProvider tokens;

    public KiwoomMemberRealtimeAdapter(KiwoomCredentialProvider credentials, KiwoomTokenProvider tokens) {
        this.credentials = credentials;
        this.tokens = tokens;
    }

    @Override
    public Subscription open(long memberId, long connectionVersion, List<String> symbols, Runnable requireCurrent,
            FrameDispatch frameDispatch, Consumer<RealtimeEvent> events, Consumer<Throwable> ended) {
        var credential = currentCredential(memberId, connectionVersion);
        requireCurrent.run();
        var terminalFailure = new AtomicReference<BusinessException>();
        var socket = new KiwoomWebSocketClient(http, MOCK_SOCKET, () -> {
            try {
                requireCurrent.run();
                var token = tokens.get(credential);
                requireCurrent.run();
                return token;
            } catch (BusinessException failure) {
                terminalFailure.set(failure);
                throw failure;
            }
        }, Duration.ofSeconds(5), new KiwoomWebSocketClient.Events() {
            @Override
            public void real(JsonNode message) {
                parser.convert(message, EventAudience.member(memberId)).events().forEach(events);
            }

            @Override
            public void closed(int status) {
                ended.accept(failureOrUpstream(terminalFailure));
            }

            @Override
            public void failed(KiwoomWebSocketClient.Failure failure) {
                ended.accept(failureOrUpstream(terminalFailure));
            }
        }, transmission -> {
            try {
                return frameDispatch.send(transmission);
            } catch (BusinessException failure) {
                terminalFailure.set(failure);
                return CompletableFuture.failedFuture(failure);
            }
        });
        socket.connect().thenCompose(ignored -> socket.authentication()).thenCompose(ignored -> {
            try {
                requireCurrent.run();
                return socket.register("1", "1", symbols, List.of("0B"));
            } catch (BusinessException failure) {
                terminalFailure.set(failure);
                return CompletableFuture.failedFuture(failure);
            }
        }).exceptionally(failure -> {
            ended.accept(failureOrUpstream(terminalFailure));
            return null;
        });
        return () -> CompletableFuture.runAsync(socket::close);
    }

    private BusinessException failureOrUpstream(AtomicReference<BusinessException> failure) {
        BusinessException cause = failure.get();
        return cause != null ? cause : new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR);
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
