package com.trade101.domain.tutor.content;

import com.trade101.domain.tutor.content.model.Concept;
import com.trade101.domain.tutor.content.model.Tutorial;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class TutorContentCatalog {
    private final List<Concept> concepts;
    private final List<Tutorial> tutorials;

    public TutorContentCatalog(TutorContentLoader tutorContentLoader) {
        this.concepts = List.copyOf(tutorContentLoader.loadConcepts());
        List<TutorContentLoader.TutorialSource> sources = tutorContentLoader.loadTutorialSources();
        new TutorContentValidator().validate(concepts, sources);
        this.tutorials = sources.stream().map(TutorContentLoader.TutorialSource::tutorial)
                .sorted(Comparator.comparingInt(Tutorial::order))
                .toList();
    }

    public Optional<Concept> findConcept(String id) {
        return concepts.stream().filter(concept -> concept.id().equals(id)).findFirst();
    }

    public List<Concept> concepts() {
        return concepts;
    }

    public List<Tutorial> tutorialsInOrder() {
        return tutorials;
    }

    public Optional<Tutorial> findTutorial(String id) {
        return tutorials.stream().filter(tutorial -> tutorial.id().equals(id)).findFirst();
    }
}
