package com.trade101.domain.tutor.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.TutorContentLoader;
import com.trade101.domain.tutor.content.TutorialSource;
import com.trade101.domain.tutor.content.model.Concept;
import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.dto.ConceptResponse;
import com.trade101.domain.tutor.dto.TutorHomeAreaResponse;
import com.trade101.domain.tutor.dto.TutorHomeTutorialResponse;
import com.trade101.domain.tutor.dto.TutorialStatus;
import com.trade101.domain.tutor.repository.TutorialCompletionRepository;
import com.trade101.domain.tutor.support.TutorContentFixtures;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class TutorHomeServiceTest {
    private static final List<String> LESSON_IDS = List.of("tutorial-1-1", "tutorial-3-1", "tutorial-5-1");

    private final TutorialCompletionRepository repository = mock(TutorialCompletionRepository.class);
    private final TutorContentLoader loader = mock(TutorContentLoader.class);

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4, 5, 6, 7})
    @DisplayName("세 영역에서 선택한 수업의 모든 완료 조합에서 두 상태 필터가 중복과 누락 없이 전체를 구성한다")
    void getTutorHome_partitionsAllTutorials_completionCombinations(int mask) {
        // given
        var service = defaultService();
        var ids = LESSON_IDS;
        var completed = new HashSet<String>();
        for (int index = 0; index < ids.size(); index++) {
            if ((mask & (1 << index)) != 0) {
                completed.add(ids.get(index));
            }
        }
        when(repository.findCompletedTutorialIds(7)).thenReturn(completed);

        // when
        var areas = service.getTutorHome(7).areas();

        // then
        verify(repository).findCompletedTutorialIds(7);
        verifyNoMoreInteractions(repository);
        assertThat(areas).extracting(TutorHomeAreaResponse::area).containsExactly(LearningArea.values());
        assertThat(areas.get(1).tutorials()).isEmpty();
        assertThat(areas.get(3).tutorials()).isEmpty();
        var lessons = areas.stream().flatMap(area -> area.tutorials().stream()).toList();
        assertThat(lessons).extracting(TutorHomeTutorialResponse::id).containsExactlyElementsOf(ids);
        var done = filter(lessons, TutorialStatus.COMPLETED);
        var remaining = filter(lessons, TutorialStatus.INCOMPLETE);
        assertThat(done).containsExactlyElementsOf(ids.stream().filter(completed::contains).toList());
        assertThat(remaining).containsExactlyElementsOf(ids.stream().filter(id -> !completed.contains(id)).toList());
        assertThat(done).noneMatch(remaining::contains);
        assertThat(lessons.get(1).concepts()).extracting(ConceptResponse::id)
                .containsExactly("cash-and-holding-change", "deposit-and-orderable-cash");
    }

    @Test
    @DisplayName("수업 ID 대소문자를 구분하고 영역 안의 수업과 개념 등록 순서를 지킨다")
    void getTutorHome_preservesOrder_reverseRegistration() {
        // given
        var second = TutorContentFixtures.tutorial().order(2).id("Study").build();
        var first = TutorContentFixtures.tutorial().order(1).id("study")
                .concepts(List.of("limit-order", "market-order")).build();
        when(loader.loadConcepts()).thenReturn(List.of(TutorContentFixtures.concepts().get(0),
                new Concept("limit-order", "지정가 주문", "가격을 지정하는 주문", null)));
        when(loader.loadTutorialSources()).thenReturn(List.of(new TutorialSource(second, "second.json"),
                new TutorialSource(first, "first.json")));
        when(repository.findCompletedTutorialIds(7)).thenReturn(Set.of("Study", "removed"));
        var service = new TutorHomeService(new TutorContentCatalog(loader), repository);

        // when
        var areas = service.getTutorHome(7).areas();

        // then
        var lessons = areas.get(0).tutorials();
        assertThat(lessons).extracting(TutorHomeTutorialResponse::id).containsExactly("study", "Study");
        assertThat(lessons).extracting(TutorHomeTutorialResponse::status)
                .containsExactly(TutorialStatus.INCOMPLETE, TutorialStatus.COMPLETED);
        assertThat(lessons.get(0).concepts()).containsExactly(
                new ConceptResponse("limit-order", "지정가 주문"), new ConceptResponse("market-order", "시장가 주문"));
        assertThat(areas.subList(1, 5)).allMatch(area -> area.tutorials().isEmpty());
    }

    @Test
    @DisplayName("목록에서 빠진 수업만 완료한 회원에게는 현재 수업이 전부 미완료다")
    void getTutorHome_returnsAllIncomplete_removedTutorialOnly() {
        // given
        var service = defaultService();
        when(repository.findCompletedTutorialIds(7)).thenReturn(Set.of("tutorial-01", "tutorial-02", "tutorial-03"));

        // when
        var areas = service.getTutorHome(7).areas();

        // then
        assertThat(areas).flatExtracting(TutorHomeAreaResponse::tutorials).hasSize(3)
                .allMatch(lesson -> lesson.status() == TutorialStatus.INCOMPLETE);
    }

    @Test
    @DisplayName("이력 조회에 실패하면 미완료로 간주하지 않고 예외를 전달한다")
    void getTutorHome_propagatesFailure_historyUnavailable() {
        // given
        var service = defaultService();
        var error = new IllegalStateException();
        when(repository.findCompletedTutorialIds(7)).thenThrow(error);

        // when
        // then
        assertThatThrownBy(() -> service.getTutorHome(7)).isSameAs(error);
    }

    private TutorHomeService defaultService() {
        var packaged = new TutorContentLoader(JsonMapper.builder().build());
        when(loader.loadConcepts()).thenReturn(packaged.loadConcepts());
        when(loader.loadTutorialSources()).thenReturn(packaged.loadTutorialSources().stream()
                .filter(source -> LESSON_IDS.contains(source.tutorial().id())).toList());
        return new TutorHomeService(new TutorContentCatalog(loader), repository);
    }

    private List<String> filter(List<TutorHomeTutorialResponse> lessons, TutorialStatus status) {
        return lessons.stream().filter(lesson -> lesson.status() == status).map(TutorHomeTutorialResponse::id).toList();
    }
}
