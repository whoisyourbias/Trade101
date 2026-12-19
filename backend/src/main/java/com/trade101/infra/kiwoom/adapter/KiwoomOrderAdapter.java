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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public class KiwoomOrderAdapter implements OrderGateway {
    private static final Logger LOG = LoggerFactory.getLogger(KiwoomOrderAdapter.class);
    private static final Pattern INPUT = Pattern.compile("\\[(1517|1902):[^\\[\\]]*\\]");
    private static final Pattern BUSINESS = Pattern.compile("\\[2000\\]\\((RC4058|RC4010|RC4027|800033|RC4025):[^()]*\\)");
    private static final Pattern CHANGE_REJECTION = Pattern.compile("\\[2000\\]\\((RC4032|RC4033|RC4042|RC4043):[^()]*\\)");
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
            return notSent(command, ErrorCode.KIWOOM_CONNECTION_REQUIRED, failure);
        } catch (BusinessException failure) {
            return notSent(command, failure.getErrorCode(), failure);
        } catch (RuntimeException failure) {
            return notSent(command, ErrorCode.INTERNAL_ERROR, failure);
        }
        try {
            return switch (command.action()) {
                case "AMEND" -> classify(kiwoomOrderApi.amend(credential, new KiwoomAmendOrderRequest(
                        "KRX", command.targetOrderNumber(), command.stockCode(),
                        Long.toString(command.quantity()), Long.toString(command.price()))), OrderRequestKind.AMEND);
                case "CANCEL" -> classify(kiwoomOrderApi.cancel(credential, new KiwoomCancelOrderRequest(
                        "KRX", command.targetOrderNumber(), command.stockCode(), Long.toString(command.quantity()))), OrderRequestKind.CANCEL);
                case "BUY" -> sendPlacement(credential, command, true);
                case "SELL" -> sendPlacement(credential, command, false);
                default -> new NotSent(ErrorCode.INVALID_INPUT);
            };
        } catch (KiwoomException failure) {
            LOG.error("키움 주문 연동 오류 requestId={} action={} stockCode={} definitelyNotSent={} errorCode={} message={}",
                    MDC.get("orderRequestId"), command.action(), command.stockCode(), failure.isDefinitelyNotSent(),
                    failure.getErrorCode(), failure.getMessage());
            return failure.isDefinitelyNotSent() ? new NotSent(failure.getErrorCode()) : new Unknown();
        }
    }

    private Result sendPlacement(KiwoomCredential credential, Command command, boolean buy) {
        boolean marketOrder = "MARKET".equals(command.orderType());
        KiwoomOrderRequest orderRequest = new KiwoomOrderRequest("KRX", command.stockCode(),
                Long.toString(command.quantity()),
                marketOrder ? "" : Long.toString(command.price()), marketOrder ? "3" : "0");
        OrderResponse response = kiwoomOrderApi.place(credential, buy, orderRequest);
        Result result = classify(response);
        if (result instanceof Rejected || result instanceof Unknown) {
            logResponse(command, response, result);
        }
        return result;
    }

    private NotSent notSent(Command command, ErrorCode errorCode, RuntimeException failure) {
        LOG.error("키움 주문 자격증명 조회 오류 requestId={} action={} stockCode={} errorCode={} exceptionType={} message={}",
                MDC.get("orderRequestId"), command.action(), command.stockCode(), errorCode,
                failure.getClass().getSimpleName(), errorCode.getMessage());
        return new NotSent(errorCode);
    }

    private void logResponse(Command command, OrderResponse response, Result result) {
        JsonNode returnCodeNode = response.body() == null ? null : response.body().get("return_code");
        Integer returnCode = null;
        if (returnCodeNode != null && returnCodeNode.isIntegralNumber() && returnCodeNode.canConvertToInt()) {
            returnCode = returnCodeNode.intValue();
        }
        if (result instanceof Rejected) {
            LOG.warn("키움 주문 거절 requestId={} action={} stockCode={} httpStatus={} return_code={} return_msg={}",
                    MDC.get("orderRequestId"), command.action(), command.stockCode(), response.status(), returnCode, response.logMessage());
        } else {
            LOG.error("키움 주문 응답 결과 미확인 requestId={} action={} stockCode={} httpStatus={} return_code={} return_msg={}",
                    MDC.get("orderRequestId"), command.action(), command.stockCode(), response.status(), returnCode, response.logMessage());
        }
    }

    public Result classify(OrderResponse response) {
        return classify(response, OrderRequestKind.NEW_ORDER);
    }

    private Result classify(OrderResponse response, OrderRequestKind requestKind) {
        boolean changeOrder = requestKind != OrderRequestKind.NEW_ORDER;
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
            Matcher changeRejectionMatcher = CHANGE_REJECTION.matcher(returnMessage);
            if (returnCodeNode.intValue() == 20 && innerMarkers == 1 && changeRejectionMatcher.find()) {
                return classifyChangeRejection(changeRejectionMatcher.group(1), requestKind);
            }
            return new Unknown();
        }
        Matcher inputErrorMatcher = INPUT.matcher(returnMessage);
        if (innerMarkers == 0 && inputErrorMatcher.find()
                && ((returnCodeNode.intValue() == 2 && "1517".equals(inputErrorMatcher.group(1)))
                || (returnCodeNode.intValue() == 7 && "1902".equals(inputErrorMatcher.group(1))))) {
            return new Rejected(ErrorCode.INVALID_INPUT);
        }
        Matcher businessMatcher = BUSINESS.matcher(returnMessage);
        if (returnCodeNode.intValue() == 20 && innerMarkers == 1 && businessMatcher.find()) {
            // 장종료(RC4058)와 영업일 아님(RC4010)은 신규 주문에서만 관찰했으므로 정정·취소에는 적용하지 않는다.
            return switch (businessMatcher.group(1)) {
                case "RC4058", "RC4010" -> new Rejected(ErrorCode.ORDER_MARKET_CLOSED);
                default -> new Rejected(ErrorCode.ORDER_REJECTED);
            };
        }
        return new Unknown();
    }

    // 장중 관찰 기록에서 API별로 확인한 사유 코드만 구분하고, 그 밖의 조합은 결과 미확인으로 남긴다.
    private Result classifyChangeRejection(String reasonCode, OrderRequestKind requestKind) {
        return switch (reasonCode) {
            case "RC4032" -> new Rejected(ErrorCode.ORDER_REJECTED);
            case "RC4033" -> new Rejected(ErrorCode.ORDER_NOTHING_TO_CHANGE);
            case "RC4042" -> requestKind == OrderRequestKind.AMEND
                    ? new Rejected(ErrorCode.ORDER_CHANGE_QUANTITY_EXCEEDED) : new Unknown();
            case "RC4043" -> requestKind == OrderRequestKind.CANCEL
                    ? new Rejected(ErrorCode.ORDER_CHANGE_QUANTITY_EXCEEDED) : new Unknown();
            default -> new Unknown();
        };
    }

    private enum OrderRequestKind {
        NEW_ORDER,
        AMEND,
        CANCEL
    }
}
