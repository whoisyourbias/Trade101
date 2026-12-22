package com.trade101.domain.tutor.content;

import com.trade101.domain.tutor.content.model.Concept;
import com.trade101.domain.tutor.content.model.Tutorial;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.springframework.core.io.DefaultResourceLoader;
import tools.jackson.databind.json.JsonMapper;

public final class CurriculumCatalog {
    private static final String ROOT = "classpath:tutor/";

    private CurriculumCatalog() {
    }

    public static Tutorial lesson(String number, Path directory) throws IOException {
        String id = "tutorial-" + number;
        return selected(ROOT, Set.of(id), directory).findTutorial(id).orElseThrow();
    }

    static TutorContentCatalog selected(String root, Set<String> ids, Path directory) throws IOException {
        var files = Files.createDirectories(Files.createTempDirectory(Files.createDirectories(directory), "subset").resolve("tutorials"));
        for (String id : ids) {
            String filename = id + ".json";
            var resource = new DefaultResourceLoader().getResource(root + "tutorials/" + filename);
            try (var input = resource.getInputStream()) {
                Files.copy(input, files.resolve(filename));
            }
        }
        return all(files.getParent().toUri().toString());
    }

    public static TutorContentCatalog archive() {
        return all("classpath:tutor/archive/");
    }

    public static TutorContentCatalog all(String root) {
        var mapper = JsonMapper.builder().build();
        return new TutorContentCatalog(new TutorContentLoader(mapper, root) {
            @Override
            public List<Concept> loadConcepts() {
                return new TutorContentLoader(mapper).loadConcepts();
            }
        });
    }
}
