import http from 'k6/http';
import { check, sleep } from 'k6';
import { Trend, Rate } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const SYNC_VUS = Number(__ENV.SYNC_VUS || 60);
const BROWSE_VUS = Number(__ENV.BROWSE_VUS || 10);
const DURATION = __ENV.DURATION || '40s';

export const options = {
  setupTimeout: '10m',
  scenarios: {
    sync_plan: { executor: 'per-vu-iterations', vus: SYNC_VUS, iterations: 1, maxDuration: '5m', exec: 'syncPlan', startTime: '5s' },
    browse: { executor: 'constant-vus', vus: BROWSE_VUS, duration: DURATION, exec: 'browse' },
    sampler: { executor: 'constant-vus', vus: 1, duration: DURATION, exec: 'sample' },
  },
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'max'],
};

const planMs = new Trend('plan_sync_ms', true);
const planErrors = new Rate('plan_sync_errors');
const readMs = new Trend('read_users_me_ms', true);
const readErrors = new Rate('read_users_me_errors');
const tomcatBusy = new Trend('tomcat_threads_busy');
const hikariPending = new Trend('hikari_pending');

const JSON_HEADERS = { 'Content-Type': 'application/json' };
const auth = (t) => ({ headers: Object.assign({ Authorization: `Bearer ${t}` }, JSON_HEADERS) });

function login() {
  return http.post(`${BASE}/api/v1/auth/demo-login`, null, { headers: JSON_HEADERS }).json('data.accessToken');
}

function prepareUserWithPassport() {
  const token = login();
  http.post(`${BASE}/api/v1/users/me/financial-profile`, JSON.stringify({
    ageBand: 'AGE_23_25', occupationType: 'REGULAR_EMPLOYEE', monthlySalary: 2800000,
    livingExpenseBand: 'LIVING_LE_1M', assetBand: 'ASSET_LT_10M', debtBand: 'DEBT_NONE',
    emergencyFundBand: 'EMERGENCY_LT_1M', monthlySavings: 300000, currentInvestment: 100000,
  }), auth(token));
  http.post(`${BASE}/api/v1/users/me/pension-setup`, JSON.stringify({
    accountType: 'PENSION_SAVINGS_FUND', monthlyContribution: 100000,
  }), auth(token));
  const id = http.post(`${BASE}/api/v1/users/me/rehearsals`, null, auth(token)).json('data.rehearsalId');
  for (const [s, o] of [['JOB_CHANGE','KEEP'],['INDEPENDENCE','CUT_EXPENSE_AND_KEEP'],['MARRIAGE','REDUCE_EVENT_COST_AND_KEEP'],['HOME_PURCHASE','DELAY_EVENT'],['CHILDBIRTH','KEEP'],['MARKET_DOWNTURN','KEEP']]) {
    http.post(`${BASE}/api/v1/rehearsals/${id}/answers/${s}`, JSON.stringify({ optionCode: o }), auth(token));
  }
  http.post(`${BASE}/api/v1/rehearsals/${id}/complete`, null, auth(token));
  for (let i = 0; i < 60; i++) {
    sleep(0.5);
    const st = http.get(`${BASE}/api/v1/rehearsals/${id}`, auth(token)).json('data.status.code');
    if (st === 'COMPLETED') return token;
    if (st === 'FAILED') return null;
  }
  return null;
}

export function setup() {
  const tokens = [];
  for (let i = 0; i < SYNC_VUS; i++) {
    const t = prepareUserWithPassport();
    if (t) tokens.push(t);
  }
  console.log(`준비된 사용자 ${tokens.length}/${SYNC_VUS}`);
  return { tokens };
}

export function syncPlan(data) {
  const token = data.tokens[(__VU - 1) % data.tokens.length];
  const t0 = Date.now();
  const res = http.post(`${BASE}/api/v1/users/me/pension-plan`, null, Object.assign({ timeout: '120s' }, auth(token)));
  planMs.add(Date.now() - t0);
  planErrors.add(res.status !== 201);
}

export function browse() {
  if (!globalThis.__t) globalThis.__t = login();
  const t0 = Date.now();
  const res = http.get(`${BASE}/api/v1/users/me`, Object.assign({ timeout: '30s' }, auth(globalThis.__t)));
  readMs.add(Date.now() - t0);
  readErrors.add(res.status !== 200);
  sleep(0.5);
}

function metric(name, tag) {
  const res = http.get(`${BASE}/actuator/metrics/${name}${tag ? `?tag=${tag}` : ''}`, { timeout: '5s' });
  if (res.status !== 200) return null;
  const m = res.json('measurements');
  return m && m.length ? m[0].value : null;
}

export function sample() {
  const b = metric('tomcat.threads.busy');
  const p = metric('hikaricp.connections.pending', 'pool:HikariPool-1');
  if (b !== null) tomcatBusy.add(b);
  if (p !== null) hikariPending.add(p);
  sleep(1);
}

export function handleSummary(data) {
  const v = (n) => (data.metrics[n] ? data.metrics[n].values : {});
  const f = (x) => (x === undefined || x === null ? '-' : Math.round(x));
  const t = (m) => `avg ${f(m.avg)}  p50 ${f(m['p(50)'])}  p95 ${f(m['p(95)'])}  max ${f(m.max)}`;
  const out = {
    config: { SYNC_VUS, BROWSE_VUS, DURATION, PLAN_DELAY: __ENV.PLAN_DELAY || 'n/a' },
    plan_sync_ms: v('plan_sync_ms'), plan_sync_errors: v('plan_sync_errors'),
    read_users_me_ms: v('read_users_me_ms'), read_users_me_errors: v('read_users_me_errors'),
    tomcat_threads_busy: v('tomcat_threads_busy'), hikari_pending: v('hikari_pending'),
  };
  const text = [
    '',
    `동기 연금계획 ${SYNC_VUS} VU 동시, 조회 ${BROWSE_VUS} VU, 계획 AI 지연 ${out.config.PLAN_DELAY}s`,
    `연금계획 동기 (ms)   ${t(out.plan_sync_ms)}   오류율 ${((out.plan_sync_errors.rate || 0) * 100).toFixed(1)}%`,
    `일반 조회 (ms)       ${t(out.read_users_me_ms)}   오류율 ${((out.read_users_me_errors.rate || 0) * 100).toFixed(1)}%`,
    `Tomcat busy 스레드   max ${f(out.tomcat_threads_busy.max)}   Hikari 대기 max ${f(out.hikari_pending.max)}`,
    '',
  ].join('\n');
  return { [`tools/load/results/sync-${SYNC_VUS}vu-delay${out.config.PLAN_DELAY || 'x'}.json`]: JSON.stringify(out, null, 2), stdout: text };
}
