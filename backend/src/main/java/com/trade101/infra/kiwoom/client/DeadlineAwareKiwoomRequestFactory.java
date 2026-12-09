package com.trade101.infra.kiwoom.client;

import com.trade101.global.time.CollectionDeadline;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.AbstractBufferingClientHttpRequest;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.util.StreamUtils;

public final class DeadlineAwareKiwoomRequestFactory implements ClientHttpRequestFactory {
    static final String DEADLINE_ATTRIBUTE = CollectionDeadline.class.getName();
    static final String MEMBER_CREDENTIAL_ATTRIBUTE = KiwoomCredential.class.getName();
    private static final Duration REQUEST_LIMIT = Duration.ofSeconds(5);
    private static final int MAX_BODY_BYTES = 1024 * 1024;

    private final ClientHttpRequestFactory fallback;
    private final HttpClient http;

    public DeadlineAwareKiwoomRequestFactory(ClientHttpRequestFactory fallback) {
        this.fallback = fallback;
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(REQUEST_LIMIT).build();
    }

    @Override
    public ClientHttpRequest createRequest(URI uri, HttpMethod method) {
        return new AbstractBufferingClientHttpRequest() {
            @Override
            public URI getURI() {
                return uri;
            }

            @Override
            public HttpMethod getMethod() {
                return method;
            }

            @Override
            protected ClientHttpResponse executeInternal(HttpHeaders headers, byte[] body) throws IOException {
                if (getAttributes().get(DEADLINE_ATTRIBUTE) instanceof CollectionDeadline deadline) {
                    var credential = (KiwoomCredential) getAttributes().get(MEMBER_CREDENTIAL_ATTRIBUTE);
                    return send(uri, method, headers, body, deadline, credential);
                }
                var request = fallback.createRequest(uri, method);
                request.getHeaders().putAll(headers);
                request.getAttributes().putAll(getAttributes());
                if (body.length > 0) {
                    StreamUtils.copy(body, request.getBody());
                }
                return request.execute();
            }
        };
    }

    private ClientHttpResponse send(URI uri, HttpMethod method, HttpHeaders headers, byte[] body,
                                    CollectionDeadline deadline, KiwoomCredential credential) throws IOException {
        var attempt = CollectionDeadline.after(
                Duration.ofNanos(Math.min(REQUEST_LIMIT.toNanos(), deadline.remainingNanos())), System::nanoTime);
        var request = HttpRequest.newBuilder(uri).method(method.name(), HttpRequest.BodyPublishers.ofByteArray(body));
        headers.forEach((name, values) -> {
            if (!HttpHeaders.CONTENT_LENGTH.equalsIgnoreCase(name)) {
                values.forEach(value -> request.header(name, value));
            }
        });

        if (attempt.expired() || deadline.expired()) {
            throw new HttpTimeoutException("Kiwoom request deadline reached");
        }

        var responseHeaders = new CompletableFuture<HttpResponse.ResponseInfo>();
        var subscriber = new LimitedBody();
        var message = request.build();
        Supplier<CompletableFuture<HttpResponse<byte[]>>> transmit = () -> {
            if (attempt.expired() || deadline.expired()) {
                return CompletableFuture.failedFuture(new HttpTimeoutException("Kiwoom request deadline reached"));
            }
            return http.sendAsync(message, info -> {
                responseHeaders.complete(info);
                return subscriber;
            });
        };
        var response = credential == null ? transmit.get() : credential.whileCurrent(transmit);
        response.whenComplete((result, failure) -> {
            if (failure != null) {
                responseHeaders.completeExceptionally(failure);
            }
        });

        try {
            var info = await(responseHeaders, attempt);
            return new PendingResponse(info, response, subscriber, attempt);
        } catch (IOException failure) {
            response.cancel(true);
            subscriber.cancel();
            throw failure;
        }
    }

    private static <T> T await(CompletableFuture<T> future, CollectionDeadline deadline) throws IOException {
        try {
            long remaining = deadline.remainingNanos();
            if (remaining == 0) {
                throw new TimeoutException();
            }
            T result = future.get(remaining, TimeUnit.NANOSECONDS);
            if (deadline.expired()) {
                throw new TimeoutException();
            }
            return result;
        } catch (TimeoutException failure) {
            throw new HttpTimeoutException("Kiwoom request deadline reached");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IOException("Kiwoom request interrupted");
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof IOException io) {
                throw io;
            }
            throw new IOException("Kiwoom HTTP exchange failed");
        }
    }

    private record PendingResponse(HttpResponse.ResponseInfo info, CompletableFuture<HttpResponse<byte[]>> response,
                                   LimitedBody subscriber, CollectionDeadline deadline) implements ClientHttpResponse {
        @Override
        public HttpStatusCode getStatusCode() {
            return HttpStatusCode.valueOf(info.statusCode());
        }

        @Override
        public String getStatusText() {
            return "";
        }

        @Override
        public HttpHeaders getHeaders() {
            var headers = new HttpHeaders();
            info.headers().map().forEach(headers::put);
            return HttpHeaders.readOnlyHttpHeaders(headers);
        }

        @Override
        public InputStream getBody() throws IOException {
            try {
                return new ByteArrayInputStream(await(response, deadline).body());
            } catch (IOException failure) {
                close();
                throw failure;
            }
        }

        @Override
        public void close() {
            response.cancel(true);
            subscriber.cancel();
        }
    }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private boolean cancelled;
        private long received;

        @Override
        public CompletionStage<byte[]> getBody() {
            return delegate.getBody();
        }

        @Override
        public synchronized void onSubscribe(Flow.Subscription incoming) {
            subscription = incoming;
            if (cancelled) {
                incoming.cancel();
            } else {
                delegate.onSubscribe(incoming);
            }
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                received += buffer.remaining();
            }
            if (received > MAX_BODY_BYTES) {
                cancel();
                delegate.onError(new IOException("Kiwoom response exceeds byte limit"));
            } else {
                delegate.onNext(buffers);
            }
        }

        @Override
        public void onError(Throwable failure) {
            delegate.onError(failure);
        }

        @Override
        public void onComplete() {
            delegate.onComplete();
        }

        private synchronized void cancel() {
            if (!cancelled && subscription != null && !delegate.getBody().toCompletableFuture().isDone()) {
                subscription.cancel();
            }
            cancelled = true;
        }
    }
}
