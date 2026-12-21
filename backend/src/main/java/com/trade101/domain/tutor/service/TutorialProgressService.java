package com.trade101.domain.tutor.service;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.Scenario;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.dto.AppliedActionResponse;
import com.trade101.domain.tutor.dto.CheckpointResponse;
import com.trade101.domain.tutor.dto.HoldingResponse;
import com.trade101.domain.tutor.dto.PendingOrderResponse;
import com.trade101.domain.tutor.dto.PortfolioResponse;
import com.trade101.domain.tutor.dto.ScenarioResponse;
import com.trade101.domain.tutor.dto.ScenarioStockResponse;
import com.trade101.domain.tutor.dto.StepPortfolioResponse;
import com.trade101.domain.tutor.dto.TutorialDetailResponse;
import com.trade101.domain.tutor.dto.TutorialStepResponse;
import com.trade101.domain.tutor.sandbox.ActionLogViolation;
import com.trade101.domain.tutor.sandbox.ReplayResult;
import com.trade101.domain.tutor.sandbox.SandboxAction;
import com.trade101.domain.tutor.sandbox.SandboxPortfolio;
import com.trade101.domain.tutor.sandbox.StepOutcome;
import com.trade101.domain.tutor.sandbox.StepResult;
import com.trade101.domain.tutor.sandbox.TutorialSandbox;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class TutorialProgressService {
    private static final String INSUFFICIENT_CASH_FEEDBACK = "현금이 부족해요. 주문 금액을 줄여 보세요.";
    private static final String INSUFFICIENT_QUANTITY_FEEDBACK = "보유 수량이 부족해요. 팔 수 있는 수량을 확인해 보세요.";
    private final TutorContentCatalog tutorContentCatalog;
    private final TutorialSandbox tutorialSandbox = new TutorialSandbox();

    public TutorialProgressService(TutorContentCatalog tutorContentCatalog) {
        this.tutorContentCatalog = tutorContentCatalog;
    }

    public TutorialDetailResponse getTutorial(String tutorialId) {
        Tutorial tutorial = findTutorial(tutorialId);
        List<TutorialStepResponse> steps = tutorial.steps().stream().map(this::toStepResponse).toList();
        return new TutorialDetailResponse(tutorial.id(), tutorial.title(), toScenarioResponse(tutorial.scenario()), steps);
    }

    public CheckpointResponse check(String tutorialId, List<SandboxAction> actions) {
        Tutorial tutorial = findTutorial(tutorialId);
        ReplayResult replayResult;
        try {
            replayResult = tutorialSandbox.replay(tutorial, actions);
        } catch (ActionLogViolation exception) {
            throw new BusinessException(ErrorCode.TUTOR_ACTION_LOG_INVALID);
        }

        StepOutcome outcome = replayResult.outcomes().get(replayResult.outcomes().size() - 1);
        Step step = tutorial.steps().stream().filter(candidate -> candidate.id().equals(outcome.stepId()))
                .findFirst().orElseThrow();
        boolean canRetry = outcome.result() == StepResult.INCORRECT || outcome.result() == StepResult.REJECTED;
        return new CheckpointResponse(outcome.stepId(), outcome.attempt(), outcome.result(), feedback(step, outcome),
                canRetry, toAppliedActionResponse(outcome.appliedSolution()), toPortfolioResponse(replayResult.portfolio()));
    }

    public StepPortfolioResponse getStepPortfolio(String tutorialId, String stepId, List<SandboxAction> actions) {
        Tutorial tutorial = findTutorial(tutorialId);
        Step targetStep = tutorial.steps().stream().filter(step -> step.id().equals(stepId)).findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INPUT));

        SandboxPortfolio portfolio;
        try {
            portfolio = tutorialSandbox.portfolioAt(tutorial, actions, targetStep);
        } catch (ActionLogViolation exception) {
            throw new BusinessException(ErrorCode.TUTOR_ACTION_LOG_INVALID);
        }
        return new StepPortfolioResponse(targetStep.id(), toPortfolioResponse(portfolio));
    }

    private Tutorial findTutorial(String tutorialId) {
        return tutorContentCatalog.findTutorial(tutorialId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private String feedback(Step step, StepOutcome outcome) {
        return switch (outcome.result()) {
            case CORRECT -> step.feedback().correct();
            case INCORRECT -> step.feedback().incorrect();
            case EXHAUSTED -> step.feedback().exhausted();
            case REJECTED -> switch (outcome.rejectionReason()) {
                case INSUFFICIENT_CASH -> INSUFFICIENT_CASH_FEEDBACK;
                case INSUFFICIENT_QUANTITY -> INSUFFICIENT_QUANTITY_FEEDBACK;
            };
        };
    }

    private AppliedActionResponse toAppliedActionResponse(SandboxAction action) {
        if (action == null) {
            return null;
        }
        return new AppliedActionResponse(action.stepId(), action.action(), action.symbol(), action.orderType(),
                action.quantity(), action.limitPrice());
    }

    private PortfolioResponse toPortfolioResponse(SandboxPortfolio portfolio) {
        List<HoldingResponse> holdings = portfolio.holdings().stream()
                .map(holding -> new HoldingResponse(holding.symbol(), holding.quantity(), holding.reservedQuantity())).toList();
        List<PendingOrderResponse> pendingOrders = portfolio.pendingOrders().stream()
                .map(order -> new PendingOrderResponse(order.symbol(), order.action(), order.quantity(), order.limitPrice())).toList();
        return new PortfolioResponse(portfolio.tick(), portfolio.cash(), portfolio.reservedCash(), holdings, pendingOrders);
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
