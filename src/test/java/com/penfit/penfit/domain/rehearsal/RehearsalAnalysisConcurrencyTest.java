package com.penfit.penfit.domain.rehearsal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.penfit.penfit.domain.rehearsal.entity.Rehearsal;
import com.penfit.penfit.domain.rehearsal.repository.RehearsalRepository;
import com.penfit.penfit.domain.user.repository.UserRepository;
import com.penfit.penfit.global.client.ai.AiClient;
import com.penfit.penfit.global.client.kakao.KakaoOAuthClient;
import com.penfit.penfit.global.enums.RehearsalStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class RehearsalAnalysisConcurrencyTest {

    private static final String PROFILE_BODY = """
            {"ageBand":"AGE_23_25","occupationType":"REGULAR_EMPLOYEE","monthlySalary":2800000,
             "livingExpenseBand":"LIVING_LE_1M","assetBand":"ASSET_LT_10M","debtBand":"DEBT_NONE",
             "emergencyFundBand":"EMERGENCY_LT_1M","monthlySavings":300000,"currentInvestment":100000}
            """;
    private static final String SETUP_BODY = """
            {"accountType":"PENSION_SAVINGS_FUND","monthlyContribution":100000}
            """;
    private static final String[][] ANSWERS = {
            {"JOB_CHANGE", "KEEP"}, {"INDEPENDENCE", "CUT_EXPENSE_AND_KEEP"},
            {"MARRIAGE", "REDUCE_EVENT_COST_AND_KEEP"}, {"HOME_PURCHASE", "DELAY_EVENT"},
            {"CHILDBIRTH", "KEEP"}, {"MARKET_DOWNTURN", "KEEP"},
    };

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RehearsalRepository rehearsalRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    @Qualifier("aiTaskExecutor")
    private ThreadPoolTaskExecutor aiTaskExecutor;

    @MockitoBean
    private AiClient aiClient;

    @MockitoBean
    private KakaoOAuthClient kakaoOAuthClient;

    private final List<Long> createdUserIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        createdUserIds.forEach(userRepository::deleteById);
        createdUserIds.clear();
    }

    @Test
    @DisplayName("분석 대기열이 가득 차 거절되면 리허설이 FAILED(AI4291) 로 기록된다")
    void rejectedAnalysisIsRecordedAsFailed() throws Exception {
        String token = demoLogin();
        long rehearsalId = prepareRehearsal(token);

        int capacity = aiTaskExecutor.getMaxPoolSize() + aiTaskExecutor.getQueueCapacity();
        CountDownLatch release = new CountDownLatch(1);
        for (int i = 0; i < capacity; i++) {
            aiTaskExecutor.execute(() -> awaitQuietly(release));
        }

        try {
            mockMvc.perform(post("/api/v1/rehearsals/" + rehearsalId + "/complete")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isAccepted());

            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                Rehearsal rehearsal = rehearsalRepository.findById(rehearsalId).orElseThrow();
                assertThat(rehearsal.getStatus()).isEqualTo(RehearsalStatus.FAILED);
                assertThat(rehearsal.getFailureCode()).isEqualTo("AI4291");
            });
        } finally {
            release.countDown();
        }
    }

    @Test
    @DisplayName("같은 리허설에 완료 요청이 동시에 오면 하나만 접수된다")
    void concurrentCompleteAcceptsOnlyOne() throws Exception {
        String token = demoLogin();
        long rehearsalId = prepareRehearsal(token);

        int attempts = 2;
        CyclicBarrier barrier = new CyclicBarrier(attempts);
        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            results.add(pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                MvcResult result = mockMvc.perform(post("/api/v1/rehearsals/" + rehearsalId + "/complete")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                        .andReturn();
                return result.getResponse().getStatus();
            }));
        }

        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> future : results) {
            statuses.add(future.get(10, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        assertThat(statuses).containsExactlyInAnyOrder(202, 409);
    }

    private String demoLogin() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/demo-login"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString()).get("data");
        createdUserIds.add(data.get("userId").asLong());
        return data.get("accessToken").asText();
    }

    private long prepareRehearsal(String token) throws Exception {
        mockMvc.perform(post("/api/v1/users/me/financial-profile")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(PROFILE_BODY))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/users/me/pension-setup")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(SETUP_BODY))
                .andExpect(status().isCreated());
        MvcResult started = mockMvc.perform(post("/api/v1/users/me/rehearsals")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isCreated())
                .andReturn();
        long rehearsalId = objectMapper.readTree(started.getResponse().getContentAsString())
                .get("data").get("rehearsalId").asLong();
        for (String[] answer : ANSWERS) {
            mockMvc.perform(post("/api/v1/rehearsals/" + rehearsalId + "/answers/" + answer[0])
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"optionCode\":\"" + answer[1] + "\"}"))
                    .andExpect(status().isCreated());
        }
        return rehearsalId;
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
