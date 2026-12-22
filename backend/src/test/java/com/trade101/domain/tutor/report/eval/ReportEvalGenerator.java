package com.trade101.domain.tutor.report.eval;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.evaluation.LearningEvaluator;
import com.trade101.domain.tutor.evaluation.model.LearningEvaluation;
import com.trade101.domain.tutor.gateway.LearningReportWriter;
import com.trade101.domain.tutor.gateway.ReportWritingFailure;
import com.trade101.domain.tutor.gateway.ReportWritingFailure.FailureType;
import com.trade101.domain.tutor.report.LearningHistory;
import com.trade101.domain.tutor.report.LearningReportProperties;
import com.trade101.domain.tutor.report.ReportLearningData;
import com.trade101.domain.tutor.report.ReportNarrative;
import com.trade101.domain.tutor.report.ReportNarrativeValidator;
import com.trade101.domain.tutor.report.ReportPromptBuilder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 페르소나 리포트를 평가 설계 8절 형식으로 만든다. 경로는 서비스와 같다:
 * 학습 이력 → {@link LearningEvaluator} → {@link ReportPromptBuilder} → {@link LearningReportWriter}
 * → {@link ReportNarrativeValidator}. 판정은 하지 않고 기계 판정(M1~M3)과 F6·F7 단서만 기록한다.
 */
final class ReportEvalGenerator {
    static final int FORMAT_VERSION = 1;
    static final String NO_EXPLANATION = "no-expl";
    static final String WITH_EXPLANATION = "with-expl";
    static final List<String> VARIANTS = List.of(NO_EXPLANATION, WITH_EXPLANATION);
    static final int TIMEOUT_SECONDS = 30;
    // ReportNarrativeValidator의 상한과 같아야 한다. 평가자가 run.json만 보고 상한을 알 수 있게 기록한다.
    static final Map<String, Integer> FIELD_MAX_LENGTH = fieldMaxLength();

    // 외부·환경 문제는 리포트 품질과 무관하므로 한 번만 다시 시도하고 집계에서 뺀다(평가 설계 9절).
    private static final Set<FailureType> SKIPPED_FAILURES = EnumSet.of(FailureType.RATE_LIMITED,
            FailureType.PROVIDER_FAILURE, FailureType.AUTHENTICATION_FAILED, FailureType.CONFIGURATION_MISSING);
    private static final Pattern NUMBER = Pattern.compile("[0-9][0-9,]*(?:\\.[0-9]+)?\\s*(?:%|원|주|개|회|번|초)?");
    // \b는 한글을 단어 문자로 보아 "FIRST_TRY_CORRECT로"처럼 조사가 붙은 코드를 놓치므로 영문·숫자 경계만 본다.
    private static final Pattern CODE = Pattern.compile("(?<![A-Za-z0-9_])[A-Z]{2,}(?:_[A-Z]+)+(?![A-Za-z0-9_])");

    private final ObjectMapper objectMapper;
    private final LearningReportWriter learningReportWriter;
    private final PersonaLearningHistoryFactory personaLearningHistoryFactory;
    private final ReportNarrativeValidator reportNarrativeValidator = new ReportNarrativeValidator();
    private final Map<String, ReportPromptBuilder> promptBuilders = new LinkedHashMap<>();
    private final int maxInputLength;
    private final Duration retryDelay;

    ReportEvalGenerator(TutorContentCatalog tutorContentCatalog, ObjectMapper objectMapper,
            LearningReportWriter learningReportWriter, int maxInputLength, Duration retryDelay) {
        this.objectMapper = objectMapper;
        this.learningReportWriter = learningReportWriter;
        this.personaLearningHistoryFactory = new PersonaLearningHistoryFactory(tutorContentCatalog);
        this.maxInputLength = maxInputLength;
        this.retryDelay = retryDelay;
        for (String variant : VARIANTS) {
            var properties = new LearningReportProperties();
            properties.setMaxInputLength(maxInputLength);
            properties.setIncludeExplanation(variant.equals(WITH_EXPLANATION));
            promptBuilders.put(variant, new ReportPromptBuilder(tutorContentCatalog, objectMapper, properties));
        }
    }

    record RunMetadata(String runId, OffsetDateTime createdAt, String gitBranch, String gitCommit, String model) {
    }

    String instructions() {
        return promptBuilders.get(NO_EXPLANATION).instructions();
    }

    /** 페르소나마다 해설 없음·있음 리포트를 만들어 쓰고, 마지막에 run.json을 쓴다. 만든 리포트 ID를 돌려준다. */
    List<String> writeRun(List<ReportEvalPersona> personas, ReportEvalRunWriter runWriter, RunMetadata metadata) {
        runWriter.writeInstructions(instructions());
        var reportIds = new ArrayList<String>();
        for (ReportEvalPersona persona : personas) {
            for (String variant : VARIANTS) {
                ObjectNode report = generate(persona, variant);
                runWriter.writeReport(report);
                reportIds.add(report.get("id").asString());
                ObjectNode result = (ObjectNode) report.get("result");
                System.out.printf("Report eval: report=%s status=%s failureType=%s elapsedMs=%d inputLength=%d%n",
                        report.get("id").asString(), result.get("status").asString(),
                        result.get("failureType"), result.get("elapsedMs").asLong(),
                        result.get("inputLength").asInt());
            }
        }
        runWriter.writeRun(runJson(metadata, reportIds));
        return List.copyOf(reportIds);
    }

    ObjectNode generate(ReportEvalPersona persona, String variant) {
        ReportPromptBuilder promptBuilder = promptBuilders.get(variant);
        if (promptBuilder == null) {
            throw new IllegalArgumentException("알 수 없는 variant: " + variant);
        }
        LearningHistory history = personaLearningHistoryFactory.create(persona);
        LearningEvaluation evaluation = new LearningEvaluator().evaluate(history.evaluationInput());
        ReportLearningData learningData = promptBuilder.build(history, evaluation);
        String instructions = promptBuilder.instructions();
        String input = promptBuilder.learningDataJson(learningData);
        int inputLength = instructions.codePointCount(0, instructions.length()) + input.codePointCount(0, input.length());

        Outcome outcome = write(instructions, input, inputLength, learningData.hasComparableHistory());

        return report(persona, variant, learningData, input, inputLength, outcome);
    }

    private Outcome write(String instructions, String input, int inputLength, boolean hasComparableHistory) {
        // 서비스도 전송 전에 길이를 막으므로 GMS를 호출하지 않고 같은 실패로 기록한다.
        if (inputLength > maxInputLength) {
            return Outcome.failed(FailureType.INPUT_TOO_LONG, 0);
        }
        Outcome outcome = writeOnce(instructions, input, hasComparableHistory);
        if (outcome.status() == Status.SKIPPED) {
            sleepBeforeRetry();
            outcome = writeOnce(instructions, input, hasComparableHistory);
        }
        return outcome;
    }

    private Outcome writeOnce(String instructions, String input, boolean hasComparableHistory) {
        long started = System.nanoTime();
        try {
            ReportNarrative written = learningReportWriter.write(instructions, input, maxInputLength);
            ReportNarrative validated = reportNarrativeValidator.validate(written, hasComparableHistory);
            boolean growthCorrected = written.growth() != null && validated.growth() == null;
            return new Outcome(Status.SUCCESS, null, elapsedMillis(started), validated, growthCorrected);
        } catch (ReportWritingFailure failure) {
            FailureType failureType = failure.getFailureType();
            if (SKIPPED_FAILURES.contains(failureType)) {
                return new Outcome(Status.SKIPPED, failureType, elapsedMillis(started), null, false);
            }
            return Outcome.failed(failureType, elapsedMillis(started));
        }
    }

    private void sleepBeforeRetry() {
        try {
            Thread.sleep(retryDelay.toMillis());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("재시도 대기 중 중단됨", exception);
        }
    }

    private ObjectNode report(ReportEvalPersona persona, String variant, ReportLearningData learningData,
            String input, int inputLength, Outcome outcome) {
        ObjectNode report = objectMapper.createObjectNode();
        report.put("formatVersion", FORMAT_VERSION);
        report.put("id", persona.id() + "__" + variant);
        ObjectNode personaNode = report.putObject("persona");
        personaNode.put("id", persona.id());
        personaNode.put("title", persona.title());
        personaNode.set("expectations", persona.expectations());
        report.put("variant", variant);
        // 직렬화를 다시 하지 않고 실제로 보낸 문자열을 읽어 LLM 입력과 똑같이 남긴다.
        report.set("learningData", objectMapper.readTree(input));

        ObjectNode result = report.putObject("result");
        result.put("status", outcome.status().name());
        result.put("failureType", outcome.failureType() == null ? null : outcome.failureType().name());
        result.put("elapsedMs", outcome.elapsedMs());
        result.put("inputLength", inputLength);
        result.set("narrative", outcome.narrative() == null ? null : objectMapper.valueToTree(outcome.narrative()));
        result.put("growthCorrected", outcome.growthCorrected());

        ObjectNode checks = report.putObject("checks");
        checks.put("M1_withinTimeout", outcome.failureType() != FailureType.TIMEOUT
                && outcome.elapsedMs() <= TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS));
        checks.put("M2_withinInputLimit", inputLength <= maxInputLength);
        checks.put("M3_validationPassed", outcome.status() == Status.SUCCESS);
        addCandidates(checks, outcome.narrative(), itemTexts(learningData));
        return report;
    }

    private void addCandidates(ObjectNode checks, ReportNarrative narrative, List<String> itemTexts) {
        ArrayNode numberCandidates = checks.putArray("numberCandidates");
        ArrayNode codeCandidates = checks.putArray("codeCandidates");
        if (narrative == null) {
            return;
        }
        for (Map.Entry<String, String> section : sections(narrative).entrySet()) {
            if (section.getValue() == null) {
                continue;
            }
            Matcher number = NUMBER.matcher(section.getValue());
            while (number.find()) {
                String token = number.group().strip();
                ObjectNode candidate = numberCandidates.addObject();
                candidate.put("section", section.getKey());
                candidate.put("text", token);
                candidate.put("foundInItemText", itemTexts.stream().anyMatch(text -> text.contains(token)));
            }
            Matcher code = CODE.matcher(section.getValue());
            while (code.find()) {
                ObjectNode candidate = codeCandidates.addObject();
                candidate.put("section", section.getKey());
                candidate.put("text", code.group());
            }
        }
    }

    private ObjectNode runJson(RunMetadata metadata, List<String> reportIds) {
        ObjectNode run = objectMapper.createObjectNode();
        run.put("formatVersion", FORMAT_VERSION);
        run.put("runId", metadata.runId());
        run.put("source", "gms");
        run.put("createdAt", metadata.createdAt().toString());
        ObjectNode git = run.putObject("git");
        git.put("branch", metadata.gitBranch());
        git.put("commit", metadata.gitCommit());
        run.put("model", metadata.model());
        run.put("instructionsSha256", sha256(instructions()));
        ObjectNode limits = run.putObject("limits");
        limits.put("maxInputLength", maxInputLength);
        limits.set("fieldMaxLength", objectMapper.valueToTree(FIELD_MAX_LENGTH));
        limits.put("timeoutSeconds", TIMEOUT_SECONDS);
        run.set("reports", objectMapper.valueToTree(reportIds));
        return run;
    }

    static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static Map<String, String> sections(ReportNarrative narrative) {
        var sections = new LinkedHashMap<String, String>();
        sections.put("summary", narrative.summary());
        sections.put("strengths", narrative.strengths());
        sections.put("improvements", narrative.improvements());
        sections.put("growth", narrative.growth());
        sections.put("advice", narrative.advice());
        return sections;
    }

    private static List<String> itemTexts(ReportLearningData learningData) {
        return learningData.concepts().stream().flatMap(concept -> concept.items().stream())
                .map(ReportLearningData.ItemData::text).toList();
    }

    private static Map<String, Integer> fieldMaxLength() {
        var limits = new LinkedHashMap<String, Integer>();
        limits.put("summary", 100);
        limits.put("strengths", 400);
        limits.put("improvements", 400);
        limits.put("growth", 400);
        limits.put("advice", 200);
        return Collections.unmodifiableMap(limits);
    }

    private static long elapsedMillis(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    enum Status {
        SUCCESS,
        FAILED,
        SKIPPED
    }

    private record Outcome(Status status, FailureType failureType, long elapsedMs, ReportNarrative narrative,
                           boolean growthCorrected) {
        static Outcome failed(FailureType failureType, long elapsedMs) {
            return new Outcome(Status.FAILED, failureType, elapsedMs, null, false);
        }
    }
}
