package com.penfit.penfit.global.client.ai;

import com.penfit.penfit.global.config.AiProperties;
import com.penfit.penfit.global.error.BusinessException;
import com.penfit.penfit.global.error.ErrorCode;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.concurrent.Semaphore;

@Component
public class AiConcurrencyLimiter {

    private final Semaphore permits;
    private final int limit;
    private final MeterRegistry meterRegistry;

    public AiConcurrencyLimiter(AiProperties properties, MeterRegistry meterRegistry) {
        this.limit = properties.maxConcurrentCalls();
        this.permits = new Semaphore(limit);
        this.meterRegistry = meterRegistry;
        meterRegistry.gauge("ai.calls.in.flight", this, l -> l.limit - l.permits.availablePermits());
    }

    public void acquire() {
        if (!permits.tryAcquire()) {
            meterRegistry.counter("ai.calls.rejected").increment();
            throw new BusinessException(ErrorCode.AI_RATE_LIMITED);
        }
    }

    public void release() {
        permits.release();
    }

    public int inFlight() {
        return limit - permits.availablePermits();
    }
}
