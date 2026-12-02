package com.penfit.penfit.global.config;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties(prefix = "penfit.ai")
public record AiProperties(
        String baseUrl,
        String apiKey,
        Duration connectTimeout,
        @Min(1) int maxConcurrentCalls,
        Timeout timeout
) {

    public record Timeout(
            Duration passport,
            Duration pensionPlan,
            Duration productRecommendation,
            Duration spendingMission
    ) {
    }
}
