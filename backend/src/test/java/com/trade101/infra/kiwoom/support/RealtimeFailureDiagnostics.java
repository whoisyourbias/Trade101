package com.trade101.infra.kiwoom.support;

import java.lang.management.ManagementFactory;
import java.util.function.Supplier;
import org.junit.jupiter.api.extension.AfterTestExecutionCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/** 실패 직후 테스트 정리 전에 가상 시계와 소켓 작업 스레드를 기록한다. */
public final class RealtimeFailureDiagnostics implements AfterTestExecutionCallback {
    private final Supplier<ManualScheduler> scheduler;
    private final Supplier<KiwoomFakeRealtimeServer> server;
    private final Supplier<?> state;

    public RealtimeFailureDiagnostics(Supplier<ManualScheduler> scheduler,
            Supplier<KiwoomFakeRealtimeServer> server, Supplier<?> state) {
        this.scheduler = scheduler;
        this.server = server;
        this.state = state;
    }

    @Override
    public void afterTestExecution(ExtensionContext context) {
        if (context.getExecutionException().isEmpty()) {
            return;
        }

        var fake = server.get();
        var commands = fake.commands().stream()
                .map(command -> command.connection() + ":" + command.operation() + "@" + command.receivedAt())
                .toList();
        System.err.printf("%s: %s, state=%s, commands=%s, responseCodes=%s%n",
                context.getDisplayName(), scheduler.get().snapshot(), state.get(), commands, fake.responseCodes());
        for (var thread : ManagementFactory.getThreadMXBean().dumpAllThreads(true, true)) {
            System.err.print(thread);
        }
    }
}
