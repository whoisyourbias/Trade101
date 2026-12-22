package com.trade101.domain.tutor.report.eval;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 평가용 고정 회원 이력. history는 완료 회차 순서이고 quiz가 null이면 그 회차에 퀴즈를 제출하지 않았다는 뜻이다.
 * expectations는 평가자에게만 주며 리포트 입력에는 넣지 않는다.
 */
record ReportEvalPersona(String id, String title, List<Run> history, JsonNode expectations) {
    static final String LOCATION = "classpath:tutor/report-eval/personas/*.json";

    ReportEvalPersona {
        history = List.copyOf(history);
    }

    record Run(String tutorial, Map<String, String> steps, Map<String, QuizAnswer> quiz) {
    }

    record QuizAnswer(String choice) {
    }

    static List<ReportEvalPersona> loadAll(ObjectMapper objectMapper) {
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources(LOCATION);
            return Arrays.stream(resources)
                    .sorted(Comparator.comparing(Resource::getFilename))
                    .map(resource -> read(objectMapper, resource))
                    .toList();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static ReportEvalPersona read(ObjectMapper objectMapper, Resource resource) {
        try {
            return objectMapper.readValue(resource.getInputStream(), ReportEvalPersona.class);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
