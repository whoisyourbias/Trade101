package com.trade101.domain.tutor.content;

import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.content.model.StepType;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class CurriculumExpectations {
    public record Practice(String id, String concept, StepType type, boolean guided) {
    }

    public record Lesson(String id, int order, LearningArea area, String title, int passScore,
            List<Practice> practices, List<String> quizConcepts) {
        public Set<String> concepts() {
            return Set.copyOf(quizConcepts);
        }
    }

    private static Practice answer(String id, String concept) {
        return new Practice(id, concept, StepType.ANSWER, false);
    }

    private static Practice guidedOrder(String id, String concept) {
        return new Practice(id, concept, StepType.ACTION, true);
    }

    public static final List<Lesson> LESSONS = List.of(
            new Lesson("tutorial-1-1", 101, LearningArea.BASIC, "생애 첫 주식 거래", 4,
                    List.of(answer("s1", "stock-price"), answer("s2", "quantity"),
                            guidedOrder("s3", "buy-and-sell"), answer("s4", "buy-and-sell"),
                            answer("s5", "quantity"), guidedOrder("s6", "buy-and-sell"),
                            answer("s7", "cash-and-holding-change")),
                    List.of("stock-price", "quantity", "buy-and-sell", "buy-and-sell", "cash-and-holding-change")),
            new Lesson("tutorial-1-2", 102, LearningArea.BASIC, "오늘 주가가 5% 올랐다는 의미", 2,
                    List.of(answer("s1", "price-change-rate"), answer("s2", "price-change-rate")),
                    List.of("stock-price", "price-change-rate")),
            new Lesson("tutorial-2-1", 201, LearningArea.ORDER, "원하는 가격에 살까, 지금 바로 살까?", 2,
                    List.of(answer("s1", "quote"), answer("s2", "quote"), answer("s3", "order-type"),
                            guidedOrder("s4", "order-type"), answer("s5", "quote")),
                    List.of("quote", "order-type")),
            new Lesson("tutorial-2-2", 202, LearningArea.ORDER, "주문했는데 주식이 안 보여요", 1,
                    List.of(answer("s1", "order-execution"), answer("s2", "order-execution"),
                            answer("s3", "order-execution")),
                    List.of("order-execution")),
            new Lesson("tutorial-2-3", 203, LearningArea.ORDER, "잘못 넣은 주문은 어떻게 할까?", 1,
                    List.of(answer("s1", "order-amend-cancel"), answer("s2", "order-amend-cancel")),
                    List.of("order-amend-cancel")),
            new Lesson("tutorial-2-4", 204, LearningArea.ORDER, "10주 있는데 왜 5주를 못 팔까?", 1,
                    List.of(guidedOrder("s1", "order-execution"), guidedOrder("s2", "order-execution"),
                            answer("s3", "order-execution"), guidedOrder("s4", "order-execution"),
                            answer("s5", "order-execution"), answer("s6", "order-execution")),
                    List.of("order-execution")),
            new Lesson("tutorial-2-5", 205, LearningArea.ORDER, "주문가격을 잘못 입력했어요", 2,
                    List.of(answer("s1", "order-type"), answer("s2", "order-type"),
                            answer("s3", "order-amend-cancel")),
                    List.of("order-type", "order-type", "order-amend-cancel")),
            new Lesson("tutorial-3-1", 301, LearningArea.SETTLEMENT, "돈은 있는데 왜 주문이 안 될까?", 2,
                    List.of(guidedOrder("a", "deposit-and-orderable-cash"),
                            answer("b", "deposit-and-orderable-cash"),
                            guidedOrder("c", "cash-and-holding-change"),
                            answer("d", "deposit-and-orderable-cash")),
                    List.of("cash-and-holding-change", "deposit-and-orderable-cash")),
            new Lesson("tutorial-3-2", 302, LearningArea.SETTLEMENT, "더 비싸게 팔았는데 왜 손해일까?", 1,
                    List.of(answer("s1", "trading-cost"), answer("s2", "trading-cost"),
                            answer("s3", "trading-cost")),
                    List.of("trading-cost")),
            new Lesson("tutorial-3-3", 303, LearningArea.SETTLEMENT, "금요일에 판 주식, 언제 돈이 들어올까?", 1,
                    List.of(answer("s1", "settlement"), answer("s2", "settlement"), answer("s3", "settlement"),
                            answer("s4", "settlement")),
                    List.of("settlement")),
            new Lesson("tutorial-3-4", 304, LearningArea.SETTLEMENT, "판 돈으로 다른 주식을 바로 살 수 있을까?", 2,
                    List.of(answer("s1", "deposit-and-orderable-cash"), answer("s2", "settlement")),
                    List.of("deposit-and-orderable-cash", "settlement")),
            new Lesson("tutorial-5-1", 501, LearningArea.CHART, "음봉인데 주가가 올랐다고?", 2,
                    List.of(answer("s1", "candlestick"), answer("s2", "candlestick"), answer("s3", "candlestick"),
                            answer("s4", "price-change-rate")),
                    List.of("candlestick", "price-change-rate")),
            new Lesson("tutorial-5-2", 502, LearningArea.CHART, "차트에서 가격 외에 무엇을 볼 수 있을까?", 2,
                    List.of(answer("s1", "volume"), answer("s2", "moving-average"), answer("s3", "volume")),
                    List.of("volume", "moving-average")),
            new Lesson("tutorial-5-3", 503, LearningArea.CHART, "매일 양봉인데 주봉은 음봉?", 2,
                    List.of(answer("s1", "candlestick"), answer("s2", "candlestick"), answer("s3", "candlestick"),
                            answer("s4", "candlestick"), answer("s5", "candlestick"),
                            answer("s6", "moving-average")),
                    List.of("candlestick", "moving-average")));

    public static final Map<String, LearningArea> AREAS = Map.ofEntries(
            Map.entry("stock-price", LearningArea.BASIC),
            Map.entry("quantity", LearningArea.BASIC),
            Map.entry("buy-and-sell", LearningArea.BASIC),
            Map.entry("price-change-rate", LearningArea.BASIC),
            Map.entry("quote", LearningArea.ORDER),
            Map.entry("order-type", LearningArea.ORDER),
            Map.entry("order-execution", LearningArea.ORDER),
            Map.entry("order-amend-cancel", LearningArea.ORDER),
            Map.entry("cash-and-holding-change", LearningArea.SETTLEMENT),
            Map.entry("deposit-and-orderable-cash", LearningArea.SETTLEMENT),
            Map.entry("trading-cost", LearningArea.SETTLEMENT),
            Map.entry("settlement", LearningArea.SETTLEMENT),
            Map.entry("candlestick", LearningArea.CHART),
            Map.entry("volume", LearningArea.CHART),
            Map.entry("moving-average", LearningArea.CHART),
            Map.entry("holdings", LearningArea.PORTFOLIO),
            Map.entry("market-value", LearningArea.PORTFOLIO),
            Map.entry("average-price", LearningArea.PORTFOLIO),
            Map.entry("unrealized-realized-pnl", LearningArea.PORTFOLIO),
            Map.entry("return-rate", LearningArea.PORTFOLIO));

    private CurriculumExpectations() {
    }
}
