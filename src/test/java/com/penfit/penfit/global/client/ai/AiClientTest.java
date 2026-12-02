package com.penfit.penfit.global.client.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.penfit.penfit.global.client.ai.dto.PassportAnalyzeResponse;
import com.penfit.penfit.global.config.AiProperties;
import com.penfit.penfit.global.error.BusinessException;
import com.penfit.penfit.global.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiClientTest {

    private static final String UNUSED_PORT_URL = "http://127.0.0.1:1";

    @Test
    @DisplayName("AI 서버에 연결하지 못하면 시간 초과가 아니라 서버 오류로 처리한다")
    void distinguishesConnectFailureFromTimeout() {
        AiClient client = clientOf(UNUSED_PORT_URL);

        assertThatThrownBy(() -> client.call(AiApi.PASSPORT, "{}", PassportAnalyzeResponse.class, 1L))
                .isInstanceOf(BusinessException.class)
                .extracting(exception -> ((BusinessException) exception).getErrorCode())
                .isEqualTo(ErrorCode.AI_SERVER_ERROR);
    }

    @Test
    @DisplayName("연결 실패는 CONNECT_FAILED 로 기록한다")
    void logsConnectFailure() {
        AiCallLogger logger = Mockito.mock(AiCallLogger.class);
        AiClient client = new AiClient(propertiesOf(UNUSED_PORT_URL), logger, new ObjectMapper(), limiterFor(UNUSED_PORT_URL));

        assertThatThrownBy(() -> client.call(AiApi.PASSPORT, "{}", PassportAnalyzeResponse.class, 1L))
                .isInstanceOf(BusinessException.class);

        Mockito.verify(logger).failure(
                Mockito.eq(1L), Mockito.eq(AiApi.PASSPORT), Mockito.any(),
                Mockito.isNull(), Mockito.eq("CONNECT_FAILED"), Mockito.anyLong());
    }

    @Test
    @DisplayName("API 마다 정해진 경로를 사용한다")
    void usesFixedPaths() {
        assertThat(AiApi.PASSPORT.getPath()).isEqualTo("/passport");
        assertThat(AiApi.PENSION_PLAN.getPath()).isEqualTo("/plan");
        assertThat(AiApi.PRODUCT_RECOMMENDATION.getPath()).isEqualTo("/product");
        assertThat(AiApi.SPENDING_MISSION.getPath()).isEqualTo("/transaction");
    }

    @Test
    @DisplayName("동시 호출 상한이 차면 요청 스레드에서 부르는 API 는 AI 를 호출하지 않고 AI4291 로 거절한다")
    void rejectsLimitedApiWhenFull() {
        AiConcurrencyLimiter limiter = limiterOf(1);
        limiter.acquire();
        AiClient client = clientWith(limiter);

        assertThatThrownBy(() -> client.call(AiApi.PENSION_PLAN, "{}", PassportAnalyzeResponse.class, 1L))
                .isInstanceOf(BusinessException.class)
                .extracting(exception -> ((BusinessException) exception).getErrorCode())
                .isEqualTo(ErrorCode.AI_RATE_LIMITED);
    }

    @Test
    @DisplayName("패스포트 분석은 전용 스레드에서 돌기 때문에 상한이 차도 AI 를 호출한다")
    void passportAnalysisBypassesLimit() {
        AiConcurrencyLimiter limiter = limiterOf(1);
        limiter.acquire();
        AiClient client = clientWith(limiter);

        assertThatThrownBy(() -> client.call(AiApi.PASSPORT, "{}", PassportAnalyzeResponse.class, 1L))
                .isInstanceOf(BusinessException.class)
                .extracting(exception -> ((BusinessException) exception).getErrorCode())
                .isEqualTo(ErrorCode.AI_SERVER_ERROR);
    }

    @Test
    @DisplayName("호출이 실패해도 허가를 돌려준다")
    void releasesPermitOnFailure() {
        AiConcurrencyLimiter limiter = limiterOf(1);
        AiClient client = clientWith(limiter);

        assertThatThrownBy(() -> client.call(AiApi.PENSION_PLAN, "{}", PassportAnalyzeResponse.class, 1L))
                .isInstanceOf(BusinessException.class);

        assertThat(limiter.inFlight()).isZero();
    }

    private AiClient clientWith(AiConcurrencyLimiter limiter) {
        return new AiClient(propertiesOf(UNUSED_PORT_URL), Mockito.mock(AiCallLogger.class), new ObjectMapper(), limiter);
    }

    private AiConcurrencyLimiter limiterOf(int max) {
        AiProperties properties = new AiProperties(UNUSED_PORT_URL, "test-key", Duration.ofSeconds(1), max,
                new AiProperties.Timeout(Duration.ofSeconds(2), Duration.ofSeconds(2),
                        Duration.ofSeconds(2), Duration.ofSeconds(2)));
        return new AiConcurrencyLimiter(properties, new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
    }

    private AiClient clientOf(String baseUrl) {
        return new AiClient(propertiesOf(baseUrl), Mockito.mock(AiCallLogger.class), new ObjectMapper(), limiterFor(baseUrl));
    }

    private AiConcurrencyLimiter limiterFor(String baseUrl) {
        return new AiConcurrencyLimiter(propertiesOf(baseUrl), new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
    }

    private AiProperties propertiesOf(String baseUrl) {
        return new AiProperties(baseUrl, "test-key", Duration.ofSeconds(1), 10,
                new AiProperties.Timeout(Duration.ofSeconds(2), Duration.ofSeconds(2),
                        Duration.ofSeconds(2), Duration.ofSeconds(2)));
    }
}
