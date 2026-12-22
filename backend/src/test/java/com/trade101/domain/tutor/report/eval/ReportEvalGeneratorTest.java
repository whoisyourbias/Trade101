package com.trade101.domain.tutor.report.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.TutorContentLoader;
import com.trade101.domain.tutor.gateway.LearningReportWriter;
import com.trade101.domain.tutor.gateway.ReportWritingFailure;
import com.trade101.domain.tutor.gateway.ReportWritingFailure.FailureType;
import com.trade101.domain.tutor.report.ReportNarrative;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ReportEvalGeneratorTest {
    private static final JsonMapper OBJECT_MAPPER = JsonMapper.builder().build();
    private static final TutorContentCatalog CATALOG = new TutorContentCatalog(new TutorContentLoader(OBJECT_MAPPER));
    private static final List<ReportEvalPersona> PERSONAS = ReportEvalPersona.loadAll(OBJECT_MAPPER);
    private static final Set<String> SECTIONS = Set.of("summary", "strengths", "improvements", "growth", "advice");
    private static final ReportNarrative NARRATIVE = new ReportNarrative(
            "지정가 주문을 혼자 넣을 수 있고 체결 수량은 더 확인해 보면 좋아요.",
            "호가를 읽는 실습은 첫 시도에 해결했어요.",
            "FIRST_TRY_CORRECT로 기록된 실습 외에 9,500원 문항은 다시 시도해서 맞혔어요.",
            "다음 회차에서는 첫 시도에 해결했어요.",
            "체결 수량 실습을 다시 보며 이유를 스스로 말해 보세요.");
    private static final RecordingWriter SUCCESS_WRITER = new RecordingWriter(NARRATIVE);

    @TempDir
    Path runsRoot;

    @Test
    @DisplayName("가짜 writer로 페르소나 다섯 명의 해설 없음·있음 리포트 열 건과 실행 정보를 평가 형식으로 쓴다")
    void writeRun_writesTenReportsInEvalFormat_fakeWriterSucceeds() throws Exception {
        // given
        var writer = new RecordingWriter(NARRATIVE);
        var generator = generator(writer, 40000);
        var runWriter = ReportEvalRunWriter.create(runsRoot, "20261222-1530", OBJECT_MAPPER);
        var metadata = new ReportEvalGenerator.RunMetadata("20261222-1530",
                OffsetDateTime.parse("2026-12-22T15:30:00+09:00"), "test/167-ai-report-eval-generator", "abc1234",
                "gpt-6-luna");

        // when
        List<String> reportIds = generator.writeRun(PERSONAS, runWriter, metadata);

        // then
        Path runDirectory = runsRoot.resolve("20261222-1530");
        assertThat(reportIds).containsExactly("A__no-expl", "A__with-expl", "B__no-expl", "B__with-expl",
                "C__no-expl", "C__with-expl", "D__no-expl", "D__with-expl", "E__no-expl", "E__with-expl");
        assertEvalRunFormat(runDirectory);
        assertThat(Files.readString(runDirectory.resolve("instructions.md"))).isEqualTo(generator.instructions());

        JsonNode run = read(runDirectory.resolve("run.json"));
        assertThat(run.get("source").asString()).isEqualTo("gms");
        assertThat(run.get("git").get("commit").asString()).isEqualTo("abc1234");
        assertThat(run.get("instructionsSha256").asString())
                .isEqualTo(ReportEvalGenerator.sha256(generator.instructions())).hasSize(64);
        assertThat(run.get("limits").get("maxInputLength").asInt()).isEqualTo(40000);
        assertThat(run.get("limits").get("fieldMaxLength").get("advice").asInt()).isEqualTo(200);
        assertThat(run.get("limits").get("timeoutSeconds").asInt()).isEqualTo(30);

        assertThat(writer.inputs).hasSize(10);
        for (int index = 0; index < reportIds.size(); index++) {
            JsonNode report = read(runDirectory.resolve("reports").resolve(reportIds.get(index) + ".json"));
            assertThat(report.get("learningData")).isEqualTo(OBJECT_MAPPER.readTree(writer.inputs.get(index)));
            assertThat(report.get("result").get("inputLength").asInt()).isEqualTo(
                    generator.instructions().codePointCount(0, generator.instructions().length())
                            + writer.inputs.get(index).codePointCount(0, writer.inputs.get(index).length()));
        }
    }

    @Test
    @DisplayName("비교 이력이 없으면 서버 보정대로 growth를 지우고 보정 여부와 숫자·코드 후보를 기록한다")
    void generate_recordsCorrectionAndCandidates_noComparableHistory() {
        // given
        var generator = generator(SUCCESS_WRITER, 40000);

        // when
        JsonNode personaA = generator.generate(persona("A"), ReportEvalGenerator.NO_EXPLANATION);
        JsonNode personaB = generator.generate(persona("B"), ReportEvalGenerator.NO_EXPLANATION);

        // then
        assertThat(personaA.get("learningData").get("hasComparableHistory").asBoolean()).isFalse();
        assertThat(personaA.get("result").get("narrative").get("growth").isNull()).isTrue();
        assertThat(personaA.get("result").get("growthCorrected").asBoolean()).isTrue();
        assertThat(personaB.get("result").get("narrative").get("growth").asString()).isEqualTo(NARRATIVE.growth());
        assertThat(personaB.get("result").get("growthCorrected").asBoolean()).isFalse();
        JsonNode checks = personaA.get("checks");
        assertThat(checks.get("M1_withinTimeout").asBoolean()).isTrue();
        assertThat(checks.get("M2_withinInputLimit").asBoolean()).isTrue();
        assertThat(checks.get("M3_validationPassed").asBoolean()).isTrue();
        assertThat(checks.get("numberCandidates")).singleElement().satisfies(candidate -> {
            assertThat(candidate.get("section").asString()).isEqualTo("improvements");
            assertThat(candidate.get("text").asString()).isEqualTo("9,500원");
            assertThat(candidate.get("foundInItemText").asBoolean()).isFalse();
        });
        assertThat(checks.get("codeCandidates")).singleElement()
                .satisfies(candidate -> assertThat(candidate.get("text").asString()).isEqualTo("FIRST_TRY_CORRECT"));
    }

    @Test
    @DisplayName("해설 포함 조건에서만 퀴즈 해설이 학습 데이터에 들어간다")
    void generate_includesExplanation_onlyWithExplanationVariant() {
        // given
        var generator = generator(SUCCESS_WRITER, 40000);

        // when
        JsonNode without = generator.generate(persona("C"), ReportEvalGenerator.NO_EXPLANATION);
        JsonNode with = generator.generate(persona("C"), ReportEvalGenerator.WITH_EXPLANATION);

        // then
        assertThat(without.get("learningData").toString()).doesNotContain("\"explanation\"");
        assertThat(with.get("learningData").toString()).contains("\"explanation\"");
    }

    @Test
    @DisplayName("외부 장애는 한 번만 다시 시도하고 계속 실패하면 SKIPPED로 기록한다")
    void generate_recordsSkippedAfterOneRetry_rateLimited() {
        // given
        var calls = new AtomicInteger();
        LearningReportWriter writer = (instructions, learningData, maxInputLength) -> {
            calls.incrementAndGet();
            throw new ReportWritingFailure(FailureType.RATE_LIMITED);
        };

        // when
        JsonNode report = generator(writer, 40000).generate(persona("A"), ReportEvalGenerator.NO_EXPLANATION);

        // then
        assertThat(calls).hasValue(2);
        assertThat(report.get("result").get("status").asString()).isEqualTo("SKIPPED");
        assertThat(report.get("result").get("failureType").asString()).isEqualTo("RATE_LIMITED");
        assertThat(report.get("result").get("narrative").isNull()).isTrue();
        assertEvalReportFormat("A__no-expl", report);
    }

    @Test
    @DisplayName("외부 장애 뒤 재시도가 성공하면 SUCCESS로 기록한다")
    void generate_recordsSuccess_providerFailureOnce() {
        // given
        var calls = new AtomicInteger();
        LearningReportWriter writer = (instructions, learningData, maxInputLength) -> {
            if (calls.incrementAndGet() == 1) {
                throw new ReportWritingFailure(FailureType.PROVIDER_FAILURE);
            }
            return NARRATIVE;
        };

        // when
        JsonNode report = generator(writer, 40000).generate(persona("B"), ReportEvalGenerator.NO_EXPLANATION);

        // then
        assertThat(calls).hasValue(2);
        assertThat(report.get("result").get("status").asString()).isEqualTo("SUCCESS");
        assertThat(report.get("result").get("failureType").isNull()).isTrue();
    }

    @Test
    @DisplayName("응답 검증에 실패하면 다시 시도하지 않고 FAILED로 기록한다")
    void generate_recordsFailedWithoutRetry_invalidNarrative() {
        // given
        var writer = new RecordingWriter(new ReportNarrative(" ", "강점", "보완", null, "조언"));

        // when
        JsonNode report = generator(writer, 40000).generate(persona("C"), ReportEvalGenerator.NO_EXPLANATION);

        // then
        assertThat(writer.inputs).hasSize(1);
        assertThat(report.get("result").get("status").asString()).isEqualTo("FAILED");
        assertThat(report.get("result").get("failureType").asString()).isEqualTo("INVALID_NARRATIVE");
        assertThat(report.get("result").get("narrative").isNull()).isTrue();
        assertThat(report.get("checks").get("M3_validationPassed").asBoolean()).isFalse();
        assertEvalReportFormat("C__no-expl", report);
    }

    @Test
    @DisplayName("입력이 상한을 넘으면 writer를 호출하지 않고 INPUT_TOO_LONG으로 기록한다")
    void generate_recordsInputTooLongWithoutCall_inputOverLimit() {
        // given
        var writer = new RecordingWriter(NARRATIVE);

        // when
        JsonNode report = generator(writer, 100).generate(persona("E"), ReportEvalGenerator.WITH_EXPLANATION);

        // then
        assertThat(writer.inputs).isEmpty();
        assertThat(report.get("result").get("status").asString()).isEqualTo("FAILED");
        assertThat(report.get("result").get("failureType").asString()).isEqualTo("INPUT_TOO_LONG");
        assertThat(report.get("checks").get("M2_withinInputLimit").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("같은 runId의 실행 폴더가 이미 있으면 덮어쓰지 않는다")
    void create_rejectsRun_existingRunDirectory() throws Exception {
        // given
        Files.createDirectories(runsRoot.resolve("20261222-1530"));

        // when / then
        assertThatThrownBy(() -> ReportEvalRunWriter.create(runsRoot, "20261222-1530", OBJECT_MAPPER))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("기본 출력 위치는 저장소 루트의 .local/ai-report-eval/runs다")
    void defaultRunsRoot_resolvesRepositoryLocal_workingDirectoryInBackend() throws Exception {
        // given
        Path repository = runsRoot.resolve("repo");
        Files.createDirectories(repository.resolve("backend"));
        Files.writeString(repository.resolve(".git"), "gitdir: elsewhere");

        // when
        Path resolved = ReportEvalRunWriter.defaultRunsRoot(repository.resolve("backend"));

        // then
        assertThat(resolved).isEqualTo(repository.toAbsolutePath().resolve(".local/ai-report-eval/runs"));
    }

    private ReportEvalGenerator generator(LearningReportWriter writer, int maxInputLength) {
        return new ReportEvalGenerator(CATALOG, OBJECT_MAPPER, writer, maxInputLength, Duration.ZERO);
    }

    private ReportEvalPersona persona(String id) {
        return PERSONAS.stream().filter(persona -> persona.id().equals(id)).findFirst().orElseThrow();
    }

    private JsonNode read(Path path) throws Exception {
        return OBJECT_MAPPER.readTree(Files.readString(path));
    }

    /** 평가 스킬 common.py의 load_run과 같은 조건. 스킬은 Git 밖에 있어 CI에서 직접 실행할 수 없다. */
    private void assertEvalRunFormat(Path runDirectory) throws Exception {
        JsonNode run = read(runDirectory.resolve("run.json"));
        assertThat(run.get("formatVersion").asInt()).isEqualTo(1);
        assertThat(run.get("reports").isArray()).isTrue();
        assertThat(run.get("reports")).isNotEmpty();
        for (JsonNode reportId : run.get("reports")) {
            assertEvalReportFormat(reportId.asString(),
                    read(runDirectory.resolve("reports").resolve(reportId.asString() + ".json")));
        }
    }

    /** 평가 스킬 common.py의 check_report와 같은 조건. */
    private void assertEvalReportFormat(String reportId, JsonNode report) {
        assertThat(report.get("formatVersion").asInt()).isEqualTo(1);
        assertThat(report.get("id").asString()).isEqualTo(reportId);
        JsonNode persona = report.get("persona");
        assertThat(persona.get("id").asString() + "__" + report.get("variant").asString()).isEqualTo(reportId);
        assertThat(persona.get("expectations").get("must").isArray()).isTrue();
        assertThat(persona.get("expectations").get("mustNot").isArray()).isTrue();

        JsonNode result = report.get("result");
        String status = result.get("status").asString();
        assertThat(status).isIn("SUCCESS", "FAILED", "SKIPPED");
        if (status.equals("SUCCESS")) {
            assertThat(result.get("narrative").propertyNames()).containsExactlyInAnyOrderElementsOf(SECTIONS);
            assertThat(report.get("learningData").isObject()).isTrue();
            for (String key : List.of("M1_withinTimeout", "M2_withinInputLimit", "M3_validationPassed")) {
                assertThat(report.get("checks").get(key).isBoolean()).as(key).isTrue();
            }
        } else {
            assertThat(result.get("failureType").asString()).isNotBlank();
        }
    }

    private static final class RecordingWriter implements LearningReportWriter {
        private final ReportNarrative narrative;
        private final List<String> inputs = new ArrayList<>();

        private RecordingWriter(ReportNarrative narrative) {
            this.narrative = narrative;
        }

        @Override
        public synchronized ReportNarrative write(String instructions, String learningData, int maxInputLength) {
            inputs.add(learningData);
            return narrative;
        }
    }
}
