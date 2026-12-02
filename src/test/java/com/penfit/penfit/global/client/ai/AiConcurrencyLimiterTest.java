package com.penfit.penfit.global.client.ai;

import com.penfit.penfit.global.config.AiProperties;
import com.penfit.penfit.global.error.BusinessException;
import com.penfit.penfit.global.error.ErrorCode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiConcurrencyLimiterTest {

    private AiConcurrencyLimiter limiter(int max) {
        AiProperties properties = new AiProperties("http://localhost", "key", Duration.ofSeconds(3), max,
                new AiProperties.Timeout(Duration.ofSeconds(1), Duration.ofSeconds(1),
                        Duration.ofSeconds(1), Duration.ofSeconds(1)));
        return new AiConcurrencyLimiter(properties, new SimpleMeterRegistry());
    }

    @Test
    @DisplayName("상한까지는 허용하고 초과분은 즉시 AI4291 로 거절한다")
    void rejectsBeyondLimit() {
        AiConcurrencyLimiter limiter = limiter(2);
        limiter.acquire();
        limiter.acquire();

        assertThat(limiter.inFlight()).isEqualTo(2);
        assertThatThrownBy(limiter::acquire)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.AI_RATE_LIMITED);
    }

    @Test
    @DisplayName("해제하면 다시 허용한다")
    void releasesPermit() {
        AiConcurrencyLimiter limiter = limiter(1);
        limiter.acquire();
        limiter.release();

        limiter.acquire();
        assertThat(limiter.inFlight()).isEqualTo(1);
    }
}
