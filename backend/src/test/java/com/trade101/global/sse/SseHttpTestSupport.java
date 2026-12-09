package com.trade101.global.sse;

import com.trade101.global.error.GlobalExceptionHandler;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

abstract class SseHttpTestSupport {
    private static final JsonMapper JSON = new JsonMapper();

    @LocalServerPort
    int port;

    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(5)).header("Accept", "text/event-stream");
    }

    Stream connect(HttpRequest.Builder request) throws Exception {
        return new Stream(client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream()));
    }

    HttpResponse<String> rejected(HttpRequest.Builder request) throws Exception {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @TestComponent
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.actuate.web.servlet.ManagementWebSecurityAutoConfiguration"
    })
    @Import({SseTransport.class, SseConnectionRegistry.class, SseEventPublisher.class,
            PublicSseController.class, MemberSseController.class, GlobalExceptionHandler.class, SseTomcatConfiguration.class})
    static class App {
    }

    record Event(String name, JsonNode data) {}

    static final class Stream implements AutoCloseable {
        final HttpResponse<InputStream> response;
        private final BufferedReader lines;

        Stream(HttpResponse<InputStream> response) {
            this.response = response;
            this.lines = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));
        }

        String frame() throws Exception {
            return CompletableFuture.supplyAsync(this::readFrame).get(5, TimeUnit.SECONDS);
        }

        Event event() throws Exception {
            return event(Duration.ofSeconds(5));
        }

        Event event(Duration timeout) throws Exception {
            return CompletableFuture.supplyAsync(() -> {
                String frame;
                do {
                    frame = readFrame();
                } while (frame.startsWith(":"));
                var fields = frame.lines().toList();
                return new Event(fields.get(0).substring("event: ".length()),
                        JSON.readTree(fields.get(1).substring("data: ".length())));
            }).get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        }

        private String readFrame() {
            try {
                var frame = new StringBuilder();
                String line;
                while ((line = lines.readLine()) != null) {
                    if (line.isEmpty()) {
                        return frame.toString();
                    }
                    frame.append(line).append('\n');
                }
                throw new IllegalStateException("SSE ended before a complete frame");
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        @Override
        public void close() throws IOException {
            response.body().close();
        }
    }
}
