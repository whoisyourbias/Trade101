package com.trade101.domain.stock.gateway;

import java.util.regex.Pattern;

public final class RealtimeStockCode {
    private static final Pattern FORMAT = Pattern.compile("[0-9A-Z]{6}(?:_NX|_AL)?");

    private RealtimeStockCode() {}

    public static boolean valid(String code) {
        return code != null && FORMAT.matcher(code).matches();
    }

}
