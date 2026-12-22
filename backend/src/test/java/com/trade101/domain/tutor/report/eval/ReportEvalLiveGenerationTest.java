package com.trade101.domain.tutor.report.eval;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.TutorContentLoader;
import com.trade101.domain.tutor.report.LearningReportProperties;
import com.trade101.infra.gms.adapter.GmsLearningReportWriter;
import com.trade101.infra.gms.client.GmsTextClient;
import com.trade101.infra.gms.config.GmsConfig;
import com.trade101.infra.gms.config.GmsProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * 평가용 리포트 10건을 실제 GMS로 만든다. 크레딧을 쓰므로 gmsLiveVerification 작업에서만 실행한다.
 * DB와 API를 거치지 않고 페르소나 이력에서 서비스와 같은 조립·검증 경로만 탄다.
 * 출력: TRADE101_REPORT_EVAL_RUNS_DIR(기본 &lt;repo&gt;/.local/ai-report-eval/runs)/&lt;runId&gt;/
 */
@Tag("gms-live")
class ReportEvalLiveGenerationTest {
    private static final ZoneId RUN_ZONE = ZoneId.of("Asia/Seoul");
    private static final Duration RETRY_DELAY = Duration.ofSeconds(5);

    @Test
    @DisplayName("페르소나 다섯 명의 해설 없음·있음 리포트 열 건을 실제 GMS로 만들어 평가 실행 폴더에 쓴다")
    void writeRun_writesTenReports_liveGmsWithPersonas() throws Exception {
        // given
        assertThat(System.getenv("TRADE101_GMS_LIVE_VERIFY")).isEqualTo("1");
        var objectMapper = JsonMapper.builder().build();
        var gmsProperties = new GmsProperties();
        gmsProperties.setApiKey(System.getenv("GMS_API_KEY"));
        env("GMS_BASE_URL").ifPresent(gmsProperties::setBaseUrl);
        env("GMS_MODEL").ifPresent(gmsProperties::setModel);
        gmsProperties.afterPropertiesSet();
        assertThat(gmsProperties.isConfigured()).as("GMS_BASE_URL and GMS_API_KEY must be set").isTrue();
        var gmsTextClient = new GmsTextClient(GmsConfig.createHttpClient(gmsProperties.getRequestTimeout()),
                objectMapper, gmsProperties);
        var generator = new ReportEvalGenerator(new TutorContentCatalog(new TutorContentLoader(objectMapper)),
                objectMapper, new GmsLearningReportWriter(gmsTextClient, objectMapper),
                new LearningReportProperties().getMaxInputLength(), RETRY_DELAY);

        ZonedDateTime createdAt = ZonedDateTime.now(RUN_ZONE).truncatedTo(ChronoUnit.SECONDS);
        String runId = env(ReportEvalRunWriter.RUN_ID_ENV).orElse(ReportEvalRunWriter.runId(createdAt));
        Path runsRoot = env(ReportEvalRunWriter.RUNS_DIR_ENV).map(Path::of)
                .orElseGet(() -> ReportEvalRunWriter.defaultRunsRoot(Path.of("")));
        var runWriter = ReportEvalRunWriter.create(runsRoot, runId, objectMapper);
        var metadata = new ReportEvalGenerator.RunMetadata(runId, createdAt.toOffsetDateTime(),
                git("rev-parse", "--abbrev-ref", "HEAD"), git("rev-parse", "--short", "HEAD"),
                gmsProperties.getModel());

        // when
        List<String> reportIds = generator.writeRun(ReportEvalPersona.loadAll(objectMapper), runWriter, metadata);

        // then
        assertThat(reportIds).hasSize(10);
        assertThat(runWriter.runDirectory().resolve("run.json")).exists();
        System.out.printf("Report eval run written: %s%n", runWriter.runDirectory().toAbsolutePath());
    }

    private static Optional<String> env(String name) {
        return Optional.ofNullable(System.getenv(name)).filter(value -> !value.isBlank());
    }

    /** 실행 정보 기록용이다. Git을 쓸 수 없는 환경에서도 생성은 계속하도록 실패하면 null을 남긴다. */
    private static String git(String... arguments) {
        try {
            var command = new ArrayList<String>(List.of("git"));
            command.addAll(List.of(arguments));
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            boolean finished = process.waitFor(10, TimeUnit.SECONDS);
            return finished && process.exitValue() == 0 && !output.isEmpty() ? output : null;
        } catch (IOException exception) {
            return null;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
