package com.trade101.domain.tutor.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.sandbox.StepFinalResult;
import com.trade101.domain.tutor.sandbox.StepFinalResult.FinalResult;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

class TutorialStepResultRepositoryTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TutorialStepResultRepository repository = new TutorialStepResultRepository(jdbc);
    private final List<StepFinalResult> steps = List.of(
            new StepFinalResult("s1", StepType.ACTION, "order", true, true, FinalResult.CORRECT),
            new StepFinalResult("S1", StepType.ANSWER, "order", false, false, FinalResult.EXHAUSTED));

    @Test
    @DisplayName("개념이 같고 대소문자만 다른 단계도 회차별로 1부터 순서대로 한 번에 삽입한다")
    void saveAll_bindsEachStepInOrder_twoCompletions() {
        // given
        when(jdbc.batchUpdate(anyString(), anyList())).thenReturn(new int[] {1, 1});
        ArgumentCaptor<List<Object[]>> batches = ArgumentCaptor.captor();

        // when
        repository.saveAll(17L, steps);
        repository.saveAll(23L, steps);

        // then
        verify(jdbc, times(2)).batchUpdate(anyString(), batches.capture());
        for (int index = 0; index < 2; index++) {
            long completionId = List.of(17L, 23L).get(index);
            assertThat(batches.getAllValues().get(index)).containsExactly(
                    new Object[] {completionId, 1, "s1", "ACTION", "order", true, true, "CORRECT"},
                    new Object[] {completionId, 2, "S1", "ANSWER", "order", false, false, "EXHAUSTED"});
        }
    }

    @Test
    @DisplayName("배치 응답 누락이나 실패, 한 건이 아닌 갱신은 회차 저장을 중단한다")
    void saveAll_throws_incompleteBatch() {
        // given
        for (int[] counts : List.of(new int[] {1}, new int[] {1, 0}, new int[] {2, 1},
                new int[] {1, Statement.EXECUTE_FAILED})) {
            when(jdbc.batchUpdate(anyString(), anyList())).thenReturn(counts);

            // when
            // then
            assertThatThrownBy(() -> repository.saveAll(17L, steps)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    @DisplayName("성공한 삽입의 건수를 드라이버가 제공하지 않아도 정상 처리한다")
    void saveAll_acceptsBatch_successWithoutCount() {
        // given
        when(jdbc.batchUpdate(anyString(), anyList())).thenReturn(new int[] {1, Statement.SUCCESS_NO_INFO});

        // when
        // then
        assertThatCode(() -> repository.saveAll(17L, steps)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("데이터베이스의 무결성 오류를 호출자에게 전파한다")
    void saveAll_propagatesException_jdbcFailure() {
        // given
        var error = new DataIntegrityViolationException("duplicate");
        when(jdbc.batchUpdate(anyString(), anyList())).thenThrow(error);

        // when
        // then
        assertThatThrownBy(() -> repository.saveAll(17L, steps)).isSameAs(error);
    }
}
