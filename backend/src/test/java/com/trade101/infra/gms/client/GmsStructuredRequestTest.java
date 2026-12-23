package com.trade101.infra.gms.client;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class GmsStructuredRequestTest {
    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    @DisplayName("호출별 입력 상한이 0 이하이면 요청 생성을 거절한다")
    void constructor_rejectsLimit_nonPositiveMaxInputLength(int limit) {
        // given
        var schema = JsonMapper.builder().build().readTree("{}");

        // when
        var failure = org.assertj.core.api.Assertions.catchThrowable(() ->
                new GmsStructuredRequest("규칙", "데이터", "answer", schema, limit));

        // then
        assertThat(failure).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("양수 상한과 지시문·입력·스키마를 요청에 보관한다")
    void constructor_preservesFields_positiveMaxInputLength() {
        // given
        var schema = JsonMapper.builder().build().readTree("{\"type\":\"object\"}");

        // when
        var request = new GmsStructuredRequest("규칙", "데이터", "answer", schema, 40000);

        // then
        assertThat(request.instructions()).isEqualTo("규칙");
        assertThat(request.input()).isEqualTo("데이터");
        assertThat(request.schemaName()).isEqualTo("answer");
        assertThat(request.jsonSchema()).isEqualTo(schema);
        assertThat(request.maxInputLength()).isEqualTo(40000);
    }
}
