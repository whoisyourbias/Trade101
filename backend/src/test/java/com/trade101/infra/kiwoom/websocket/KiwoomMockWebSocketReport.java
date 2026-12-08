package com.trade101.infra.kiwoom.websocket;

import java.io.PrintStream;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class KiwoomMockWebSocketReport {
    enum Status {
        OK, REJECTED, REMOTE_CLOSED, LOCAL_CLOSED, TRANSPORT_FAILED, TIMEOUT, FAILED, NOT_RUN, NOT_OBSERVED;

        boolean observedServerDecision() {
            return this == REJECTED || this == REMOTE_CLOSED;
        }
    }

    private final String run = UUID.randomUUID().toString();
    private final Clock clock = Clock.system(ZoneId.of("Asia/Seoul"));
    private final List<String> lines = new ArrayList<>();
    private int sequence;

    KiwoomMockWebSocketReport(String scope, boolean registeredEgressConfirmed) {
        String revision = System.getProperty("trade101.kiwoom.mock.websocket.revision", "");
        add("start scope=%s revision=%s environment=MOCK registeredEgress=%s zone=%s".formatted(
                scope, revision.matches("[0-9a-f]{40,64}") ? revision : "UNKNOWN",
                registeredEgressConfirmed ? "CONFIRMED_BY_OPERATOR" : "UNCONFIRMED", clock.getZone()));
    }

    synchronized String connection(String credential, String tokenPreparation) {
        String label = "S" + ++sequence;
        add("session=%s credential=%s tokenPreparation=%s".formatted(label, credential, tokenPreparation));
        return label;
    }

    void stage(String label, String name, Status status, String detail) {
        add("session=%s stage=%s status=%s %s".formatted(label, name, status, detail));
    }

    synchronized void add(String safeDetails) {
        lines.add("%s run=%s %s".formatted(OffsetDateTime.now(clock), run, safeDetails));
    }

    synchronized void print(PrintStream output, boolean complete) {
        add("finish status=" + (complete ? "OK" : "INCOMPLETE"));
        lines.forEach(output::println);
    }
}
