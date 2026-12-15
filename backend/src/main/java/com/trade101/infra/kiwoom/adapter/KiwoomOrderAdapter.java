package com.trade101.infra.kiwoom.adapter;

import com.trade101.domain.order.gateway.OrderGateway;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.api.order.KiwoomOrderApi;
import com.trade101.infra.kiwoom.api.order.KiwoomOrderApi.KiwoomOrderRequest;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.client.KiwoomResponse.OrderResponse;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class KiwoomOrderAdapter implements OrderGateway {
    private static final Pattern INPUT = Pattern.compile("\\[(1517|1902):[^\\[\\]]*\\]");
    private static final Pattern BUSINESS = Pattern.compile("\\[2000\\]\\((RC4058|RC4027|800033|RC4025):[^()]*\\)");
    private static final Pattern MARKERS = Pattern.compile("\\[");
    private static final Pattern INNER_MARKERS = Pattern.compile("\\([A-Za-z0-9]+:");
    private final KiwoomCredentialProvider credentials;
    private final KiwoomOrderApi api;

    public KiwoomOrderAdapter(KiwoomCredentialProvider credentials, KiwoomOrderApi api) {
        this.credentials = credentials;
        this.api = api;
    }

    @Override
    public Result placeOrder(Long memberId, Command command) {
        KiwoomCredential credential;
        try {
            credential = credentials.getMemberCredential(memberId);
        } catch (KiwoomCredentialNotFoundException failure) {
            return new NotSent(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
        } catch (BusinessException failure) {
            return new NotSent(failure.getErrorCode());
        } catch (RuntimeException failure) {
            return new NotSent(ErrorCode.INTERNAL_ERROR);
        }
        boolean market = "MARKET".equals(command.orderType());
        var request = new KiwoomOrderRequest("KRX", command.stockCode(), Long.toString(command.quantity()),
                market ? "" : Long.toString(command.price()), market ? "3" : "0");
        try {
            return classify(api.place(credential, "BUY".equals(command.action()), request));
        } catch (KiwoomException failure) {
            return failure.isDefinitelyNotSent() ? new NotSent(failure.getErrorCode()) : new Unknown();
        }
    }

    public Result classify(OrderResponse response) {
        var body = response.body();
        if (body == null || !body.isObject()) {
            return new Unknown();
        }
        var code = body.get("return_code");
        var message = body.get("return_msg");
        var number = body.get("ord_no");
        if (code == null || !code.isIntegralNumber() || !code.canConvertToInt()
                || (number != null && !number.isNull() && !number.isString())) {
            return new Unknown();
        }
        boolean missing = number == null || number.isNull() || number.stringValue().isEmpty();
        if (response.status() >= 200 && response.status() < 300 && code.intValue() == 0 && !missing
                && number.stringValue().matches("[0-9]+")) {
            return new Accepted(number.stringValue());
        }
        if (response.status() != 200 || !missing || message == null || !message.isString()) {
            return new Unknown();
        }
        String text = message.stringValue();
        if (MARKERS.matcher(text).results().count() != 1) {
            return new Unknown();
        }
        var input = INPUT.matcher(text);
        long innerMarkers = INNER_MARKERS.matcher(text).results().count();
        if (innerMarkers == 0 && input.find() && ((code.intValue() == 2 && "1517".equals(input.group(1)))
                || (code.intValue() == 7 && "1902".equals(input.group(1))))) {
            return new Rejected(ErrorCode.INVALID_INPUT);
        }
        if (code.intValue() == 20 && innerMarkers == 1 && BUSINESS.matcher(text).find()) {
            return new Rejected(ErrorCode.ORDER_REJECTED);
        }
        return new Unknown();
    }
}
