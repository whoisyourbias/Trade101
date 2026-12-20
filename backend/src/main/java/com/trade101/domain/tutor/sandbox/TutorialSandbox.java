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

    public ReplayResult replay(Tutorial tutorial, List<SandboxAction> actions) {
        List<Step> actionSteps = tutorial.steps().stream().filter(step -> step.type() == StepType.ACTION).toList();
        validateLog(tutorial.scenario(), actionSteps, actions);

        ReplayResult replayResult = executeActions(tutorial, actionSteps, actions);
        if (!replayResult.allActionStepsFinished()) {
            return replayResult;
        }
        return new ReplayResult(replayResult.outcomes(), cancelPendingOrders(replayResult.portfolio()), true,
                replayResult.firstTryCorrectCount(), replayResult.exhaustedCount());
    }

    public SandboxPortfolio portfolioAt(Tutorial tutorial, List<SandboxAction> actions, Step targetStep) {
        int targetIndex = tutorial.steps().indexOf(targetStep);
        List<Step> priorActionSteps = tutorial.steps().subList(0, targetIndex).stream()
                .filter(step -> step.type() == StepType.ACTION).toList();
        validateActionLog(tutorial.scenario(), priorActionSteps, actions);
        ReplayResult replayResult = executeActions(tutorial, priorActionSteps, actions);
        if (!replayResult.allActionStepsFinished()) {
            throw new ActionLogViolation("대상 단계 앞의 실습 단계가 모두 끝나야 합니다.");
        }
        return advanceToTick(tutorial.scenario(), replayResult.portfolio(), targetStep.tick());
    }

    private ReplayResult executeActions(Tutorial tutorial, List<Step> actionSteps, List<SandboxAction> actions) {
        SandboxPortfolio portfolio = new SandboxPortfolio(0, tutorial.scenario().initialCash(), 0, List.of(), List.of());
        List<StepOutcome> outcomes = new ArrayList<>();
        int stepIndex = 0;
        int attempt = 0;
        int firstTryCorrectCount = 0;
        int exhaustedCount = 0;

        for (int actionIndex = 0; actionIndex < actions.size(); actionIndex++) {
            SandboxAction action = actions.get(actionIndex);
            if (stepIndex >= actionSteps.size()) {
                throw new ActionLogViolation("끝난 단계에 행동을 추가할 수 없습니다.");
            }
            Step step = actionSteps.get(stepIndex);
            validateStepAction(step, action);
            portfolio = advanceToTick(tutorial.scenario(), portfolio, step.tick());

            RejectionReason rejectionReason = rejectionReason(tutorial.scenario(), portfolio, action);
            if (rejectionReason != null) {
                if (actionIndex != actions.size() - 1) {
                    throw new ActionLogViolation("마지막이 아닌 행동의 잔고가 부족합니다.");
                }
                outcomes.add(new StepOutcome(step.id(), attempt + 1, StepResult.REJECTED, null, rejectionReason));
                break;
            }

            attempt++;
            if (matchesExpected(step, action)) {
                portfolio = apply(tutorial.scenario(), portfolio, action);
                outcomes.add(new StepOutcome(step.id(), attempt, StepResult.CORRECT, null, null));
                if (attempt == 1) {
                    firstTryCorrectCount++;
                }
            } else if (attempt < MAX_ATTEMPTS) {
                outcomes.add(new StepOutcome(step.id(), attempt, StepResult.INCORRECT, null, null));
                continue;
            } else {
                SandboxAction solution = step.solution();
                if (rejectionReason(tutorial.scenario(), portfolio, solution) != null) {
                    throw new ActionLogViolation("모범 행동을 적용할 잔고가 부족합니다.");
                }
                portfolio = apply(tutorial.scenario(), portfolio, solution);
                outcomes.add(new StepOutcome(step.id(), attempt, StepResult.EXHAUSTED, solution, null));
                exhaustedCount++;
            }
            stepIndex++;
            attempt = 0;
        }

        boolean allActionStepsFinished = stepIndex == actionSteps.size();
        return new ReplayResult(outcomes, portfolio, allActionStepsFinished, firstTryCorrectCount, exhaustedCount);
    }

    private void validateLog(Scenario scenario, List<Step> actionSteps, List<SandboxAction> actions) {
        if (actions == null || actions.isEmpty()) {
            throw new ActionLogViolation("행동 기록은 비어 있을 수 없습니다.");
        }
        validateActionLog(scenario, actionSteps, actions);
    }

    private void validateActionLog(Scenario scenario, List<Step> actionSteps, List<SandboxAction> actions) {
        if (actions == null) {
            throw new ActionLogViolation("행동 기록이 필요합니다.");
        }
        if (actions.size() > (long) actionSteps.size() * MAX_ATTEMPTS) {
            throw new ActionLogViolation("행동 기록의 최대 길이를 초과했습니다.");
        }
        for (SandboxAction action : actions) {
            validateActionFields(scenario, action);
        }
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
        if (!step.id().equals(action.stepId())) {
            throw new ActionLogViolation("행동 기록이 단계 순서를 따르지 않습니다.");
        }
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
        Holding updatedHolding = new Holding(holding.symbol(), addQuantity(holding.quantity(), action.quantity()),
                holding.reservedQuantity());
        return new SandboxPortfolio(portfolio.tick(), portfolio.cash() - orderAmount(price, action.quantity()),
                portfolio.reservedCash(), replaceHolding(portfolio, updatedHolding), portfolio.pendingOrders());
    }

    private SandboxPortfolio sell(Scenario scenario, SandboxPortfolio portfolio, SandboxAction action) {
        long price = priceAt(scenario, action.symbol(), portfolio.tick());
        if (action.orderType() == OrderType.LIMIT && price < action.limitPrice()) {
            return reserveSell(portfolio, action);
        }
        Holding holding = holding(portfolio, action.symbol());
        Holding updatedHolding = new Holding(holding.symbol(), holding.quantity() - action.quantity(), holding.reservedQuantity());
        return new SandboxPortfolio(portfolio.tick(), addCash(portfolio.cash(), orderAmount(price, action.quantity())),
                portfolio.reservedCash(), replaceHolding(portfolio, updatedHolding), portfolio.pendingOrders());
    }

    private SandboxPortfolio hold(SandboxPortfolio portfolio) {
        return portfolio;
    }

    private SandboxPortfolio reserveBuy(SandboxPortfolio portfolio, SandboxAction action) {
        List<PendingOrder> pendingOrders = appendOrder(portfolio, action);
        return new SandboxPortfolio(portfolio.tick(), portfolio.cash(),
                portfolio.reservedCash() + orderAmount(action.limitPrice(), action.quantity()), portfolio.holdings(), pendingOrders);
    }

    private SandboxPortfolio reserveSell(SandboxPortfolio portfolio, SandboxAction action) {
        Holding holding = holding(portfolio, action.symbol());
        Holding updatedHolding = new Holding(holding.symbol(), holding.quantity(), holding.reservedQuantity() + action.quantity());
        return new SandboxPortfolio(portfolio.tick(), portfolio.cash(), portfolio.reservedCash(),
                replaceHolding(portfolio, updatedHolding), appendOrder(portfolio, action));
    }

    private List<PendingOrder> appendOrder(SandboxPortfolio portfolio, SandboxAction action) {
        List<PendingOrder> pendingOrders = new ArrayList<>(portfolio.pendingOrders());
        pendingOrders.add(new PendingOrder(action.symbol(), action.action(), action.quantity(), action.limitPrice()));
        return pendingOrders;
    }

    private SandboxPortfolio advanceToTick(Scenario scenario, SandboxPortfolio portfolio, int targetTick) {
        for (int tick = portfolio.tick() + 1; tick <= targetTick; tick++) {
            portfolio = new SandboxPortfolio(tick, portfolio.cash(), portfolio.reservedCash(), portfolio.holdings(), portfolio.pendingOrders());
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
                    portfolio.reservedCash() - orderAmount(order.limitPrice(), order.quantity()), portfolio.holdings(), pendingOrders);
        }
        Holding holding = holding(portfolio, order.symbol());
        Holding updatedHolding = new Holding(holding.symbol(), holding.quantity(), holding.reservedQuantity() - order.quantity());
        return new SandboxPortfolio(portfolio.tick(), portfolio.cash(), portfolio.reservedCash(),
                replaceHolding(portfolio, updatedHolding), pendingOrders);
    }

    private SandboxPortfolio cancelPendingOrders(SandboxPortfolio portfolio) {
        List<Holding> holdings = portfolio.holdings().stream()
                .map(holding -> new Holding(holding.symbol(), holding.quantity(), 0)).toList();
        return new SandboxPortfolio(portfolio.tick(), portfolio.cash(), 0, holdings, List.of());
    }

    private Holding holding(SandboxPortfolio portfolio, String symbol) {
        return portfolio.holdings().stream().filter(holding -> holding.symbol().equals(symbol)).findFirst()
                .orElse(new Holding(symbol, 0, 0));
    }

    private List<Holding> replaceHolding(SandboxPortfolio portfolio, Holding updatedHolding) {
        List<Holding> holdings = new ArrayList<>(portfolio.holdings());
        for (int index = 0; index < holdings.size(); index++) {
            if (holdings.get(index).symbol().equals(updatedHolding.symbol())) {
                holdings.set(index, updatedHolding);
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
