package com.trade101.domain.tutor.service;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.Scenario;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.dto.AppliedActionResponse;
import com.trade101.domain.tutor.dto.CheckpointResponse;
import com.trade101.domain.tutor.dto.ChoiceResponse;
import com.trade101.domain.tutor.dto.CompletionResponse;
import com.trade101.domain.tutor.dto.HoldingResponse;
import com.trade101.domain.tutor.dto.PendingOrderResponse;
import com.trade101.domain.tutor.dto.PortfolioResponse;
import com.trade101.domain.tutor.dto.QuizQuestionResponse;
import com.trade101.domain.tutor.dto.QuizResponse;
import com.trade101.domain.tutor.dto.ScenarioResponse;
import com.trade101.domain.tutor.dto.ScenarioStockResponse;
import com.trade101.domain.tutor.dto.StepPortfolioResponse;
import com.trade101.domain.tutor.dto.TutorialDetailResponse;
import com.trade101.domain.tutor.dto.TutorialStepResponse;
import com.trade101.domain.tutor.entity.TutorialCompletion;
import com.trade101.domain.tutor.repository.TutorialCompletionRepository;
import com.trade101.domain.tutor.repository.TutorialStepResultRepository;
import com.trade101.domain.tutor.sandbox.ActionLogViolation;
import com.trade101.domain.tutor.sandbox.Attempt;
import com.trade101.domain.tutor.sandbox.InvalidAnswer;
import com.trade101.domain.tutor.sandbox.ReplayResult;
import com.trade101.domain.tutor.sandbox.SandboxAction;
import com.trade101.domain.tutor.sandbox.PortfolioValuation;
import com.trade101.domain.tutor.sandbox.SandboxPortfolio;
import com.trade101.domain.tutor.sandbox.StepFinalResult;
import com.trade101.domain.tutor.sandbox.StepOutcome;
import com.trade101.domain.tutor.sandbox.StepResult;
import com.trade101.domain.tutor.sandbox.TutorialSandbox;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TutorialProgressService {
    private static final String INSUFFICIENT_CASH_FEEDBACK = "현금이 부족해요. 주문 금액을 줄여 보세요.";
    private static final String INSUFFICIENT_QUANTITY_FEEDBACK = "보유 수량이 부족해요. 팔 수 있는 수량을 확인해 보세요.";
    private final TutorContentCatalog tutorContentCatalog;
    private final TutorialSandbox tutorialSandbox = new TutorialSandbox();
    private final TutorialCompletionRepository tutorialCompletionRepository;
    private final TutorialStepResultRepository tutorialStepResultRepository;
    private final Clock clock;

    @Autowired
    public TutorialProgressService(TutorContentCatalog tutorContentCatalog,
            TutorialCompletionRepository tutorialCompletionRepository,
            TutorialStepResultRepository tutorialStepResultRepository) {
        this(tutorContentCatalog, tutorialCompletionRepository, tutorialStepResultRepository, Clock.systemUTC());
    }

    TutorialProgressService(TutorContentCatalog tutorContentCatalog,
            TutorialCompletionRepository tutorialCompletionRepository,
            TutorialStepResultRepository tutorialStepResultRepository, Clock clock) {
        this.tutorContentCatalog = tutorContentCatalog;
        this.tutorialCompletionRepository = tutorialCompletionRepository;
        this.tutorialStepResultRepository = tutorialStepResultRepository;
        this.clock = clock;
    }

    public TutorialDetailResponse getTutorial(String tutorialId) {
        Tutorial tutorial = findTutorial(tutorialId);
        List<TutorialStepResponse> steps = tutorial.steps().stream().map(this::toStepResponse).toList();
        return new TutorialDetailResponse(tutorial.id(), tutorial.title(), tutorial.area(), toScenarioResponse(tutorial.scenario()), steps);
    }

    public CheckpointResponse check(String tutorialId, List<? extends Attempt> actions) {
        Tutorial tutorial = findTutorial(tutorialId);
        ReplayResult replayResult;
        try {
            replayResult = tutorialSandbox.replay(tutorial, actions);
        } catch (InvalidAnswer error) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, error.getMessage());
        } catch (ActionLogViolation exception) {
            throw new BusinessException(ErrorCode.TUTOR_ACTION_LOG_INVALID);
        }

        StepOutcome outcome = replayResult.outcomes().get(replayResult.outcomes().size() - 1);
        Step step = tutorial.steps().stream().filter(candidate -> candidate.id().equals(outcome.stepId()))
                .findFirst().orElseThrow();
        boolean canRetry = outcome.result() == StepResult.INCORRECT || outcome.result() == StepResult.REJECTED;
        return new CheckpointResponse(outcome.stepId(), outcome.attempt(), outcome.result(), feedback(step, outcome),
                canRetry, toAppliedActionResponse(outcome.appliedSolution()), toPortfolioResponse(tutorial.scenario(), replayResult.portfolio()),
                outcome.revealedAnswer());
    }

    public StepPortfolioResponse getStepPortfolio(String tutorialId, String stepId, List<? extends Attempt> actions) {
        Tutorial tutorial = findTutorial(tutorialId);
        Step targetStep = tutorial.steps().stream().filter(step -> step.id().equals(stepId)).findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INPUT));

        SandboxPortfolio portfolio;
        try {
            portfolio = tutorialSandbox.portfolioAt(tutorial, actions, targetStep);
        } catch (ActionLogViolation | InvalidAnswer exception) {
            throw new BusinessException(ErrorCode.TUTOR_ACTION_LOG_INVALID);
        }
        return new StepPortfolioResponse(targetStep.id(), toPortfolioResponse(tutorial.scenario(), portfolio));
    }

    @Transactional
    public CompletionResponse complete(long memberId, String tutorialId, List<? extends Attempt> actions) {
        Tutorial tutorial = findTutorial(tutorialId);
        ReplayResult replayResult;
        try {
            replayResult = tutorialSandbox.replay(tutorial, actions);
        } catch (ActionLogViolation | InvalidAnswer exception) {
            throw new BusinessException(ErrorCode.TUTOR_ACTION_LOG_INVALID);
        }
        if (!replayResult.allPracticesFinished()) {
            throw new BusinessException(ErrorCode.TUTOR_ACTION_LOG_INVALID);
        }

        TutorialCompletion completion = tutorialCompletionRepository.save(new TutorialCompletion(memberId, tutorialId,
                replayResult.firstTryCorrectCount(), replayResult.exhaustedCount(), clock.instant()));
        CompletionResult result = completionResult(completion, replayResult);
        validatePracticeOrder(tutorial, result.steps());
        tutorialStepResultRepository.saveAll(result.completionId(), result.steps());
        List<QuizQuestionResponse> questions = tutorial.quiz().questions().stream()
                .map(question -> new QuizQuestionResponse(question.id(), question.concept(), question.question(),
                        question.choices().stream().map(choice -> new ChoiceResponse(choice.id(), choice.text())).toList()))
                .toList();
        return new CompletionResponse(result.completionId(), completion.getFirstTryCorrectCount(),
                completion.getExhaustedCount(), completion.getCompletedAt(),
                new QuizResponse(tutorial.quiz().passScore(), questions));
    }

    private void validatePracticeOrder(Tutorial tutorial, List<StepFinalResult> steps) {
        List<String> practiceIds = tutorial.steps().stream()
                .filter(step -> step.type() != StepType.INFO)
                .map(Step::id)
                .toList();
        if (!practiceIds.equals(steps.stream().map(StepFinalResult::stepId).toList())) {
            throw new IllegalStateException("수업의 실습 순서와 판정 결과가 일치하지 않습니다.");
        }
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

    private PortfolioResponse toPortfolioResponse(Scenario scenario, SandboxPortfolio portfolio) {
        PortfolioValuation valuation = PortfolioValuation.evaluate(scenario, portfolio);
        List<HoldingResponse> holdings = valuation.holdings().stream()
                .map(item -> HoldingResponse.from(item, valuation.totalMarketValue())).toList();
        List<PendingOrderResponse> pendingOrders = portfolio.pendingOrders().stream()
                .map(order -> new PendingOrderResponse(order.symbol(), order.action(), order.quantity(), order.limitPrice())).toList();
        return new PortfolioResponse(portfolio.tick(), portfolio.cash(), portfolio.reservedCash(), holdings, pendingOrders,
                valuation.totalPurchaseAmount().won(), valuation.totalMarketValue().won(),
                valuation.totalUnrealizedPnl().won(), valuation.totalReturnRate(), valuation.realizedPnl().won(),
                valuation.totalAssets().won());
    }

    private ScenarioResponse toScenarioResponse(Scenario scenario) {
        List<ScenarioStockResponse> stocks = scenario.stocks().stream()
                .map(stock -> new ScenarioStockResponse(stock.symbol(), stock.name(), stock.prices())).toList();
        return new ScenarioResponse(scenario.initialCash(), stocks);
    }

    private TutorialStepResponse toStepResponse(Step step) {
        return new TutorialStepResponse(step.id(), step.type(), step.tick(), step.concept(), step.instruction(),
                step.allowedActions(), step.guided(), step.material(), step.answerSpec());
    }

    CompletionResult completionResult(TutorialCompletion completion, ReplayResult replayResult) {
        return new CompletionResult(completion.getId(), replayResult.steps());
    }
}
