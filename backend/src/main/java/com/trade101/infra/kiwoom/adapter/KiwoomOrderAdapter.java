package com.trade101.infra.kiwoom.adapter;

import com.trade101.domain.order.gateway.OrderGateway;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.api.order.KiwoomOrderApi;
import com.trade101.infra.kiwoom.api.order.KiwoomOrderApi.KiwoomAmendOrderRequest;
import com.trade101.infra.kiwoom.api.order.KiwoomOrderApi.KiwoomCancelOrderRequest;
import com.trade101.infra.kiwoom.api.order.KiwoomOrderApi.KiwoomOrderRequest;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.client.KiwoomResponse.OrderResponse;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public class KiwoomOrderAdapter implements OrderGateway {
    private static final Pattern INPUT = Pattern.compile("\\[(1517|1902):[^\\[\\]]*\\]");
    private static final Pattern BUSINESS = Pattern.compile("\\[2000\\]\\((RC4058|RC4027|800033|RC4025):[^()]*\\)");
    private static final Pattern CHANGE_REJECTION = Pattern.compile("\\[2000\\]\\(RC4032:[^()]*\\)");
    private static final Pattern MARKERS = Pattern.compile("\\[");
    private static final Pattern INNER_MARKERS = Pattern.compile("\\([A-Za-z0-9]+:");
    private final KiwoomCredentialProvider kiwoomCredentialProvider;
    private final KiwoomOrderApi kiwoomOrderApi;

    public KiwoomOrderAdapter(KiwoomCredentialProvider kiwoomCredentialProvider, KiwoomOrderApi kiwoomOrderApi) {
        this.kiwoomCredentialProvider = kiwoomCredentialProvider;
        this.kiwoomOrderApi = kiwoomOrderApi;
    }

    @Override
    public Result placeOrder(Long memberId, Command command) {
        KiwoomCredential credential;
        try {
            credential = kiwoomCredentialProvider.getMemberCredential(memberId);
        } catch (KiwoomCredentialNotFoundException failure) {
            return new NotSent(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
        } catch (BusinessException failure) {
            return new NotSent(failure.getErrorCode());
        } catch (RuntimeException failure) {
            return new NotSent(ErrorCode.INTERNAL_ERROR);
        }
        try {
            return switch (command.action()) {
                case "AMEND" -> classifyChange(kiwoomOrderApi.amend(credential, new KiwoomAmendOrderRequest(
                        "KRX", command.targetOrderNumber(), command.stockCode(),
                        Long.toString(command.quantity()), Long.toString(command.price()))));
                case "CANCEL" -> classifyChange(kiwoomOrderApi.cancel(credential, new KiwoomCancelOrderRequest(
                        "KRX", command.targetOrderNumber(), command.stockCode(), Long.toString(command.quantity()))));
                case "BUY" -> classify(sendPlacement(credential, command, true));
                case "SELL" -> classify(sendPlacement(credential, command, false));
                default -> new NotSent(ErrorCode.INVALID_INPUT);
            };
        } catch (KiwoomException failure) {
            return failure.isDefinitelyNotSent() ? new NotSent(failure.getErrorCode()) : new Unknown();
        }
    }

    private OrderResponse sendPlacement(KiwoomCredential credential, Command command, boolean buy) {
        boolean marketOrder = "MARKET".equals(command.orderType());
        KiwoomOrderRequest orderRequest = new KiwoomOrderRequest("KRX", command.stockCode(),
                Long.toString(command.quantity()),
                marketOrder ? "" : Long.toString(command.price()), marketOrder ? "3" : "0");
        return kiwoomOrderApi.place(credential, buy, orderRequest);
    }

    public Result classify(OrderResponse response) {
        return classify(response, false);
    }

    private Result classifyChange(OrderResponse response) {
        return classify(response, true);
    }

    private Result classify(OrderResponse response, boolean changeOrder) {
        JsonNode responseBody = response.body();
        if (responseBody == null || !responseBody.isObject()) {
            return new Unknown();
        }
        JsonNode returnCodeNode = responseBody.get("return_code");
        JsonNode returnMessageNode = responseBody.get("return_msg");
        JsonNode orderNumberNode = responseBody.get("ord_no");
        if (returnCodeNode == null || !returnCodeNode.isIntegralNumber() || !returnCodeNode.canConvertToInt()
                || (orderNumberNode != null && !orderNumberNode.isNull() && !orderNumberNode.isString())) {
            return new Unknown();
        }
        boolean missingOrderNumber = orderNumberNode == null || orderNumberNode.isNull()
                || orderNumberNode.stringValue().isEmpty();
        if (response.status() >= 200 && response.status() < 300 && returnCodeNode.intValue() == 0 && !missingOrderNumber
                && orderNumberNode.stringValue().matches(changeOrder ? "[0-9]{1,7}" : "[0-9]+")) {
            return new Accepted(orderNumberNode.stringValue());
        }
        if (response.status() != 200 || !missingOrderNumber || returnMessageNode == null || !returnMessageNode.isString()) {
            return new Unknown();
        }
        String returnMessage = returnMessageNode.stringValue();
        if (MARKERS.matcher(returnMessage).results().count() != 1) {
            return new Unknown();
        }
        long innerMarkers = INNER_MARKERS.matcher(returnMessage).results().count();
        if (changeOrder) {
            if (returnCodeNode.intValue() == 20 && innerMarkers == 1 && CHANGE_REJECTION.matcher(returnMessage).find()) {
                return new Rejected(ErrorCode.ORDER_REJECTED);
            }
            return new Unknown();
        }
        Matcher inputErrorMatcher = INPUT.matcher(returnMessage);
        if (innerMarkers == 0 && inputErrorMatcher.find()
                && ((returnCodeNode.intValue() == 2 && "1517".equals(inputErrorMatcher.group(1)))
                || (returnCodeNode.intValue() == 7 && "1902".equals(inputErrorMatcher.group(1))))) {
            return new Rejected(ErrorCode.INVALID_INPUT);
        }
        if (returnCodeNode.intValue() == 20 && innerMarkers == 1 && BUSINESS.matcher(returnMessage).find()) {
            return new Rejected(ErrorCode.ORDER_REJECTED);
        }
        return new Unknown();
    }
}
