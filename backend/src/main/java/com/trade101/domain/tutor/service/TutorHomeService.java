package com.trade101.domain.tutor.service;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.Concept;
import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.dto.ConceptResponse;
import com.trade101.domain.tutor.dto.TutorHomeAreaResponse;
import com.trade101.domain.tutor.dto.TutorHomeResponse;
import com.trade101.domain.tutor.dto.TutorHomeTutorialResponse;
import com.trade101.domain.tutor.dto.TutorialStatus;
import com.trade101.domain.tutor.repository.TutorialCompletionRepository;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TutorHomeService {
    private final TutorContentCatalog tutorContentCatalog;
    private final TutorialCompletionRepository tutorialCompletionRepository;

    public TutorHomeService(TutorContentCatalog tutorContentCatalog,
            TutorialCompletionRepository tutorialCompletionRepository) {
        this.tutorContentCatalog = tutorContentCatalog;
        this.tutorialCompletionRepository = tutorialCompletionRepository;
    }

    @Transactional(readOnly = true)
    public TutorHomeResponse getTutorHome(long memberId) {
        Set<String> completedIds = tutorialCompletionRepository.findCompletedTutorialIds(memberId);
        Map<LearningArea, List<TutorHomeTutorialResponse>> tutorialsByArea = new EnumMap<>(LearningArea.class);
        for (LearningArea area : LearningArea.values()) {
            tutorialsByArea.put(area, new ArrayList<>());
        }
        for (Tutorial tutorial : tutorContentCatalog.tutorialsInOrder()) {
            TutorialStatus status = completedIds.contains(tutorial.id())
                    ? TutorialStatus.COMPLETED : TutorialStatus.INCOMPLETE;
            tutorialsByArea.get(tutorial.area()).add(toTutorialResponse(tutorial, status));
        }
        List<TutorHomeAreaResponse> areas = tutorialsByArea.entrySet().stream()
                .map(entry -> new TutorHomeAreaResponse(entry.getKey(), entry.getValue()))
                .toList();
        return new TutorHomeResponse(areas);
    }

    private TutorHomeTutorialResponse toTutorialResponse(Tutorial tutorial, TutorialStatus status) {
        List<ConceptResponse> concepts = tutorial.concepts().stream().map(this::toConceptResponse).toList();
        return new TutorHomeTutorialResponse(tutorial.id(), tutorial.order(), tutorial.title(), tutorial.description(),
                concepts, tutorial.estimatedMinutes(), status);
    }

    private ConceptResponse toConceptResponse(String conceptId) {
        Concept concept = tutorContentCatalog.findConcept(conceptId).orElseThrow();
        return new ConceptResponse(concept.id(), concept.name());
    }
}
