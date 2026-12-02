import http from 'k6/http';
import { check, sleep } from 'k6';
import { Trend, Counter, Rate } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const ANALYSIS_VUS = Number(__ENV.ANALYSIS_VUS || 5);
const BROWSE_VUS = Number(__ENV.BROWSE_VUS || 10);
const DURATION = __ENV.DURATION || '90s';
const POLL_MAX_SECONDS = Number(__ENV.POLL_MAX_SECONDS || 180);

export const options = {
  scenarios: {
    analysis: { executor: 'per-vu-iterations', vus: ANALYSIS_VUS, iterations: 1, maxDuration: '10m', exec: 'analysis' },
    browse: { executor: 'constant-vus', vus: BROWSE_VUS, duration: DURATION, exec: 'browse' },
    sampler: { executor: 'constant-vus', vus: 1, duration: DURATION, exec: 'sample' },
  },
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'max'],
};

const acceptMs = new Trend('analysis_accept_202_ms', true);
const totalMs = new Trend('analysis_total_ms', true);
const planSyncMs = new Trend('plan_sync_ms', true);
const readMs = new Trend('read_users_me_ms', true);
const readErrors = new Rate('read_users_me_errors');
const analysisDone = new Counter('analysis_completed');
const analysisFailed = new Counter('analysis_failed');
const analysisTimeout = new Counter('analysis_poll_timeout');
const planErrors = new Rate('plan_sync_errors');
const queued = new Trend('executor_queued');
const active = new Trend('executor_active');
const rejected = new Trend('executor_rejected_total');

const JSON_HEADERS = { 'Content-Type': 'application/json' };

function auth(token) {
  return { headers: Object.assign({ Authorization: `Bearer ${token}` }, JSON_HEADERS) };
}

function login() {
  const res = http.post(`${BASE}/api/v1/auth/demo-login`, null, { headers: JSON_HEADERS });
  check(res, { 'demo login 200': (r) => r.status === 200 });
  return res.json('data.accessToken');
}

function prepareRehearsal(token) {
  http.post(`${BASE}/api/v1/users/me/financial-profile`, JSON.stringify({
    ageBand: 'AGE_23_25', occupationType: 'REGULAR_EMPLOYEE', monthlySalary: 2800000,
    livingExpenseBand: 'LIVING_LE_1M', assetBand: 'ASSET_LT_10M', debtBand: 'DEBT_NONE',
    emergencyFundBand: 'EMERGENCY_LT_1M', monthlySavings: 300000, currentInvestment: 100000,
  }), auth(token));
  http.post(`${BASE}/api/v1/users/me/pension-setup`, JSON.stringify({
    accountType: 'PENSION_SAVINGS_FUND', monthlyContribution: 100000,
  }), auth(token));
  const started = http.post(`${BASE}/api/v1/users/me/rehearsals`, null, auth(token));
  const rehearsalId = started.json('data.rehearsalId');
  const answers = [
    ['JOB_CHANGE', 'KEEP'], ['INDEPENDENCE', 'CUT_EXPENSE_AND_KEEP'],
    ['MARRIAGE', 'REDUCE_EVENT_COST_AND_KEEP'], ['HOME_PURCHASE', 'DELAY_EVENT'],
    ['CHILDBIRTH', 'KEEP'], ['MARKET_DOWNTURN', 'KEEP'],
  ];
  for (const [scenario, option] of answers) {
    http.post(`${BASE}/api/v1/rehearsals/${rehearsalId}/answers/${scenario}`,
      JSON.stringify({ optionCode: option }), auth(token));
  }
  return rehearsalId;
}

export function analysis() {
  const token = login();
  const rehearsalId = prepareRehearsal(token);

  const t0 = Date.now();
  const accepted = http.post(`${BASE}/api/v1/rehearsals/${rehearsalId}/complete`, null, auth(token));
  acceptMs.add(Date.now() - t0);
  check(accepted, { 'complete 202': (r) => r.status === 202 });

  let status = 'ANALYZING';
  const deadline = t0 + POLL_MAX_SECONDS * 1000;
  while (Date.now() < deadline) {
    sleep(1);
    const res = http.get(`${BASE}/api/v1/rehearsals/${rehearsalId}`, auth(token));
    status = res.json('data.status.code');
    if (status === 'COMPLETED' || status === 'FAILED') break;
  }
  totalMs.add(Date.now() - t0);
  if (status === 'COMPLETED') analysisDone.add(1);
  else if (status === 'FAILED') analysisFailed.add(1);
  else analysisTimeout.add(1);

  if (status !== 'COMPLETED') return;

  const p0 = Date.now();
  const plan = http.post(`${BASE}/api/v1/users/me/pension-plan`, null, auth(token));
  planSyncMs.add(Date.now() - p0);
  planErrors.add(plan.status !== 201);
}

export function browse() {
  if (!globalThis.__browseToken) globalThis.__browseToken = login();
  const token = globalThis.__browseToken;
  const t0 = Date.now();
  const res = http.get(`${BASE}/api/v1/users/me`, auth(token));
  readMs.add(Date.now() - t0);
  readErrors.add(res.status !== 200);
  sleep(0.5);
}

function metric(name) {
  const res = http.get(`${BASE}/actuator/metrics/${name}?tag=name:aiTaskExecutor`);
  if (res.status !== 200) return null;
  const m = res.json('measurements');
  return m && m.length ? m[0].value : null;
}

export function sample() {
  const q = metric('executor.queued');
  const a = metric('executor.active');
  if (q !== null) queued.add(q);
  if (a !== null) active.add(a);
  const rej = http.get(`${BASE}/actuator/metrics/ai.analysis.rejected`);
  if (rej.status === 200) rejected.add(rej.json('measurements.0.value'));
  sleep(1);
}

export function handleSummary(data) {
  const pick = (n) => (data.metrics[n] ? data.metrics[n].values : {});
  const out = {
    config: { ANALYSIS_VUS, BROWSE_VUS, DURATION, AI_DELAY: __ENV.AI_DELAY || 'n/a' },
    analysis_accept_202_ms: pick('analysis_accept_202_ms'),
    analysis_total_ms: pick('analysis_total_ms'),
    plan_sync_ms: pick('plan_sync_ms'),
    read_users_me_ms: pick('read_users_me_ms'),
    read_users_me_errors: pick('read_users_me_errors'),
    plan_sync_errors: pick('plan_sync_errors'),
    analysis_completed: pick('analysis_completed'),
    analysis_failed: pick('analysis_failed'),
    analysis_poll_timeout: pick('analysis_poll_timeout'),
    executor_queued: pick('executor_queued'),
    executor_active: pick('executor_active'),
    executor_rejected_total: pick('executor_rejected_total'),
  };
  const file = `tools/load/results/async-${ANALYSIS_VUS}vu-delay${__ENV.AI_DELAY || 'x'}.json`;
  return { [file]: JSON.stringify(out, null, 2), stdout: textSummary(out) };
}

function textSummary(o) {
  const f = (v) => (v === undefined || v === null ? '-' : Math.round(v));
  const t = (m) => `avg ${f(m.avg)}  p50 ${f(m['p(50)'])}  p95 ${f(m['p(95)'])}  max ${f(m.max)}`;
  return [
    '',
    `분석 VU ${o.config.ANALYSIS_VUS}, 조회 VU ${o.config.BROWSE_VUS}, AI 지연 ${o.config.AI_DELAY}s`,
    `분석 접수 202 (ms)     ${t(o.analysis_accept_202_ms)}`,
    `분석 완료까지 (ms)     ${t(o.analysis_total_ms)}`,
    `연금계획 동기 (ms)     ${t(o.plan_sync_ms)}   오류율 ${(o.plan_sync_errors.rate * 100 || 0).toFixed(1)}%`,
    `일반 조회 (ms)         ${t(o.read_users_me_ms)}   오류율 ${(o.read_users_me_errors.rate * 100 || 0).toFixed(1)}%`,
    `분석 결과  완료 ${o.analysis_completed.count || 0}  실패 ${o.analysis_failed.count || 0}  폴링초과 ${o.analysis_poll_timeout.count || 0}`,
    `스레드풀   큐 max ${f(o.executor_queued.max)}  활성 max ${f(o.executor_active.max)}  거절 누적 ${f(o.executor_rejected_total.max)}`,
    '',
  ].join('\n');
}
