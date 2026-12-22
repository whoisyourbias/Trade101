package com.trade101.domain.tutor.content;

import com.trade101.domain.tutor.content.model.Concept;
import com.trade101.domain.tutor.content.model.Tutorial;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.node.ObjectNode;

@Component
public class TutorContentLoader {
    private final ResourcePatternResolver resourcePatternResolver = new PathMatchingResourcePatternResolver();
    private final ObjectReader conceptReader;
    private final ObjectReader tutorialReader;
    private final ObjectReader treeReader;
    private final String basePath;

    @Autowired
    public TutorContentLoader(ObjectMapper objectMapper) {
        this(objectMapper, "classpath:tutor/");
    }

    TutorContentLoader(ObjectMapper objectMapper, String basePath) {
        this.basePath = basePath.endsWith("/") ? basePath : basePath + "/";
        this.conceptReader = objectMapper.readerFor(new TypeReference<List<Concept>>() { })
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        this.treeReader = objectMapper.readerFor(JsonNode.class)
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

        this.tutorialReader = objectMapper.readerFor(Tutorial.class)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    public List<Concept> loadConcepts() {
        Resource resource = resourcePatternResolver.getResource(basePath + "concepts.json");
        JsonNode root = readTree(resource);
        for (JsonNode concept : root) {
            // 이름 누락은 카탈로그에서 수업이 참조하는 개념에 한해 검사한다.
            if (concept.hasNonNull("name")) {
                requireString(concept, "name", location(resource, concept));
            }
        }
        try {
            List<Concept> concepts = conceptReader.readValue(root);
            return List.copyOf(concepts);
        } catch (JacksonException exception) {
            throw new IllegalStateException("튜터 콘텐츠를 읽을 수 없습니다: " + resource.getFilename(), exception);
        }
    }

    public List<Tutorial> loadTutorials() {
        return loadTutorialSources().stream().map(TutorialSource::tutorial).toList();
    }

    public List<TutorialSource> loadTutorialSources() {
        String pattern = basePath + "tutorials/*.json";
        Resource[] resources;
        try {
            resources = resourcePatternResolver.getResources(pattern);
        } catch (IOException exception) {
            throw new IllegalStateException("튜토리얼 콘텐츠 목록을 읽을 수 없습니다: " + pattern, exception);
        }

        List<TutorialSource> tutorials = new ArrayList<>();
        for (Resource resource : resources) {
            tutorials.add(new TutorialSource(readTutorial(resource), resource.getFilename()));
        }
        return List.copyOf(tutorials);
    }

    private JsonNode readTree(Resource resource) {
        try (InputStream inputStream = resource.getInputStream()) {
            return treeReader.readValue(inputStream);
        } catch (IOException | RuntimeException exception) {
            throw new IllegalStateException("튜터 콘텐츠를 읽을 수 없습니다: " + resource.getFilename(), exception);
        }
    }

    private String location(Resource resource, JsonNode item) {
        return resource.getFilename() + " [" + item.path("id").asString("?") + "]";
    }

    private void requireString(JsonNode item, String field, String location) {
        if (!item.path(field).isString()) {
            throw new IllegalStateException(location + " " + field + " 문자열 형식 위반");
        }
    }

    private Tutorial readTutorial(Resource resource) {
        JsonNode root = readTree(resource);
        String location = location(resource, root);
        requireString(root, "title", location);
        requireString(root, "description", location);
        if (!root.path("estimatedMinutes").isIntegralNumber()) {
            throw new IllegalStateException(location + " estimatedMinutes 정수 형식 위반");
        }
        for (JsonNode step : root.path("steps")) {
            String stepLocation = location + "/" + step.path("id").asString("?");
            if (!(step instanceof ObjectNode object) || step.has("expectedAnswer")) {
                throw new IllegalStateException(stepLocation + " 단계 형식 위반");
            }
            if (!step.path("tick").isIntegralNumber() || (step.hasNonNull("guided") && !step.get("guided").isBoolean())) {
                throw new IllegalStateException(stepLocation + " tick 또는 guided 형식 위반");
            }
            // 콘텐츠는 동일한 expected 키를 사용하지만 주문은 배열, 답변은 객체로 읽는다.
            if ("ANSWER".equals(step.path("type").asString()) && step.has("expected")) {
                JsonNode expected = object.remove("expected");
                if (!expected.isObject() || (expected.has("value") && !expected.get("value").isNumber())) {
                    throw new IllegalStateException(stepLocation + " ANSWER expected 형식 위반");
                }
                object.set("expectedAnswer", expected);
            }
        }
        try {
            return tutorialReader.readValue(root);
        } catch (JacksonException error) {
            List<JacksonException.Reference> path = error.getPath();
            if (path.size() >= 2 && "steps".equals(path.get(0).getPropertyName())) {
                int index = path.get(1).getIndex();
                location += "/" + root.path("steps").path(index).path("id").asString("?");
            }
            String field = path.isEmpty() ? "JSON" : path.get(path.size() - 1).getPropertyName();
            throw new IllegalStateException(location + " 튜토리얼 필드 형식 위반 " + field, error);
        }
    }
}
