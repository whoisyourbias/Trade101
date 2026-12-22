package com.trade101.domain.tutor.report.eval;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** runs/&lt;runId&gt;/에 run.json, instructions.md, reports/*.json을 쓴다. 이미 있는 실행 폴더는 덮어쓰지 않는다. */
final class ReportEvalRunWriter {
    static final String RUNS_DIR_ENV = "TRADE101_REPORT_EVAL_RUNS_DIR";
    static final String RUN_ID_ENV = "TRADE101_REPORT_EVAL_RUN_ID";
    static final Path DEFAULT_RUNS_PATH = Path.of(".local", "ai-report-eval", "runs");
    private static final DateTimeFormatter RUN_ID_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");

    private final Path runDirectory;
    private final ObjectMapper objectMapper;

    private ReportEvalRunWriter(Path runDirectory, ObjectMapper objectMapper) {
        this.runDirectory = runDirectory;
        this.objectMapper = objectMapper;
    }

    static ReportEvalRunWriter create(Path runsRoot, String runId, ObjectMapper objectMapper) {
        if (!runId.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException("runId에는 영문, 숫자, '.', '_', '-'만 쓸 수 있음: " + runId);
        }
        Path runDirectory = runsRoot.resolve(runId);
        if (Files.exists(runDirectory)) {
            throw new IllegalStateException("이미 있는 실행 폴더는 덮어쓰지 않음: " + runDirectory);
        }
        try {
            Files.createDirectories(runDirectory.resolve("reports"));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return new ReportEvalRunWriter(runDirectory, objectMapper);
    }

    static String runId(ZonedDateTime now) {
        return now.format(RUN_ID_FORMAT);
    }

    /** 저장소 루트(.git이 있는 가장 가까운 상위 폴더)의 .local/ai-report-eval/runs. */
    static Path defaultRunsRoot(Path workingDirectory) {
        Path directory = workingDirectory.toAbsolutePath().normalize();
        while (directory != null) {
            if (Files.exists(directory.resolve(".git"))) {
                return directory.resolve(DEFAULT_RUNS_PATH);
            }
            directory = directory.getParent();
        }
        throw new IllegalStateException("저장소 루트를 찾을 수 없음. " + RUNS_DIR_ENV + "로 출력 위치를 지정하세요: "
                + workingDirectory);
    }

    Path runDirectory() {
        return runDirectory;
    }

    void writeInstructions(String instructions) {
        write(runDirectory.resolve("instructions.md"), instructions);
    }

    void writeReport(JsonNode report) {
        writeJson(runDirectory.resolve("reports").resolve(report.get("id").asString() + ".json"), report);
    }

    void writeRun(JsonNode run) {
        writeJson(runDirectory.resolve("run.json"), run);
    }

    private void writeJson(Path path, JsonNode node) {
        write(path, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(node) + "\n");
    }

    private void write(Path path, String content) {
        try {
            Files.writeString(path, content, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
