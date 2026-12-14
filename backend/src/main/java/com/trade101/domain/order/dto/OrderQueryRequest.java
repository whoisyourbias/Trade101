package com.trade101.domain.order.dto;

public record OrderQueryRequest(String stockCode, String side, String cursor) {}
