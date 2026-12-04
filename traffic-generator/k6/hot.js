// 한 작품 몰림 시나리오.
// 전체 요청의 80%가 회차 보기이고, 그중 80%(전체의 64%)가 관심 등록자 수 1위 작품의 무료 회차에 몰린다.
// 회차 보기 나머지는 공개된 회차 전반, 나머지 20%는 하루 요청 비율대로 다른 API.
// 조회수 쓰기가 한 행(그날 그 작품)에 몰릴 때 회차 보기 지연과 행 락 대기를 보려는 측정이다.
// 실행: run.sh hot  (환경 변수 HOT_RPS 기본 600, DURATION 기본 3m. 공개 시각은 측정 뒤로 미뤄 알림이 섞이지 않게)
import { DAILY } from './lib/mix.js';
import * as api from './lib/api.js';

const HOT_RPS = Number(__ENV.HOT_RPS || 600);
const DURATION = __ENV.DURATION || '3m';
const VU_CAP = Number(__ENV.MAX_VUS || 300);

const VIEW_SHARE = 0.8;
const HOT_SHARE = 0.8;

// 회차 보기를 뺀 나머지 API의 하루 요청 비율
const OTHERS = Object.entries(DAILY).filter(([name]) => name !== 'view');
const OTHERS_TOTAL = OTHERS.reduce((sum, [, n]) => sum + n, 0);

const constant = (fn, perSecond) => ({
  executor: 'constant-arrival-rate',
  exec: fn,
  rate: Math.max(1, Math.round(perSecond)),
  timeUnit: '1s',
  duration: DURATION,
  preAllocatedVUs: Math.max(2, Math.ceil(perSecond * 0.05)),
  maxVUs: Math.max(10, Math.min(VU_CAP, Math.ceil(perSecond * 2))),
});

const otherRate = (name) =>
  (HOT_RPS * (1 - VIEW_SHARE) * OTHERS.find(([n]) => n === name)[1]) / OTHERS_TOTAL;

export const options = {
  scenarios: {
    hotView: constant('hotView', HOT_RPS * VIEW_SHARE * HOT_SHARE),
    view: constant('view', HOT_RPS * VIEW_SHARE * (1 - HOT_SHARE)),
    list: constant('list', otherRate('list')),
    detail: constant('detail', otherRate('detail')),
    purchase: constant('purchase', otherRate('purchase')),
    charge: constant('charge', otherRate('charge')),
    subscribe: constant('subscribe', otherRate('subscribe')),
  },
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'],
  thresholds: api.perApiThresholds,
};

// 몰린 작품의 무료 회차는 "상위 새 회차" 지표로 함께 센다
export const hotView = () => api.viewEpisode(api.pick(api.targets.hot), true);
export const view = () => api.viewEpisode(api.pick(api.targets.opened), false);
export const list = () => api.listByWeekday();
export const detail = () => api.webtoonDetail(api.pick(api.targets.opened), false);
export const purchase = () => api.purchase(api.pick(api.targets.paid), 1);
export const charge = () => api.charge();
export const subscribe = () => api.subscribe();
