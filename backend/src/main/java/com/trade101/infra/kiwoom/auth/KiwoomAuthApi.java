package com.trade101.infra.kiwoom.auth;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.trade101.global.time.CollectionDeadline;
import com.trade101.infra.kiwoom.client.KiwoomRateLimiter;
import com.trade101.infra.kiwoom.client.KiwoomResponse;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public final class KiwoomAuthApi {
    private static final MediaType JSON_UTF8 = new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8);

    private static final DateTimeFormatter EXPIRY =
            DateTimeFormatter.ofPattern("uuuuMMddHHmmss").withResolverStyle(ResolverStyle.STRICT);
    // The wire format has no offset. Trade101 interprets it as Korean local time.
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Seoul");

    public record AccessToken(@JsonIgnore String value, Instant expiresAt) {
        @Override
        public String toString() {
            return "AccessToken[REDACTED]";
        }
    }

    private record IssueRequest(@JsonProperty("grant_type") String grantType, String appkey, String secretkey) {
        @Override
        public String toString() {
            return "IssueRequest[REDACTED]";
        }
    }

    private record RevokeRequest(String appkey, String secretkey, String token) {
        @Override
        public String toString() {
            return "RevokeRequest[REDACTED]";
        }
    }

    private final RestClient http;
    private final RestClient memberHttp;
    private final KiwoomRateLimiter limiter;
    private final ObjectMapper mapper;

    public KiwoomAuthApi(RestClient http, KiwoomRateLimiter limiter, ObjectMapper mapper) {
        this(http, http, limiter, mapper);
    }

    @Autowired
    public KiwoomAuthApi(@Qualifier("kiwoomRestClient") RestClient http,
            @Qualifier("kiwoomMemberMockRestClient") RestClient memberHttp,
            KiwoomRateLimiter limiter, ObjectMapper mapper) {
        this.http = http;
        this.memberHttp = memberHttp;
        this.limiter = limiter;
        this.mapper = mapper;
    }

    public void revoke(KiwoomCredential credential, AccessToken token) {
        var request = http.post().uri("/oauth2/revoke").contentType(JSON_UTF8)
                .body(new RevokeRequest(credential.appKey(), credential.secretKey(), token.value()));
        KiwoomResponse.readRevocation(request, mapper, limiter, credential.appKey());
    }

    public AccessToken issue(KiwoomCredential credential) {
        return issue(credential, null);
    }

    AccessToken issue(KiwoomCredential credential, CollectionDeadline deadline) {
        if (credential.memberScope() == null) {
            return issueWith(http, credential, deadline);
        }
        return issueWith(memberHttp, credential, deadline != null ? deadline : memberDeadline());
    }

    static CollectionDeadline memberDeadline() {
        return CollectionDeadline.after(Duration.ofSeconds(5), System::nanoTime);
    }

    AccessToken issueWith(RestClient target, KiwoomCredential credential, CollectionDeadline deadline) {
        var request = target.post().uri("/oauth2/token").contentType(JSON_UTF8)
                .body(new IssueRequest("client_credentials", credential.appKey(), credential.secretKey()));
        JsonNode body = KiwoomResponse.readIssue(request, mapper, limiter, credential.appKey(), deadline, credential::requireCurrent);
        String token = body.path("token").stringValue("");
        if (!"bearer".equalsIgnoreCase(body.path("token_type").stringValue(""))
                || token.isBlank() || token.chars().anyMatch(c -> c <= 32 || c >= 127)) {
            throw KiwoomException.upstream();
        }
        try {
            LocalDateTime expiry = LocalDateTime.parse(body.path("expires_dt").stringValue(""), EXPIRY);
            return new AccessToken(token, expiry.atZone(MARKET_ZONE).toInstant());
        } catch (DateTimeParseException ex) {
            throw KiwoomException.upstream();
        }
    }
}
