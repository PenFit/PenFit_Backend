package com.penfit.penfit.domain.passport.service;

import com.penfit.penfit.domain.rehearsal.event.RehearsalAnalysisRequested;
import com.penfit.penfit.global.error.ErrorCode;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.concurrent.RejectedExecutionException;

@Slf4j
@Component
public class PassportAnalysisLauncher {

    private final ThreadPoolTaskExecutor aiTaskExecutor;
    private final ThreadPoolTaskExecutor aiFallbackExecutor;
    private final PassportAnalysisService passportAnalysisService;
    private final Counter rejectedCounter;

    public PassportAnalysisLauncher(@Qualifier("aiTaskExecutor") ThreadPoolTaskExecutor aiTaskExecutor,
                                    @Qualifier("aiFallbackExecutor") ThreadPoolTaskExecutor aiFallbackExecutor,
                                    PassportAnalysisService passportAnalysisService,
                                    MeterRegistry meterRegistry) {
        this.aiTaskExecutor = aiTaskExecutor;
        this.aiFallbackExecutor = aiFallbackExecutor;
        this.passportAnalysisService = passportAnalysisService;
        this.rejectedCounter = meterRegistry.counter("ai.analysis.rejected");
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAnalysisRequested(RehearsalAnalysisRequested event) {
        try {
            aiTaskExecutor.execute(() -> passportAnalysisService.analyze(event.rehearsalId()));
        } catch (RejectedExecutionException e) {
            rejectedCounter.increment();
            log.error("AI 분석 대기열이 가득 참 rehearsalId={}", event.rehearsalId());
            recordRejection(event.rehearsalId());
        }
    }

    private void recordRejection(Long rehearsalId) {
        try {
            aiFallbackExecutor.execute(() -> markRejected(rehearsalId));
        } catch (RejectedExecutionException e) {
            log.error("거절 기록 대기열도 가득 참 rehearsalId={}", rehearsalId, e);
        }
    }

    private void markRejected(Long rehearsalId) {
        try {
            passportAnalysisService.markFailed(rehearsalId,
                    ErrorCode.AI_RATE_LIMITED, ErrorCode.AI_RATE_LIMITED.getMessage());
        } catch (RuntimeException e) {
            log.error("거절 기록 실패 rehearsalId={}", rehearsalId, e);
        }
    }
}
