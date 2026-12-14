package com.trade101.infra.kiwoom.adapter;

import com.trade101.domain.account.gateway.HoldingUpdateReceived;
import com.trade101.domain.order.gateway.OrderSide;
import com.trade101.domain.order.gateway.OrderUpdateReceived;
import com.trade101.domain.stock.gateway.RealtimeStockCode;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.domain.stock.gateway.StockTradeReceived.Exchange;
import com.trade101.domain.stock.gateway.TradeSide;
import com.trade101.global.event.EventAudience;
import com.trade101.global.event.RealtimeEvent;
import com.trade101.infra.kiwoom.websocket.KiwoomRealResponse;
import com.trade101.infra.kiwoom.websocket.KiwoomRealResponseParser;
import com.trade101.infra.kiwoom.websocket.KiwoomRealtimeProblem;
import com.trade101.infra.kiwoom.websocket.KiwoomRealtimeProblem.Reason;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import tools.jackson.databind.JsonNode;

public final class KiwoomRealtimeAdapter {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HHmmss")
            .withResolverStyle(ResolverStyle.STRICT);

    private final KiwoomRealResponseParser parser = new KiwoomRealResponseParser();
    private final Clock clock;

    // 0s의 정규장 신호만 사용한다. 시간외·파생시장 신호는 정규장을 열지 않는다.
    public List<String> marketSignals(JsonNode message) {
        var signals = new ArrayList<String>();
        if ("REAL".equals(message.path("trnm").asText())) {
            for (var item : message.path("data")) {
                if ("0s".equals(item.path("type").asText())) {
                    var code = item.path("values").path("215").asText();
                    if (List.of("0", "2", "3", "4", "8", "9").contains(code)) {
                        signals.add(code);
                    }
                }
            }
        }
        return signals;
    }

    public KiwoomRealtimeAdapter() {
        this(Clock.systemUTC());
    }

    public KiwoomRealtimeAdapter(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    public Result convert(JsonNode message, EventAudience connectionOwner) {
        return convert(message, connectionOwner, clock.instant());
    }

    /** 수신 이후 처리를 지연하는 호출자는 수신 시각을 직접 전달한다. */
    public Result convert(JsonNode message, EventAudience connectionOwner, Instant receivedAt) {
        Objects.requireNonNull(connectionOwner);
        Objects.requireNonNull(receivedAt);
        var parsed = parser.parse(message);
        var events = new ArrayList<RealtimeEvent>();
        var problems = new ArrayList<>(parsed.problems());

        for (var indexed : parsed.responses()) {
            try {
                var data = convertItem(indexed.response(), connectionOwner);
                events.add(RealtimeEvent.of(connectionOwner, receivedAt, data));
            } catch (Rejected ex) {
                problems.add(new KiwoomRealtimeProblem(indexed.index(), ex.reason));
            } catch (IllegalArgumentException | ArithmeticException ex) {
                problems.add(new KiwoomRealtimeProblem(indexed.index(), Reason.INVALID_VALUE));
            } catch (java.time.DateTimeException ex) {
                problems.add(new KiwoomRealtimeProblem(indexed.index(), Reason.INVALID_VALUE));
            }
        }

        problems.sort(Comparator.comparingInt(KiwoomRealtimeProblem::index));
        return new Result(events, problems);
    }

    private RealtimeEvent.Data convertItem(KiwoomRealResponse response, EventAudience owner) {
        return switch (response.type()) {
            case "0B" -> stockTrade(response);
            case "00" -> {
                requireMember(owner);
                yield orderUpdate(response);
            }
            case "04" -> {
                requireMember(owner);
                yield holdingUpdate(response);
            }
            default -> throw new Rejected(Reason.UNSUPPORTED_TYPE);
        };
    }

    // FID의 의미 매핑은 이 어댑터 안에만 두며, 응답 모델은 모든 문자열을 그대로 보존한다.
    private StockTradeReceived stockTrade(KiwoomRealResponse response) {
        String item = required(response.item());
        var symbol = symbol(item);
        Exchange exchange = exchange(symbol, value(response, "9081"));
        String rawQuantity = value(response, "15");
        return new StockTradeReceived(symbol.code(), item, exchange, time(value(response, "20")),
                decimal(required(value(response, "10"))).abs(), movement(value(response, "25")),
                decimal(value(response, "11")), decimal(value(response, "12")),
                absoluteQuantity(rawQuantity), tradeSide(rawQuantity), quantity(value(response, "13")));
    }

    private OrderUpdateReceived orderUpdate(KiwoomRealResponse response) {
        String originalOrder = identifier(value(response, "904"));
        if ("0000000".equals(originalOrder)) {
            originalOrder = null;
        }

        return new OrderUpdateReceived(identifier(required(value(response, "9203"))), originalOrder,
                accountStockCode(response), status(required(value(response, "913"))),
                orderSide(value(response, "907")), action(value(response, "905")),
                quantity(value(response, "900")), nonnegativeDecimal(value(response, "901")),
                quantity(value(response, "902")), quantity(value(response, "911")),
                nonnegativeDecimal(value(response, "910")), identifier(value(response, "909")),
                nonnegativeDecimal(value(response, "914")), quantity(value(response, "915")),
                time(value(response, "908")));
    }

    private HoldingUpdateReceived holdingUpdate(KiwoomRealResponse response) {
        BigDecimal currentPrice = decimal(value(response, "10"));
        return new HoldingUpdateReceived(accountStockCode(response),
                currentPrice == null ? null : currentPrice.abs(),
                quantity(required(value(response, "930"))), quantity(value(response, "933")),
                nonnegativeDecimal(value(response, "931")), nonnegativeDecimal(value(response, "932")));
    }

    private void requireMember(EventAudience owner) {
        if (owner.scope() != EventAudience.Scope.MEMBER) {
            throw new Rejected(Reason.OWNER_MISMATCH);
        }
    }

    private String accountStockCode(KiwoomRealResponse response) {
        String item = text(response.item());
        String field = value(response, "9001");
        if (item == null && field == null) {
            throw new Rejected(Reason.MISSING_REQUIRED_FIELD);
        }
        Symbol selected = symbol(item == null ? field : item);
        if (item != null && field != null) {
            Symbol other = symbol(field);
            boolean differentCode = !selected.code().equals(other.code());
            boolean differentSuffix = selected.hasExchangeSuffix() && other.hasExchangeSuffix()
                    && selected.exchange() != other.exchange();
            if (differentCode || differentSuffix) {
                throw new Rejected(Reason.CONFLICTING_VALUES);
            }
        }
        return selected.code();
    }

    private Symbol symbol(String value) {
        if (!RealtimeStockCode.valid(value)) {
            throw new Rejected(Reason.INVALID_VALUE);
        }
        if (value.endsWith("_NX")) {
            return new Symbol(value.substring(0, 6), Exchange.NXT, true);
        }
        if (value.endsWith("_AL")) {
            return new Symbol(value.substring(0, 6), Exchange.SOR, true);
        }
        return new Symbol(value, Exchange.KRX, false);
    }

    private Exchange exchange(Symbol symbol, String field) {
        if (field == null) {
            return symbol.exchange();
        }
        Exchange explicit = switch (field) {
            case "KRX" -> Exchange.KRX;
            case "NXT" -> Exchange.NXT;
            default -> Exchange.UNKNOWN;
        };
        if (symbol.hasExchangeSuffix() && explicit != Exchange.UNKNOWN && explicit != symbol.exchange()) {
            throw new Rejected(Reason.CONFLICTING_VALUES);
        }
        return explicit;
    }

    private StockTradeReceived.PriceMovement movement(String value) {
        return switch (value == null ? "" : value) {
            case "1" -> StockTradeReceived.PriceMovement.LIMIT_UP;
            case "2" -> StockTradeReceived.PriceMovement.UP;
            case "3" -> StockTradeReceived.PriceMovement.FLAT;
            case "4" -> StockTradeReceived.PriceMovement.LIMIT_DOWN;
            case "5" -> StockTradeReceived.PriceMovement.DOWN;
            default -> StockTradeReceived.PriceMovement.UNKNOWN;
        };
    }

    private TradeSide tradeSide(String value) {
        if (value != null && value.startsWith("+")) {
            return TradeSide.BUY;
        }
        if (value != null && value.startsWith("-")) {
            return TradeSide.SELL;
        }
        return TradeSide.UNKNOWN;
    }

    private OrderSide orderSide(String value) {
        return switch (value == null ? "" : value) {
            case "1" -> OrderSide.SELL;
            case "2" -> OrderSide.BUY;
            default -> OrderSide.UNKNOWN;
        };
    }

    private OrderUpdateReceived.Status status(String value) {
        return switch (value) {
            case "접수" -> OrderUpdateReceived.Status.RECEIVED;
            case "확인" -> OrderUpdateReceived.Status.CONFIRMED;
            case "체결" -> OrderUpdateReceived.Status.EXECUTED;
            case "취소" -> OrderUpdateReceived.Status.CANCELLED;
            case "거부" -> OrderUpdateReceived.Status.REJECTED;
            default -> OrderUpdateReceived.Status.UNKNOWN;
        };
    }

    private OrderUpdateReceived.Action action(String value) {
        if (value == null) {
            return OrderUpdateReceived.Action.UNKNOWN;
        }
        String label = value.replaceFirst("^[+-]", "");
        return switch (label) {
            case "매수", "매도" -> OrderUpdateReceived.Action.NEW;
            case "매수정정", "매도정정" -> OrderUpdateReceived.Action.MODIFY;
            case "매수취소", "매도취소" -> OrderUpdateReceived.Action.CANCEL;
            default -> OrderUpdateReceived.Action.UNKNOWN;
        };
    }

    private String value(KiwoomRealResponse response, String fid) {
        return text(response.values().get(fid));
    }

    private String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private String required(String value) {
        String result = text(value);
        if (result == null) {
            throw new Rejected(Reason.MISSING_REQUIRED_FIELD);
        }
        return result;
    }

    private String identifier(String value) {
        if (value != null && !value.matches("[0-9]+")) {
            throw new Rejected(Reason.INVALID_VALUE);
        }
        return value;
    }

    private BigDecimal decimal(String value) {
        if (value == null) {
            return null;
        }
        if (!value.matches("[+-]?[0-9]+(?:\\.[0-9]+)?")) {
            throw new Rejected(Reason.INVALID_VALUE);
        }
        return new BigDecimal(value);
    }

    private BigDecimal nonnegativeDecimal(String value) {
        BigDecimal result = decimal(value);
        if (result != null && result.signum() < 0) {
            throw new Rejected(Reason.INVALID_VALUE);
        }
        return result;
    }

    private Long signedQuantity(String value) {
        if (value == null) {
            return null;
        }
        if (!value.matches("[+-]?[0-9]+")) {
            throw new Rejected(Reason.INVALID_VALUE);
        }
        return Long.valueOf(value);
    }

    private Long quantity(String value) {
        Long result = signedQuantity(value);
        if (result != null && result < 0) {
            throw new Rejected(Reason.INVALID_VALUE);
        }
        return result;
    }

    private Long absoluteQuantity(String value) {
        Long result = signedQuantity(value);
        return result == null ? null : Math.absExact(result);
    }

    private LocalTime time(String value) {
        if (value == null) {
            return null;
        }
        if (!value.matches("[0-9]{6}")) {
            throw new Rejected(Reason.INVALID_VALUE);
        }
        return LocalTime.parse(value, TIME);
    }

    private record Symbol(String code, Exchange exchange, boolean hasExchangeSuffix) {}

    private static final class Rejected extends RuntimeException {
        private final Reason reason;

        private Rejected(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }
    }

    public record Result(List<RealtimeEvent> events, List<KiwoomRealtimeProblem> problems) {
        public Result {
            events = List.copyOf(events);
            problems = List.copyOf(problems);
        }
    }
}
