package com.trade101.global.response;

import com.trade101.global.error.ErrorCode;
import com.trade101.global.error.ErrorDetail;

public record ApiResponse<T>(boolean success, T data, ErrorDetail error) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data, null);
    }

    public static ApiResponse<Void> fail(ErrorCode code, String message) {
        return new ApiResponse<>(false, null, new ErrorDetail(code.name(), message));
    }
}
