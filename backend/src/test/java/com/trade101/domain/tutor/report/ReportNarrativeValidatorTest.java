package com.trade101.domain.tutor.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.trade101.domain.tutor.gateway.ReportWritingFailure;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReportNarrativeValidatorTest {
    private final ReportNarrativeValidator reportNarrativeValidator = new ReportNarrativeValidator();

    @Test
    @DisplayName("필수 문장의 누락·빈 문자열·유니코드 공백은 원문 없는 실패로 분류한다")
    void validate_rejectsBlank_eachRequiredField() {
        // given
        for (int index : List.of(0, 1, 2, 4)) {
            for (String blank : Arrays.asList(null, "", " \t\n", "\u00a0\u2003")) {
                String[] fields = {"요약", "강점", "보완", null, "조언"};
                fields[index] = blank;
                var narrative = narrative(fields);

                // when
                // then
                assertThatThrownBy(() -> reportNarrativeValidator.validate(narrative, true))
                        .isInstanceOf(ReportWritingFailure.class).hasMessage("INVALID_NARRATIVE").hasNoCause();
            }
        }
        assertThatThrownBy(() -> reportNarrativeValidator.validate(null, true))
                .isInstanceOf(ReportWritingFailure.class);
    }

    @Test
    @DisplayName("서로게이트 쌍도 한 글자로 세며 각 필드 상한은 허용하고 한 글자 초과는 거절한다")
    void validate_countsCodePoints_eachFieldBoundary() {
        // given
        int[] limits = {100, 400, 400, 400, 200};
        for (int index = 0; index < limits.length; index++) {
            String[] fields = {"요약", "강점", "보완", "성장", "조언"};
            fields[index] = "😀".repeat(limits[index]);
            var boundary = narrative(fields);
            fields[index] += "가";
            var exceeded = narrative(fields);

            // when
            var accepted = reportNarrativeValidator.validate(boundary, true);

            // then
            assertThat(accepted).isEqualTo(boundary);
            assertThatThrownBy(() -> reportNarrativeValidator.validate(exceeded, true))
                    .isInstanceOf(ReportWritingFailure.class);
        }
    }

    @Test
    @DisplayName("비교 이력이 없으면 성장 문장을 비우며 비교 이력이 있어도 null은 허용한다")
    void validate_clearsGrowth_noComparableHistory() {
        // given
        var narrative = new ReportNarrative("요약", "강점", "보완", "성장".repeat(401), "조언");
        var withoutGrowth = new ReportNarrative("요약", "강점", "보완", null, "조언");

        // when
        var corrected = reportNarrativeValidator.validate(narrative, false);

        // then
        assertThat(corrected).isEqualTo(withoutGrowth);
        assertThat(reportNarrativeValidator.validate(withoutGrowth, true)).isEqualTo(withoutGrowth);
    }

    private ReportNarrative narrative(String[] fields) {
        return new ReportNarrative(fields[0], fields[1], fields[2], fields[3], fields[4]);
    }
}
