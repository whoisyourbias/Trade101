package com.trade101.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@WebMvcTest(JsonRequestParsingTest.TestController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({WebConfig.class, JsonRequestParsingTest.TestController.class})
class JsonRequestParsingTest {
    @Autowired MockMvc mvc;
    @Autowired JsonMapper sharedMapper;

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"name\":\"one\",\"name\":\"two\"}",
            "{\"name\":\"one\",\"name\":\"one\"}",
            "{\"ignored\":{\"a\":1,\"a\":2}}",
            "{\"ignored\":[{\"a\":1,\"a\":2}]}"
    })
    @DisplayName("DTO와 트리 요청의 중복 키는 중첩과 무시되는 필드에서도 거절한다")
    void read_rejectsDuplicates_duplicateObjectKeys(String body) throws Exception {
        // given
        for (String endpoint : new String[] {"dto", "tree"}) {
            // when
            var result = mvc.perform(post("/test/json/" + endpoint)
                    .contentType("application/json").content(body));
            // then
            result.andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"name\":\"one\",\"left\":{\"a\":1},\"right\":{\"a\":2}}",
            "{\"ignored\":[{\"a\":1},{\"a\":2}]}",
            "{\"a\":1,\"nested\":{\"a\":2}}"
    })
    @DisplayName("서로 다른 객체의 동일 키는 허용한다")
    void read_acceptsRepeatedNames_separateObjects(String body) throws Exception {
        // given
        for (String endpoint : new String[] {"dto", "tree"}) {
            // when
            var result = mvc.perform(post("/test/json/" + endpoint)
                    .contentType("application/json").content(body));
            // then
            result.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ok"));
        }
    }

    @Test
    @DisplayName("MVC 요청 설정은 외부 응답용 공유 mapper에 전파되지 않는다")
    void configureMessageConverters_preservesSharedMapper_mvcConfigured() {
        // given
        String body = "{\"a\":1,\"a\":2}";
        // when
        var parsed = sharedMapper.readTree(body);
        // then
        assertThat(sharedMapper.isEnabled(StreamReadFeature.STRICT_DUPLICATE_DETECTION)).isFalse();
        assertThat(parsed.get("a").intValue()).isEqualTo(2);
    }

    record Body(String name) {}

    @RestController
    static class TestController {
        @PostMapping("/test/json/dto")
        Map<String, String> dto(@RequestBody Body body) {
            return Map.of("status", "ok");
        }

        @PostMapping("/test/json/tree")
        Map<String, String> tree(@RequestBody JsonNode body) {
            return Map.of("status", "ok");
        }
    }
}
