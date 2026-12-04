// 23시 공개 몰림 시나리오.
// 공개 전에는 평시 비율로 돌다가, 상위 20개 작품의 새 회차가 공개되는 순간부터 10분 동안
// 회차 목록·뷰어가 평시의 약 15배로 늘고 그중 약 60%가 그 새 회차에 몰린다. 유료 새 회차 구매도 15배로 몰린다.
// 요일별 목록은 평시 그대로 둔다 (요구사항이 15배로 지정한 것은 회차 목록·뷰어).
// 같은 독자의 연속 클릭은 넣지 않는다. 한 번만 차감되는지는 동시성 테스트가 검증하고, 여기서는 처리량만 본다
// 실행: run.sh release  (seed/adjust_open_time.sh 로 공개 시각을 "지금 + N분"으로 맞추고 targets.sh 를 다시 돌린 뒤)
import { rate, BURST_FACTOR, TOP_SHARE } from './lib/mix.js';
import * as api from './lib/api.js';

// 시나리오별 가상 사용자 상한 (k6 메모리 보호). 장비 메모리에 맞춰 MAX_VUS로 바꾼다
const VU_CAP = Number(__ENV.MAX_VUS || 250);
const BURST_MINUTES = Number(__ENV.BURST_MINUTES || 10);
const AFTER_MINUTES = Number(__ENV.AFTER_MINUTES || 2);

// 새 회차 공개 시각 (adjust_open_time.sh가 모두 같은 시각으로 맞춘다)
const OPEN_AT = Date.parse(api.targets.topNew[0].openAt);
const preSeconds = Math.max(10, Math.round((OPEN_AT - Date.now()) / 1000));

const inBurst = () => {
  const now = Date.now();
  return now >= OPEN_AT && now < OPEN_AT + BURST_MINUTES * 60 * 1000;
};

const maxVUs = (api_, factor) => Math.max(10, Math.min(VU_CAP, rate(api_) * factor * 2));

// 공개 순간 몰리는 API는 배율을 곱한 단계로, 나머지는 평시 그대로
const ramp = (fn, api_, factor) => ({
  executor: 'ramping-arrival-rate',
  exec: fn,
  startRate: rate(api_),
  timeUnit: '1s',
  // 가상 사용자 상한: 서버가 무너져 응답이 늦어지면 k6가 사용자를 끝없이 늘려 메모리가 바닥난다.
  // 상한을 넘는 요청은 보내지 못한 요청(dropped)으로 세고, 그 수 자체를 "감당 못 한 양"으로 기록한다
  preAllocatedVUs: Math.min(maxVUs(api_, factor), Math.max(5, Math.ceil(rate(api_) * factor * 0.5))),
  maxVUs: maxVUs(api_, factor),
  stages: [
    { target: rate(api_), duration: `${preSeconds}s` },
    { target: rate(api_) * factor, duration: '5s' },
    { target: rate(api_) * factor, duration: `${BURST_MINUTES * 60 - 5}s` },
    { target: rate(api_), duration: '30s' },
    { target: rate(api_), duration: `${AFTER_MINUTES * 60}s` },
  ],
});

export const options = {
  scenarios: {
    list: ramp('list', 'list', 1),
    detail: ramp('detail', 'detail', BURST_FACTOR),
    view: ramp('view', 'view', BURST_FACTOR),
    purchase: ramp('purchase', 'purchase', BURST_FACTOR),
    charge: ramp('charge', 'charge', 1),
    subscribe: ramp('subscribe', 'subscribe', 1),
  },
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'],
  thresholds: api.perApiThresholds,
};

// 몰림 구간에는 TOP_SHARE 비율로 상위 20개 새 회차를, 나머지는 공개된 회차 전반을 고른다
const target = () => {
  if (inBurst() && Math.random() < TOP_SHARE) {
    return [api.pick(api.targets.topNew), true];
  }
  return [api.pick(api.targets.opened), false];
};

export const list = () => api.listByWeekday();
export const detail = () => {
  const [ep, onTop] = target();
  api.webtoonDetail(ep, onTop);
};
export const view = () => {
  const [ep, onTop] = target();
  api.viewEpisode(ep, onTop);
};
// 몰림 구간에는 유료 새 회차 구매 (요청 한 번)
export const purchase = () => {
  if (inBurst()) {
    const paidNew = api.targets.topNew.filter((e) => e.price > 0);
    api.purchase(api.pick(paidNew.length ? paidNew : api.targets.paid), 1);
  } else {
    api.purchase(api.pick(api.targets.paid), 1);
  }
};
export const charge = () => api.charge();
export const subscribe = () => api.subscribe();
