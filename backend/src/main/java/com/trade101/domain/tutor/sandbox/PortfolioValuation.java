package com.trade101.domain.tutor.sandbox;

import com.trade101.domain.tutor.content.model.Scenario;
import com.trade101.domain.tutor.content.model.ScenarioStock;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public record PortfolioValuation(SandboxPortfolio portfolio, List<HoldingValuation> holdings,
        ExactAmount totalPurchaseAmount, ExactAmount totalMarketValue) {

    public PortfolioValuation {
        holdings = List.copyOf(holdings);
    }

    public static PortfolioValuation evaluate(Scenario scenario, SandboxPortfolio portfolio) {
        Map<String, Long> prices = new HashMap<>();
        for (ScenarioStock stock : scenario.stocks()) {
            prices.put(stock.symbol(), stock.prices().get(portfolio.tick()));
        }

        List<HoldingValuation> holdings = new ArrayList<>();
        ExactAmount cost = ExactAmount.ZERO;
        ExactAmount marketValue = ExactAmount.ZERO;
        for (Holding holding : portfolio.holdings()) {
            ExactAmount value = ExactAmount.of(prices.get(holding.symbol())).multiply(holding.quantity());
            holdings.add(new HoldingValuation(holding, value));
            cost = cost.add(holding.purchaseAmount());
            marketValue = marketValue.add(value);
        }
        return new PortfolioValuation(portfolio, holdings, cost, marketValue);
    }

    public ExactAmount totalUnrealizedPnl() {
        return totalMarketValue.subtract(totalPurchaseAmount);
    }

    public BigDecimal totalReturnRate() {
        return totalUnrealizedPnl().percentOf(totalPurchaseAmount);
    }

    public ExactAmount totalAssets() {
        return totalMarketValue.add(ExactAmount.of(portfolio.cash()));
    }

    public ExactAmount realizedPnl() {
        return portfolio.realizedPnl();
    }

    public record HoldingValuation(Holding holding, ExactAmount marketValue) {
        public ExactAmount unrealizedPnl() {
            return marketValue.subtract(holding.purchaseAmount());
        }

        public BigDecimal returnRate() {
            return unrealizedPnl().percentOf(holding.purchaseAmount());
        }

        public BigDecimal weight(ExactAmount totalMarketValue) {
            return marketValue.percentOf(totalMarketValue);
        }
    }
}
