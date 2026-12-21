package com.trade101.domain.tutor.sandbox;

import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.ExpectedAction;
import com.trade101.domain.tutor.content.model.IntRange;
import com.trade101.domain.tutor.content.model.OrderType;
import com.trade101.domain.tutor.content.model.Scenario;
import com.trade101.domain.tutor.content.model.ScenarioStock;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import java.util.ArrayList;
import java.util.List;

public class TutorialSandbox {
    private static final int MAX_ATTEMPTS = 2;

    private final AnswerEvaluator evaluator = new AnswerEvaluator();

    public ReplayResult replay(Tutorial tutorial, List<? extends Attempt> history) {
        if (history == null || history.isEmpty()) {
            throw new ActionLogViolation("행동 기록은 비어 있을 수 없습니다.");
        }
        return execute(tutorial, practices(tutorial.steps()), history, Mode.MEMBER);
    }

    public ReplayResult replaySolutions(Tutorial tutorial) {
        List<Step> steps = practices(tutorial.steps());
        return execute(tutorial, steps, List.of(), Mode.SOLUTION);
    }

    private enum Mode {
        MEMBER, SOLUTION
    }

    private List<Step> practices(List<Step> steps) {
        return steps.stream().filter(step -> step.type() != StepType.INFO).toList();
    }

    public SandboxPortfolio portfolioAt(Tutorial tutorial, List<? extends Attempt> history, Step targetStep) {
        int targetIndex = tutorial.steps().indexOf(targetStep);
        List<Step> prior = practices(tutorial.steps().subList(0, targetIndex));
        ReplayResult result = execute(tutorial, prior, history, Mode.MEMBER);
        if (!result.allPracticesFinished()) {
            throw new ActionLogViolation("대상 단계 앞의 실습 단계가 모두 끝나야 합니다.");
        }
        return advanceToTick(tutorial.scenario(), result.portfolio(), targetStep.tick());
    }

    private ReplayResult execute(Tutorial tutorial, List<Step> steps, List<? extends Attempt> history, Mode mode) {
        if (history == null || history.size() > (long) steps.size() * MAX_ATTEMPTS) {
            throw new ActionLogViolation("행동 기록의 최대 길이를 초과했거나 기록이 없습니다.");
        }
        Scenario scenario = tutorial.scenario();
        SandboxPortfolio portfolio = new SandboxPortfolio(0, scenario.initialCash(), 0, List.of(), List.of(), ExactAmount.ZERO);
        List<StepOutcome> outcomes = new ArrayList<>();
        List<StepFinalResult> results = new ArrayList<>();
        int attempt = 1;
        int size = mode == Mode.SOLUTION ? steps.size() : history.size();
        for (int index = 0; index < size; index++) {
            if (results.size() >= steps.size()) {
                throw new ActionLogViolation("끝난 단계에 행동을 추가할 수 없습니다.");
            }
            Step step = steps.get(results.size());
            if (attempt == 1) {
                portfolio = advanceToTick(scenario, portfolio, step.tick());
            }
            Answer expected = step.type() == StepType.ANSWER
                    ? evaluator.expected(step, PortfolioValuation.evaluate(scenario, portfolio)) : null;
            Attempt input = mode == Mode.SOLUTION ? solution(step, expected) : history.get(index);
            if (input == null || !step.id().equals(input.stepId())) {
                throw new ActionLogViolation(step.id() + " 행동 기록이 단계 순서를 따르지 않습니다.");
            }
            StepOutcome outcome;
            try {
                outcome = judge(scenario, step, input, portfolio, attempt, expected);
            } catch (ActionLogViolation error) {
                throw new ActionLogViolation(step.id() + " " + error.getMessage());
            } catch (InvalidAnswer error) {
                if (index == size - 1) {
                    throw error;
                }
                throw new ActionLogViolation("과거 답변 오류");
            }
            outcomes.add(outcome);
            if (outcome.result() == StepResult.REJECTED) {
                if (index != size - 1) {
                    throw new ActionLogViolation("마지막이 아닌 행동의 잔고가 부족합니다.");
                }
                break;
            }
            if (outcome.result() == StepResult.INCORRECT) {
                attempt++;
                continue;
            }
            if (input instanceof SandboxAction action) {
                SandboxAction applied = outcome.appliedSolution() == null ? action : outcome.appliedSolution();
                portfolio = apply(scenario, portfolio, applied);
            }
            StepFinalResult.FinalResult finalResult = outcome.result() == StepResult.CORRECT
                    ? StepFinalResult.FinalResult.CORRECT : StepFinalResult.FinalResult.EXHAUSTED;
            results.add(new StepFinalResult(step.id(), step.type(), step.concept(), Boolean.TRUE.equals(step.guided()),
                    attempt == 1 && outcome.result() == StepResult.CORRECT, finalResult));
            attempt = 1;
        }
        return new ReplayResult(outcomes, portfolio, results.size() == steps.size(), results);
    }

    private Attempt solution(Step step, Answer expected) {
        if (step.type() == StepType.ACTION) {
            return step.solution();
        }
        return new Attempt.Submission(step.id(), expected);
    }

    private StepOutcome judge(Scenario scenario, Step step, Attempt input, SandboxPortfolio portfolio,
            int attempt, Answer expected) {
        boolean correct;
        if (step.type() == StepType.ACTION && input instanceof SandboxAction action) {
            validateActionFields(scenario, action);
            validateStepAction(step, action);
            RejectionReason rejection = rejectionReason(scenario, portfolio, action);
            if (rejection != null) {
                return new StepOutcome(step.id(), attempt, StepResult.REJECTED, null, rejection);
            }
            correct = matchesExpected(step, action);
        } else if (step.type() == StepType.ANSWER && input instanceof Attempt.Submission submission) {
            correct = evaluator.matches(step, submission.answer(), expected);
        } else {
            throw new ActionLogViolation("행동과 실습 유형 불일치");
        }
        if (correct || attempt < MAX_ATTEMPTS) {
            return new StepOutcome(step.id(), attempt, correct ? StepResult.CORRECT : StepResult.INCORRECT, null, null);
        }
        SandboxAction solution = step.solution();
        if (solution != null && rejectionReason(scenario, portfolio, solution) != null) {
            throw new ActionLogViolation("모범 행동을 적용할 잔고가 부족합니다.");
        }
        return new StepOutcome(step.id(), attempt, StepResult.EXHAUSTED, solution, null, expected);
    }

    private void validateActionFields(Scenario scenario, SandboxAction action) {
        if (action == null || action.stepId() == null || action.stepId().isBlank() || action.action() == null) {
            throw new ActionLogViolation("행동에 단계 ID와 행동 종류가 필요합니다.");
        }
        if (action.action() == ActionType.HOLD) {
            if (action.symbol() != null || action.orderType() != null || action.quantity() != null || action.limitPrice() != null) {
                throw new ActionLogViolation("관망 행동에 주문 필드를 넣을 수 없습니다.");
            }
            return;
        }
        boolean knownSymbol = scenario.stocks().stream().anyMatch(stock -> stock.symbol().equals(action.symbol()));
        if (!knownSymbol || action.orderType() == null || action.quantity() == null || action.quantity() < 1) {
            throw new ActionLogViolation("주문 행동에는 시나리오 종목, 주문 유형, 양수 수량이 필요합니다.");
        }
        if (action.orderType() == OrderType.LIMIT && (action.limitPrice() == null || action.limitPrice() < 1)) {
            throw new ActionLogViolation("지정가 행동에는 양수 지정가가 필요합니다.");
        }
        if (action.orderType() == OrderType.MARKET && action.limitPrice() != null) {
            throw new ActionLogViolation("시장가 행동에 지정가를 넣을 수 없습니다.");
        }
    }

    private void validateStepAction(Step step, SandboxAction action) {
        if (!step.allowedActions().contains(action.action())) {
            throw new ActionLogViolation("단계에서 허용하지 않은 행동입니다.");
        }
    }

    private RejectionReason rejectionReason(Scenario scenario, SandboxPortfolio portfolio, SandboxAction action) {
        if (action.action() == ActionType.BUY) {
            long requiredPrice = action.orderType() == OrderType.LIMIT
                    ? action.limitPrice() : priceAt(scenario, action.symbol(), portfolio.tick());
            if (orderAmount(requiredPrice, action.quantity()) > portfolio.cash() - portfolio.reservedCash()) {
                return RejectionReason.INSUFFICIENT_CASH;
            }
        } else if (action.action() == ActionType.SELL) {
            Holding holding = holding(portfolio, action.symbol());
            if (action.quantity() > holding.quantity() - holding.reservedQuantity()) {
                return RejectionReason.INSUFFICIENT_QUANTITY;
            }
        }
        return null;
    }

    private boolean matchesExpected(Step step, SandboxAction action) {
        return step.expected().stream().anyMatch(expected -> matches(expected, action));
    }

    private boolean matches(ExpectedAction expected, SandboxAction action) {
        return expected.action() == action.action()
                && (expected.symbol() == null || expected.symbol().equals(action.symbol()))
                && (expected.orderType() == null || expected.orderType() == action.orderType())
                && withinRange(expected.quantity(), action.quantity() == null ? null : action.quantity().longValue())
                && withinRange(expected.limitPrice(), action.limitPrice());
    }

    private boolean withinRange(IntRange range, Long value) {
        return range == null || (value != null && value >= range.min() && value <= range.max());
    }

    private SandboxPortfolio apply(Scenario scenario, SandboxPortfolio portfolio, SandboxAction action) {
        return switch (action.action()) {
            case BUY -> buy(scenario, portfolio, action);
            case SELL -> sell(scenario, portfolio, action);
            case HOLD -> hold(portfolio);
        };
    }

    private SandboxPortfolio buy(Scenario scenario, SandboxPortfolio portfolio, SandboxAction action) {
        long price = priceAt(scenario, action.symbol(), portfolio.tick());
        if (action.orderType() == OrderType.LIMIT && price > action.limitPrice()) {
            return reserveBuy(portfolio, action);
        }
        Holding holding = holding(portfolio, action.symbol());
        long cost = orderAmount(price, action.quantity());
        Holding updatedHolding = new Holding(holding.symbol(), addQuantity(holding.quantity(), action.quantity()),
                holding.reservedQuantity(), holding.purchaseAmount().add(ExactAmount.of(cost)));
        return new SandboxPortfolio(portfolio.tick(), portfolio.cash() - cost,
                portfolio.reservedCash(), replaceHolding(portfolio, updatedHolding), portfolio.pendingOrders(), portfolio.realizedPnl());
    }

    private SandboxPortfolio sell(Scenario scenario, SandboxPortfolio portfolio, SandboxAction action) {
        long price = priceAt(scenario, action.symbol(), portfolio.tick());
        if (action.orderType() == OrderType.LIMIT && price < action.limitPrice()) {
            return reserveSell(portfolio, action);
        }
        Holding holding = holding(portfolio, action.symbol());
        long proceeds = orderAmount(price, action.quantity());
        ExactAmount soldCost = holding.averagePrice().multiply(action.quantity());
        ExactAmount profit = ExactAmount.of(proceeds).subtract(soldCost);
        Holding updatedHolding = new Holding(holding.symbol(), holding.quantity() - action.quantity(),
                holding.reservedQuantity(), holding.purchaseAmount().subtract(soldCost));
        return new SandboxPortfolio(portfolio.tick(), addCash(portfolio.cash(), proceeds), portfolio.reservedCash(),
                replaceHolding(portfolio, updatedHolding), portfolio.pendingOrders(), portfolio.realizedPnl().add(profit));
    }

    private SandboxPortfolio hold(SandboxPortfolio portfolio) {
        return portfolio;
    }

    private SandboxPortfolio reserveBuy(SandboxPortfolio portfolio, SandboxAction action) {
        List<PendingOrder> pendingOrders = appendOrder(portfolio, action);
        return new SandboxPortfolio(portfolio.tick(), portfolio.cash(),
                portfolio.reservedCash() + orderAmount(action.limitPrice(), action.quantity()),
                portfolio.holdings(), pendingOrders, portfolio.realizedPnl());
    }

    private SandboxPortfolio reserveSell(SandboxPortfolio portfolio, SandboxAction action) {
        Holding holding = holding(portfolio, action.symbol());
        Holding updatedHolding = holding.withReservation(holding.reservedQuantity() + action.quantity());
        return new SandboxPortfolio(portfolio.tick(), portfolio.cash(), portfolio.reservedCash(),
                replaceHolding(portfolio, updatedHolding), appendOrder(portfolio, action), portfolio.realizedPnl());
    }

    private List<PendingOrder> appendOrder(SandboxPortfolio portfolio, SandboxAction action) {
        List<PendingOrder> pendingOrders = new ArrayList<>(portfolio.pendingOrders());
        pendingOrders.add(new PendingOrder(action.symbol(), action.action(), action.quantity(), action.limitPrice()));
        return pendingOrders;
    }

    private SandboxPortfolio advanceToTick(Scenario scenario, SandboxPortfolio portfolio, int targetTick) {
        for (int tick = portfolio.tick() + 1; tick <= targetTick; tick++) {
            portfolio = new SandboxPortfolio(tick, portfolio.cash(), portfolio.reservedCash(),
                    portfolio.holdings(), portfolio.pendingOrders(), portfolio.realizedPnl());
            portfolio = fillPendingOrders(scenario, portfolio);
        }
        return portfolio;
    }

    private SandboxPortfolio fillPendingOrders(Scenario scenario, SandboxPortfolio portfolio) {
        for (PendingOrder order : portfolio.pendingOrders()) {
            long price = priceAt(scenario, order.symbol(), portfolio.tick());
            if (canFill(order, price)) {
                portfolio = releaseReservation(portfolio, order);
                SandboxAction action = new SandboxAction(null, order.action(), order.symbol(),
                        OrderType.MARKET, order.quantity(), null);
                portfolio = apply(scenario, portfolio, action);
            }
        }
        return portfolio;
    }

    private boolean canFill(PendingOrder order, long price) {
        return (order.action() == ActionType.BUY && price <= order.limitPrice())
                || (order.action() == ActionType.SELL && price >= order.limitPrice());
    }

    private SandboxPortfolio releaseReservation(SandboxPortfolio portfolio, PendingOrder order) {
        List<PendingOrder> pendingOrders = new ArrayList<>(portfolio.pendingOrders());
        pendingOrders.remove(order);
        if (order.action() == ActionType.BUY) {
            return new SandboxPortfolio(portfolio.tick(), portfolio.cash(),
                    portfolio.reservedCash() - orderAmount(order.limitPrice(), order.quantity()),
                    portfolio.holdings(), pendingOrders, portfolio.realizedPnl());
        }
        Holding holding = holding(portfolio, order.symbol());
        Holding updatedHolding = holding.withReservation(holding.reservedQuantity() - order.quantity());
        return new SandboxPortfolio(portfolio.tick(), portfolio.cash(), portfolio.reservedCash(),
                replaceHolding(portfolio, updatedHolding), pendingOrders, portfolio.realizedPnl());
    }

    private Holding holding(SandboxPortfolio portfolio, String symbol) {
        return portfolio.holdings().stream().filter(holding -> holding.symbol().equals(symbol)).findFirst()
                .orElseGet(() -> Holding.empty(symbol));
    }

    private List<Holding> replaceHolding(SandboxPortfolio portfolio, Holding updatedHolding) {
        List<Holding> holdings = new ArrayList<>(portfolio.holdings());
        for (int index = 0; index < holdings.size(); index++) {
            if (holdings.get(index).symbol().equals(updatedHolding.symbol())) {
                if (updatedHolding.quantity() == 0) {
                    holdings.remove(index);
                } else {
                    holdings.set(index, updatedHolding);
                }
                return holdings;
            }
        }
        holdings.add(updatedHolding);
        return holdings;
    }

    private long priceAt(Scenario scenario, String symbol, int tick) {
        ScenarioStock stock = scenario.stocks().stream().filter(candidate -> candidate.symbol().equals(symbol)).findFirst().orElseThrow();
        return stock.prices().get(tick);
    }

    private long orderAmount(long price, int quantity) {
        try {
            return Math.multiplyExact(price, (long) quantity);
        } catch (ArithmeticException exception) {
            throw new ActionLogViolation("주문 금액이 지원 범위를 초과한 행동입니다.");
        }
    }

    private long addCash(long cash, long proceeds) {
        try {
            return Math.addExact(cash, proceeds);
        } catch (ArithmeticException exception) {
            throw new ActionLogViolation("현금이 지원 범위를 초과한 행동입니다.");
        }
    }

    private int addQuantity(int quantity, int purchasedQuantity) {
        try {
            return Math.addExact(quantity, purchasedQuantity);
        } catch (ArithmeticException exception) {
            throw new ActionLogViolation("보유 수량이 지원 범위를 초과한 행동입니다.");
        }
    }
}
