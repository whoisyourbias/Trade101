package com.trade101.domain.tutor.content;

import com.trade101.domain.tutor.content.model.Concept;
import java.util.List;
import java.util.stream.Stream;
import tools.jackson.databind.json.JsonMapper;

public final class PracticeCatalog extends TutorContentLoader {
    public PracticeCatalog() {
        super(JsonMapper.builder().build(), "classpath:practice/");
    }

    public static TutorContentCatalog load() {
        return new TutorContentCatalog(new PracticeCatalog());
    }

    @Override
    public List<Concept> loadConcepts() {
        return Stream.concat(packaged().loadConcepts().stream(), super.loadConcepts().stream()).toList();
    }

    @Override
    public List<TutorialSource> loadTutorialSources() {
        return Stream.concat(packaged().loadTutorialSources().stream(), super.loadTutorialSources().stream()).toList();
    }

    private TutorContentLoader packaged() {
        return new TutorContentLoader(JsonMapper.builder().build());
    }
}
