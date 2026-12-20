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
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

@Component
public class TutorContentLoader {
    private final ResourcePatternResolver resourcePatternResolver = new PathMatchingResourcePatternResolver();
    private final ObjectReader conceptReader;
    private final ObjectReader tutorialReader;
    private final String basePath;

    @Autowired
    public TutorContentLoader(ObjectMapper objectMapper) {
        this(objectMapper, "classpath:tutor/");
    }

    TutorContentLoader(ObjectMapper objectMapper, String basePath) {
        this.basePath = basePath.endsWith("/") ? basePath : basePath + "/";
        this.conceptReader = objectMapper.readerFor(new TypeReference<List<Concept>>() { })
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        this.tutorialReader = objectMapper.readerFor(Tutorial.class)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    public List<Concept> loadConcepts() {
        Resource resource = resourcePatternResolver.getResource(basePath + "concepts.json");
        List<Concept> concepts = read(resource, conceptReader);
        return List.copyOf(concepts);
    }

    public List<Tutorial> loadTutorials() {
        return loadTutorialSources().stream().map(TutorialSource::tutorial).toList();
    }

    public record TutorialSource(Tutorial tutorial, String filename) {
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
            tutorials.add(new TutorialSource(read(resource, tutorialReader), resource.getFilename()));
        }
        return List.copyOf(tutorials);
    }

    private <T> T read(Resource resource, ObjectReader objectReader) {
        try (InputStream inputStream = resource.getInputStream()) {
            return objectReader.readValue(inputStream);
        } catch (IOException | RuntimeException exception) {
            throw new IllegalStateException("튜터 콘텐츠를 읽을 수 없습니다: " + resource.getFilename(), exception);
        }
    }
}
