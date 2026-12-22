package com.trade101.domain.tutor.content;

import tools.jackson.databind.json.JsonMapper;

public final class PracticeCatalog extends TutorContentLoader {
    public PracticeCatalog() {
        super(JsonMapper.builder().build(), "classpath:practice/");
    }

    public static TutorContentCatalog load() {
        return new TutorContentCatalog(new PracticeCatalog());
    }
}
