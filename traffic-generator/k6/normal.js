// 평시 시나리오: 작품·회차 전반에 고르게 분포. API별 비율은 요구사항의 하루 요청 수를 따른다.
// 실행: run.sh normal  (환경 변수 BASE_RPS, DURATION)
import { rate } from './lib/mix.js';
import * as api from './lib/api.js';

const DURATION = __ENV.DURATION || '5m';

const scenario = (fn, api_) => ({
  executor: 'constant-arrival-rate',
  exec: fn,
  rate: rate(api_),
  timeUnit: '1s',
  duration: DURATION,
  preAllocatedVUs: Math.max(5, rate(api_) * 2),
  maxVUs: Math.max(50, rate(api_) * 20),
});

export const options = {
  scenarios: {
    list: scenario('list', 'list'),
    detail: scenario('detail', 'detail'),
    view: scenario('view', 'view'),
    purchase: scenario('purchase', 'purchase'),
    charge: scenario('charge', 'charge'),
    subscribe: scenario('subscribe', 'subscribe'),
  },
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'],
  thresholds: api.perApiThresholds,
};

export const list = () => api.listByWeekday();
export const detail = () => api.webtoonDetail(api.pick(api.targets.opened), false);
export const view = () => api.viewEpisode(api.pick(api.targets.opened), false);
export const purchase = () => api.purchase(api.pick(api.targets.paid), 1);
export const charge = () => api.charge();
export const subscribe = () => api.subscribe();
