package com.trade101.infra.kiwoom.websocket;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import java.util.Map;

record KiwoomMockWebSocketEnvironment(KiwoomCredential primary, AccessToken suppliedPrimaryToken, KiwoomCredential secondary,
        String secondaryStatus, String symbol, boolean registeredEgressConfirmed) {
    static final String TAG = "kiwoom-mock-websocket";
    static final String PREFIX = "TRADE101_KIWOOM_MOCK_";

    static KiwoomMockWebSocketEnvironment live() {
        return read(System.getenv(), Boolean.getBoolean("trade101.kiwoom.mock.websocket.task"));
    }

    static KiwoomMockWebSocketEnvironment read(Map<String, String> values, boolean dedicatedTask) {
        if (!dedicatedTask || !"1".equals(values.get(PREFIX + "WS_VERIFY"))) {
            throw new IllegalStateException("The dedicated mock verification task and opt-in flag are required.");
        }
        String keyA = value(values, "APP_KEY_A");
        String secretA = value(values, "SECRET_KEY_A");
        String supplied = value(values, "ACCESS_TOKEN_A");
        if (keyA.isEmpty() != secretA.isEmpty()) {
            throw new IllegalArgumentException("Provide both parts of mock credential A or leave both unset.");
        }
        if (keyA.isEmpty() && supplied.isEmpty()) {
            throw new IllegalArgumentException("Mock credential A or a previously issued mock token is required.");
        }
        if (supplied.chars().anyMatch(c -> c <= 32 || c >= 127)) {
            throw new IllegalArgumentException("The supplied mock token has an invalid format.");
        }
        KiwoomCredential primary = keyA.isEmpty() ? null : new KiwoomCredential(keyA, secretA);
        AccessToken suppliedToken = supplied.isEmpty() ? null : new AccessToken(supplied, null);

        String keyB = value(values, "APP_KEY_B");
        String secretB = value(values, "SECRET_KEY_B");
        KiwoomCredential secondary = null;
        String secondaryStatus = "AVAILABLE";
        if (keyB.isEmpty() && secretB.isEmpty()) {
            secondaryStatus = "MISSING_CREDENTIAL_B";
        } else if (keyB.isEmpty() || secretB.isEmpty() || keyA.equals(keyB)) {
            secondaryStatus = "INVALID_CREDENTIAL_B";
        } else {
            secondary = new KiwoomCredential(keyB, secretB);
        }

        String symbol = value(values, "SYMBOL");
        return new KiwoomMockWebSocketEnvironment(primary, suppliedToken, secondary, secondaryStatus,
                symbol.matches("[0-9]{6}") ? symbol : "", "1".equals(values.get(PREFIX + "REGISTERED_EGRESS")));
    }

    String primaryTokenPreparation() {
        return suppliedPrimaryToken == null ? "CACHE_OR_ISSUE" : "SUPPLIED";
    }

    private static String value(Map<String, String> values, String name) {
        return values.getOrDefault(PREFIX + name, "").strip();
    }
}
