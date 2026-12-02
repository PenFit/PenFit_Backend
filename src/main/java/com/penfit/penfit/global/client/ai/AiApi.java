package com.penfit.penfit.global.client.ai;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum AiApi {

    PASSPORT("/passport", false),
    PENSION_PLAN("/plan", true),
    PRODUCT_RECOMMENDATION("/product", true),
    SPENDING_MISSION("/transaction", true);

    private final String path;
    private final boolean concurrencyLimited;
}
