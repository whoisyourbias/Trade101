package com.trade101;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.repository.TutorialCompletionRepository;
import com.trade101.domain.tutor.repository.TutorialStepResultRepository;
import com.trade101.domain.tutor.sandbox.TutorialAttempts;
import com.trade101.domain.tutor.support.ArchivedHistoryFixtures;
import com.trade101.domain.tutor.support.TutorialAssessmentFixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

class TutorHomeHttpTest extends TutorHttpSupport {
    private static final String HOME = "/api/me/tutor/home";
    private static final String COMPLETE = "/api/me/tutor/tutorials/tutorial-1-1/completions";

    @MockitoSpyBean TutorialCompletionRepository tutorialCompletionRepository;
    @MockitoSpyBean TutorialStepResultRepository tutorialStepResultRepository;

    private record MemberClient(long id, RestClient client, String token) {
    }

    private MemberClient login() {
        var client = authenticatedClient();
        return new MemberClient(memberId, client, csrf(client));
    }

    @Test
    @DisplayName("각 회원의 홈은 완료 직후 갱신되고 퀴즈 미제출·불통과·통과와 재수강으로 달라지지 않는다")
    void getTutorHome_reflectsOnlyOwnCompletions_twoMembers() {
        // given
        var first = login();
        var other = login();
        assertHome(first);
        assertHome(other);

        // when
        long original = complete(first, "tutorial-1-1");
        assertHome(first, "tutorial-1-1");
        assertThat(grade(first, original, false).path("passed").asBoolean()).isFalse();
        assertHome(first, "tutorial-1-1");
        long repeated = complete(first, "tutorial-1-1");
        assertThat(grade(first, repeated, true).path("passed").asBoolean()).isTrue();
        assertHome(first, "tutorial-1-1");
        complete(first, "tutorial-3-1");

        // then
        assertThat(repeated).isNotEqualTo(original);
        assertHome(first, "tutorial-1-1", "tutorial-3-1");
        assertHome(other);
    }

    @Test
    @DisplayName("인증 전과 기존 세션을 무효화한 뒤에는 홈과 완료가 차단되고 새 이력이 없다")
    void getTutorHome_rejectsRequest_invalidSession() {
        // given
        var anonymous = RestClient.create("http://localhost:" + port);
        var member = login();

        // when
        assertError(anonymous.get().uri(HOME), 401, "AUTH_REQUIRED");
        assertError(anonymous.post().uri(COMPLETE).body("{}"), 401, "AUTH_REQUIRED");
        assertError(member.client().post().uri(COMPLETE).contentType(MediaType.APPLICATION_JSON)
                .body(actions("tutorial-1-1")), 403, "CSRF_INVALID");
        jdbc.update("UPDATE members SET auth_version = auth_version + 1 WHERE id = ?", member.id());

        // then
        assertError(member.client().get().uri(HOME), 401, "AUTH_REQUIRED");
        assertError(completionRequest(member), 401, "AUTH_REQUIRED");
        assertThat(completionCount(member)).isZero();
    }

    @Test
    @DisplayName("홈 이력 조회 오류는 500이며 복구 후 기존 완료가 다시 보인다")
    void getTutorHome_restoresStatus_lookupFailure() {
        // given
        var member = login();
        complete(member, "tutorial-1-1");
        doThrow(new IllegalStateException("lookup failure")).when(tutorialCompletionRepository)
                .findCompletedTutorialIds(member.id());

        // when
        assertError(member.client().get().uri(HOME), 500, "INTERNAL_ERROR");
        reset(tutorialCompletionRepository);

        // then
        assertHome(member, "tutorial-1-1");
    }

    @ParameterizedTest(name = "{0} 이력 유무에 따른 {1} 수강 전후 홈")
    @CsvSource({"tutorial-01, tutorial-1-1", "tutorial-02, tutorial-4-2", "tutorial-03, tutorial-3-1"})
    @DisplayName("같은 새 수업을 완료한 두 회원의 홈은 보관 수업 이력과 무관하다")
    void getTutorHome_ignoresArchivedCompletion_beforeAndAfterLesson(String archivedId, String lessonId) {
        // given
        if (lessonId.equals("tutorial-4-2")) {
            assumeTrue(tutorContentCatalog.findTutorial(lessonId).isPresent(), "#173의 4-2 수업 연결 전");
        }
        var returning = login();
        var newcomer = login();
        ArchivedHistoryFixtures.insertCompletion(jdbc, returning.id(), archivedId);
        var before = assertHome(returning);
        assertThat(before).isEqualTo(assertHome(newcomer));

        // when
        complete(returning, lessonId);
        complete(newcomer, lessonId);

        // then
        var after = assertHome(returning, lessonId);
        assertThat(after).isNotEqualTo(before).isEqualTo(assertHome(newcomer, lessonId));
        assertThat(ArchivedHistoryFixtures.count(jdbc, returning.id(), archivedId)).isOne();
        assertThat(ArchivedHistoryFixtures.count(jdbc, newcomer.id(), archivedId)).isZero();
    }

    private JsonNode assertHome(MemberClient member, String... completedIds) {
        var response = member.client().get().uri(HOME).retrieve().toEntity(String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        var body = json.readTree(response.getBody());
        assertThat(body.path("success").asBoolean()).isTrue();
        assertThat(body.path("error").isNull()).isTrue();
        var areas = body.at("/data/areas");
        assertThat(areas.size()).isEqualTo(5);
        var completed = new ArrayList<String>();
        for (LearningArea area : LearningArea.values()) {
            var section = areas.get(area.ordinal());
            assertThat(section.path("area").asString()).isEqualTo(area.name());
            var tutorials = section.path("tutorials");
            var expected = tutorContentCatalog.tutorialsInOrder().stream().filter(item -> item.area() == area).toList();
            assertThat(tutorials.isArray()).isTrue();
            assertThat(tutorials.size()).isEqualTo(expected.size());
            for (int index = 0; index < expected.size(); index++) {
                var lesson = expected.get(index);
                var actual = tutorials.get(index);
                assertThat(actual.path("id").asString()).isEqualTo(lesson.id());
                assertThat(actual.path("order").asInt()).isEqualTo(lesson.order());
                assertThat(actual.path("title").asString()).isEqualTo(lesson.title());
                assertThat(actual.path("description").asString()).isEqualTo(lesson.description());
                assertThat(actual.path("estimatedMinutes").asInt()).isEqualTo(lesson.estimatedMinutes());
                var concepts = lesson.concepts().stream().map(id -> Map.of(
                        "id", id, "name", tutorContentCatalog.findConcept(id).orElseThrow().name())).toList();
                JsonNode expectedConcepts = json.valueToTree(concepts);
                assertThat(actual.path("concepts")).isEqualTo(expectedConcepts);
                String status = actual.path("status").asString();
                assertThat(status).isIn("COMPLETED", "INCOMPLETE");
                assertThat(lesson.id()).isNotIn(ArchivedHistoryFixtures.IDS);
                if (status.equals("COMPLETED")) {
                    completed.add(lesson.id());
                }
            }
        }
        assertThat(completed).containsExactly(completedIds);
        return areas;
    }

    private String actions(String tutorialId) {
        var lesson = tutorContentCatalog.findTutorial(tutorialId).orElseThrow();
        return json.writeValueAsString(Map.of("actions", TutorialAttempts.correct(lesson)));
    }

    private long complete(MemberClient member, String tutorialId) {
        var result = member.client().post().uri("/api/me/tutor/tutorials/{id}/completions", tutorialId)
                .contentType(MediaType.APPLICATION_JSON).header("X-CSRF-TOKEN", member.token())
                .body(actions(tutorialId)).retrieve().toEntity(String.class);
        assertThat(result.getHeaders().getCacheControl()).contains("no-store");
        return json.readTree(result.getBody()).at("/data/completionId").asLong();
    }

    private JsonNode grade(MemberClient member, long completionId, boolean correct) {
        var lesson = tutorContentCatalog.findTutorial("tutorial-1-1").orElseThrow();
        var answers = TutorialAssessmentFixtures.score(lesson, correct ? lesson.quiz().questions().size() : 0);
        return submit(member.client(), member.token(), "/api/me/tutor/tutorial-completions/" + completionId
                + "/quiz-attempt", Map.of("answers", answers));
    }

    private RestClient.RequestHeadersSpec<?> completionRequest(MemberClient member) {
        return member.client().post().uri(COMPLETE).contentType(MediaType.APPLICATION_JSON)
                .header("X-CSRF-TOKEN", member.token()).body(actions("tutorial-1-1"));
    }

    private void assertError(RestClient.RequestHeadersSpec<?> request, int status, String code) {
        request.exchange((sent, response) -> {
            assertThat(response.getStatusCode().value()).isEqualTo(status);
            assertThat(response.getHeaders().getCacheControl()).contains("no-store");
            var body = json.readTree(response.getBody());
            assertThat(body.path("success").asBoolean()).isFalse();
            assertThat(body.path("data").isNull()).isTrue();
            assertThat(body.at("/error/code").asString()).isEqualTo(code);
            assertThat(body.at("/error/message").isString()).isTrue();
            assertThat(body.at("/error/message").asString()).isNotEmpty();
            return null;
        });
    }

    private int completionCount(MemberClient member) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM tutorial_completions WHERE member_id = ?",
                Integer.class, member.id());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("중단하거나 상세 저장이 실패해도 홈 상태가 유지되고 재시도한 회차만 추가된다")
    void complete_preservesHome_stepSaveFailure(boolean repeated) {
        // given
        var member = login();
        if (repeated) {
            complete(member, "tutorial-1-1");
        }
        String[] previous = repeated ? new String[] {"tutorial-1-1"} : new String[0];
        int before = completionCount(member);
        assertHome(member, previous);
        var lesson = tutorContentCatalog.findTutorial("tutorial-1-1").orElseThrow();
        var first = TutorialAttempts.correct(lesson).get(0);
        submit(member.client(), member.token(), "/api/me/tutor/tutorials/tutorial-1-1/checkpoints",
                Map.of("actions", List.of(first)));
        assertHome(member, previous);
        assertThat(completionCount(member)).isEqualTo(before);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("step save failure");
        }).doCallRealMethod().when(tutorialStepResultRepository).saveAll(anyLong(), anyList());

        // when
        assertError(completionRequest(member), 500, "INTERNAL_ERROR");
        assertThat(completionCount(member)).isEqualTo(before);
        assertHome(member, previous);
        long retry = complete(member, "tutorial-1-1");

        // then
        assertThat(completionCount(member)).isEqualTo(before + 1);
        assertThat(stepCount(retry)).isEqualTo(7);
        assertHome(member, "tutorial-1-1");
    }

    @Test
    @DisplayName("목록에서 빠진 수업과 과거 합계만 있는 회차는 보존하고 재수강에만 상세 결과를 저장한다")
    void complete_addsStepsOnlyToNewCompletion_legacyHistory() {
        // given
        var member = login();
        String insert = """
                INSERT INTO tutorial_completions
                    (member_id, tutorial_id, first_try_correct_count, exhausted_count, completed_at)
                VALUES (?, ?, 2, 0, NOW())
                """;
        jdbc.update(insert, member.id(), "removed");
        assertHome(member);
        jdbc.update(insert, member.id(), "tutorial-1-1");
        long legacyId = jdbc.queryForObject("""
                SELECT id FROM tutorial_completions WHERE tutorial_id = 'tutorial-1-1' AND member_id = ?
                """, Long.class, member.id());
        assertHome(member, "tutorial-1-1");

        // when
        long newId = complete(member, "tutorial-1-1");

        // then
        assertThat(completionCount(member)).isEqualTo(3);
        assertThat(newId).isNotEqualTo(legacyId);
        assertThat(stepCount(legacyId)).isZero();
        assertThat(stepCount(newId)).isEqualTo(7);
        assertHome(member, "tutorial-1-1");
    }

    private int stepCount(long completionId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM tutorial_step_results WHERE tutorial_completion_id = ?",
                Integer.class, completionId);
    }
}
