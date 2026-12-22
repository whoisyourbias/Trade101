package com.trade101.infra.gms.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.trade101.domain.tutor.gateway.ReportWritingFailure;
import com.trade101.domain.tutor.report.ReportNarrative;
import com.trade101.infra.gms.client.GmsStructuredRequest;
import com.trade101.infra.gms.client.GmsTextClient;
import com.trade101.infra.gms.error.GmsException;
import com.trade101.infra.gms.error.GmsFailureType;
import java.io.IOException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

class GmsLearningReportWriterTest {
    private final GmsTextClient gmsTextClient = mock(GmsTextClient.class);
    private final GmsLearningReportWriter writer = new GmsLearningReportWriter(gmsTextClient,
            JsonMapper.builder().build());

    @Test
    @DisplayName("지시문·학습 데이터·호출별 상한과 고정 출력 스키마를 한 번 전달한다")
    void write_returnsNarrative_structuredResponse() {
        // given
        var expected = new ReportNarrative("요약", "강점", "보완", null, "조언");
        when(gmsTextClient.generateStructured(any(), eq(ReportNarrative.class))).thenReturn(expected);
        var request = ArgumentCaptor.forClass(GmsStructuredRequest.class);

        // when
        var actual = writer.write("instructions", "data", 40000);

        // then
        assertThat(actual).isEqualTo(expected);
        verify(gmsTextClient).generateStructured(request.capture(), eq(ReportNarrative.class));
        assertThat(request.getValue().instructions()).isEqualTo("instructions");
        assertThat(request.getValue().input()).isEqualTo("data");
        assertThat(request.getValue().maxInputLength()).isEqualTo(40000);
        assertThat(request.getValue().schemaName()).isEqualTo("learning_report");
        var schema = request.getValue().jsonSchema();
        assertThat(schema.path("additionalProperties").asBoolean()).isFalse();
        assertThat(schema.path("required")).hasSize(5);
        assertThat(schema.path("properties").path("growth").path("type").toString())
                .isEqualTo("[\"string\",\"null\"]");
    }

    @Test
    @DisplayName("모든 GMS 실패는 같은 유형의 도메인 예외로 바꾸고 원인 원문을 연결하지 않는다")
    void write_translatesEveryFailure_allGmsFailureTypes() {
        // given
        for (var type : GmsFailureType.values()) {
            reset(gmsTextClient);
            when(gmsTextClient.generateStructured(any(), eq(ReportNarrative.class)))
                    .thenThrow(new GmsException(type, new IOException("민감한 응답 원문")));

            // when
            // then
            assertThatThrownBy(() -> writer.write("instructions", "data", 40000))
                    .isInstanceOf(ReportWritingFailure.class).hasMessage(type.name()).hasNoCause()
                    .satisfies(failure -> assertThat(((ReportWritingFailure) failure).getFailureType().name())
                            .isEqualTo(type.name()));
            verify(gmsTextClient).generateStructured(any(), eq(ReportNarrative.class));
        }
    }
}
