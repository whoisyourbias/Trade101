package com.trade101.domain.tutor.evaluation.model;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

public record EvaluationInput(List<EvaluationConcept> concepts, List<EvaluationTarget> targets,
                              List<PracticeRecord> practiceRecords, List<QuizRecord> quizRecords) {
    public EvaluationInput {
        concepts = List.copyOf(concepts);
        targets = List.copyOf(targets);
        practiceRecords = List.copyOf(practiceRecords);
        quizRecords = List.copyOf(quizRecords);

        requireUnique(concepts, EvaluationConcept::conceptId, "개념 ID 중복");
        requireUnique(targets, EvaluationTarget::itemKey, "문항 키 중복");
        for (PracticeRecord practiceRecord : practiceRecords) {
            requireKind(practiceRecord.itemKey(), ItemKind.PRACTICE);
        }
        for (QuizRecord quizRecord : quizRecords) {
            requireKind(quizRecord.itemKey(), ItemKind.QUIZ);
        }
        requireUnique(practiceRecords, practiceRecord -> new RecordKey(practiceRecord.itemKey(),
                practiceRecord.judgedAt(), practiceRecord.sequence()), "실습 기록 시각·순번 중복");
        requireUnique(quizRecords, quizRecord -> new RecordKey(quizRecord.itemKey(),
                quizRecord.submittedAt(), quizRecord.sequence()), "퀴즈 기록 시각·순번 중복");
    }

    private static void requireKind(ItemKey itemKey, ItemKind expectedKind) {
        if (itemKey.kind() != expectedKind) {
            throw new IllegalArgumentException("기록 종류 불일치: " + expectedKind + ", " + itemKey);
        }
    }

    private static <T, K> void requireUnique(List<T> values, Function<T, K> keyExtractor, String rule) {
        Set<K> keys = new HashSet<>();
        for (T value : values) {
            K key = keyExtractor.apply(value);
            if (!keys.add(key)) {
                throw new IllegalArgumentException(rule + ": " + key);
            }
        }
    }

    private record RecordKey(ItemKey itemKey, Instant time, long sequence) {
    }
}
