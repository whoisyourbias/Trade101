package com.trade101.domain.tutor.service;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.Scenario;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.dto.ScenarioResponse;
import com.trade101.domain.tutor.dto.ScenarioStockResponse;
import com.trade101.domain.tutor.dto.TutorialDetailResponse;
import com.trade101.domain.tutor.dto.TutorialStepResponse;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class TutorialProgressService {
    private final TutorContentCatalog tutorContentCatalog;

    public TutorialProgressService(TutorContentCatalog tutorContentCatalog) {
        this.tutorContentCatalog = tutorContentCatalog;
    }

    public TutorialDetailResponse getTutorial(String tutorialId) {
        Tutorial tutorial = tutorContentCatalog.findTutorial(tutorialId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        List<TutorialStepResponse> steps = tutorial.steps().stream().map(this::toStepResponse).toList();
        return new TutorialDetailResponse(tutorial.id(), tutorial.title(), toScenarioResponse(tutorial.scenario()), steps);
    }

    private ScenarioResponse toScenarioResponse(Scenario scenario) {
        List<ScenarioStockResponse> stocks = scenario.stocks().stream()
                .map(stock -> new ScenarioStockResponse(stock.symbol(), stock.name(), stock.prices())).toList();
        return new ScenarioResponse(scenario.initialCash(), stocks);
    }

    private TutorialStepResponse toStepResponse(Step step) {
        return new TutorialStepResponse(step.id(), step.type(), step.tick(), step.concept(), step.instruction(), step.allowedActions());
    }
}
