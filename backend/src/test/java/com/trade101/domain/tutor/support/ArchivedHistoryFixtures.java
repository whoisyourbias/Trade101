package com.trade101.domain.tutor.support;

import com.trade101.domain.tutor.dto.QuizAnswerRequest;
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
        for (String id : IDS) {
            long completed = insertCompletion(jdbc, member, id);
            completions.add(completed);
            completions.add(insertCompletion(jdbc, member, id));
            jdbc.update("""
                    INSERT INTO quiz_attempts
                    (tutorial_completion_id, member_id, tutorial_id, score, question_count, passed, submitted_at)
                    VALUES (?, ?, ?, 3, 3, true, CURRENT_TIMESTAMP(6))
                    """, completed, member, id);
            long attempt = jdbc.queryForObject("SELECT id FROM quiz_attempts WHERE tutorial_completion_id = ?",
                    Long.class, completed);
            var concepts = switch (id) {
                case "tutorial-01" -> List.of("order-type", "order-type", "order-type");
                case "tutorial-02" -> List.of("buy-and-sell", "unrealized-realized-pnl", "unrealized-realized-pnl");
                default -> List.of("order-execution", "deposit-and-orderable-cash", "deposit-and-orderable-cash");
            };
            for (int i = 0; i < 3; i++) {
                String choices = id.equals("tutorial-03") ? "bcd" : "abc";
                jdbc.update("""
                        INSERT INTO quiz_attempt_answers (quiz_attempt_id, question_id, choice_id, correct, concept_id)
                        VALUES (?, ?, ?, true, ?)
                        """, attempt, "q" + (i + 1), choices.substring(i, i + 1), concepts.get(i));
            }
        }
        return completions;
    }

    public static long insertCompletion(JdbcTemplate jdbc, long member, String id) {
        jdbc.update("""
                INSERT INTO tutorial_completions
                (member_id, tutorial_id, first_try_correct_count, exhausted_count, completed_at)
                VALUES (?, ?, 1, 0, CURRENT_TIMESTAMP(6))
                """, member, id);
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

    public static List<List<Map<String, Object>>> snapshot(JdbcTemplate jdbc, long member) {
        return List.of(jdbc.queryForList("SELECT * FROM tutorial_completions WHERE member_id = ? ORDER BY id", member),
                jdbc.queryForList("SELECT * FROM quiz_attempts WHERE member_id = ? ORDER BY id", member),
                jdbc.queryForList("""
                        SELECT a.* FROM quiz_attempt_answers a JOIN quiz_attempts q ON q.id = a.quiz_attempt_id
                        WHERE q.member_id = ? ORDER BY a.quiz_attempt_id, a.question_id
                        """, member));
    }
}
