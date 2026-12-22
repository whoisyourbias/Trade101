package com.trade101;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import java.net.CookieManager;
import java.net.http.HttpClient;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "trade101.kiwoom.app-key=test-app-key",
        "trade101.kiwoom.secret-key=test-secret-key",
        "server.servlet.session.cookie.secure=false",
        "trade101.gms.api-key="
})
abstract class TutorHttpSupport {
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired TutorContentCatalog tutorContentCatalog;

    long memberId;

    RestClient authenticatedClient() {
        String email = UUID.randomUUID() + "@test.example";
        String password = "Tutorial157-test!";
        jdbc.update("""
                INSERT INTO members (email_delivery, email_lookup, password_hash, email_verified_at)
                VALUES (?, ?, ?, CURRENT_TIMESTAMP(6))
                """, email, email, passwordEncoder.encode(password));
        memberId = jdbc.queryForObject("SELECT id FROM members WHERE email_lookup = ?", Long.class, email);
        RestClient client = RestClient.builder().baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                        .cookieHandler(new CookieManager()).build())).build();
        String token = csrf(client);
        client.post().uri("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .header("X-CSRF-TOKEN", token).body(json.writeValueAsString(Map.of("email", email, "password", password)))
                .retrieve().toBodilessEntity();
        return client;
    }

    String csrf(RestClient client) {
        return json.readTree(client.get().uri("/api/auth/csrf").retrieve().body(String.class)).at("/data/token").asString();
    }

    int status(RestClient client, String token, String path, Map<String, ?> body) {
        return client.post().uri(path).contentType(MediaType.APPLICATION_JSON).header("X-CSRF-TOKEN", token)
                .body(json.writeValueAsString(body)).exchange((request, response) -> response.getStatusCode().value());
    }

    JsonNode submit(RestClient client, String token, String path, Map<String, ?> body) {
        var response = client.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                .header("X-CSRF-TOKEN", token).body(json.writeValueAsString(body)).retrieve().toEntity(String.class);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        return json.readTree(response.getBody()).get("data");
    }
}
