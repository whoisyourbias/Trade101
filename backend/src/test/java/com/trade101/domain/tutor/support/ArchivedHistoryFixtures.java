package com.trade101.domain.tutor.support;

import com.trade101.domain.tutor.content.CurriculumCatalog;
import com.trade101.domain.tutor.dto.QuizAnswerRequest;
import com.trade101.domain.tutor.repository.TutorialStepResultRepository;
import com.trade101.domain.tutor.sandbox.TutorialSandbox;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

public final class ArchivedHistoryFixtures {
    public static final List<String> IDS = List.of("tutorial-01", "tutorial-02", "tutorial-03");

    private ArchivedHistoryFixtures() {
    }

    public static long member(JdbcTemplate jdbc) {
        String email = UUID.randomUUID() + "@test.example";
        jdbc.update("INSERT INTO members (email_delivery, email_lookup) VALUES (?, ?)", email, email);
        return jdbc.queryForObject("SELECT id FROM members WHERE email_lookup = ?", Long.class, email);
    }

    public static List<Long> seed(JdbcTemplate jdbc, long member) {
        var completions = new ArrayList<Long>();
        var archive = CurriculumCatalog.archive();
        var sandbox = new TutorialSandbox();
        var stepResults = new TutorialStepResultRepository(jdbc);
        for (String id : IDS) {
            var lesson = archive.findTutorial(id).orElseThrow();
            var result = sandbox.replaySolutions(lesson);
            long completed = insertCompletion(jdbc, member, id, result.firstTryCorrectCount());
            stepResults.saveAll(completed, result.steps());
            completions.add(completed);
            // 단계별 저장을 도입하기 전의 회차에는 완료 합계만 남아 있다.
            completions.add(insertCompletion(jdbc, member, id, result.firstTryCorrectCount()));
            jdbc.update("""
                    INSERT INTO quiz_attempts
                    (tutorial_completion_id, member_id, tutorial_id, score, question_count, passed, submitted_at)
                    VALUES (?, ?, ?, 3, 3, true, CURRENT_TIMESTAMP(6))
                    """, completed, member, id);
            long attempt = jdbc.queryForObject("SELECT id FROM quiz_attempts WHERE tutorial_completion_id = ?",
                    Long.class, completed);
            for (var question : lesson.quiz().questions()) {
                jdbc.update("""
                        INSERT INTO quiz_attempt_answers (quiz_attempt_id, question_id, choice_id, correct, concept_id)
                        VALUES (?, ?, ?, true, ?)
                        """, attempt, question.id(), question.answerId(), question.concept());
            }
        }
        return completions;
    }

    public static long insertCompletion(JdbcTemplate jdbc, long member, String id) {
        return insertCompletion(jdbc, member, id, 1);
    }

    private static long insertCompletion(JdbcTemplate jdbc, long member, String id, int firstTryCorrectCount) {
        jdbc.update("""
                INSERT INTO tutorial_completions
                (member_id, tutorial_id, first_try_correct_count, exhausted_count, completed_at)
                VALUES (?, ?, ?, 0, CURRENT_TIMESTAMP(6))
                """, member, id, firstTryCorrectCount);
        return jdbc.queryForObject("SELECT MAX(id) FROM tutorial_completions WHERE member_id = ? AND tutorial_id = ?",
                Long.class, member, id);
    }

    public static int count(JdbcTemplate jdbc, long member, String id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM tutorial_completions WHERE member_id = ? AND tutorial_id = ?",
                Integer.class, member, id);
    }

    public static List<QuizAnswerRequest> answers() {
        return List.of(new QuizAnswerRequest("q1", "a"), new QuizAnswerRequest("q2", "b"),
                new QuizAnswerRequest("q3", "c"));
    }

    public record Snapshot(List<Map<String, Object>> completions, List<Map<String, Object>> steps,
            List<Map<String, Object>> attempts, List<Map<String, Object>> answers) {
        public List<Integer> stepCounts() {
            return completions.stream().map(completion -> (int) steps.stream()
                    .filter(step -> completion.get("id").equals(step.get("tutorial_completion_id")))
                    .count()).toList();
        }
    }

    public static Snapshot snapshot(JdbcTemplate jdbc, long member) {
        return new Snapshot(
                jdbc.queryForList("SELECT * FROM tutorial_completions WHERE member_id = ? ORDER BY id", member),
                jdbc.queryForList("""
                        SELECT s.* FROM tutorial_step_results s
                        JOIN tutorial_completions c ON c.id = s.tutorial_completion_id
                        WHERE c.member_id = ? ORDER BY s.tutorial_completion_id, s.step_order
                        """, member),
                jdbc.queryForList("SELECT * FROM quiz_attempts WHERE member_id = ? ORDER BY id", member),
                jdbc.queryForList("""
                        SELECT a.* FROM quiz_attempt_answers a JOIN quiz_attempts q ON q.id = a.quiz_attempt_id
                        WHERE q.member_id = ? ORDER BY a.quiz_attempt_id, a.question_id
                        """, member));
    }
}
