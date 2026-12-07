package com.trade101.infra.kiwoom.websocket;

import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import java.util.Map;

record KiwoomMockWebSocketEnvironment(KiwoomCredential primary, KiwoomCredential secondary,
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
        if (keyA.isEmpty() || secretA.isEmpty()) {
            throw new IllegalArgumentException("Mock credential A is required.");
        }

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
        return new KiwoomMockWebSocketEnvironment(new KiwoomCredential(keyA, secretA), secondary, secondaryStatus,
                symbol.matches("[0-9]{6}") ? symbol : "", "1".equals(values.get(PREFIX + "REGISTERED_EGRESS")));
    }

    private static String value(Map<String, String> values, String name) {
        return values.getOrDefault(PREFIX + name, "").strip();
    }
}
