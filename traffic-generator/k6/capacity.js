// 용량 시나리오: 전체 요청량을 단계적으로 올리며 "목표 응답 시간을 지키는 최대 처리량"을 찾는다.
// API 비율은 평시와 같다 (요구사항의 하루 요청 수). 단계마다 1분씩 유지하고, p95가 2초를 넘는 상태가 이어지면 스스로 멈춘다.
// 실행: run.sh capacity  (환경 변수 STEPS="10,20,40,..." 로 단계를 바꿀 수 있다)
import { DAILY } from './lib/mix.js';
import * as api from './lib/api.js';

const STEPS = (__ENV.STEPS || '10,20,30,40,60,80,100,130,160,200').split(',').filter(Boolean).map(Number);
const HOLD = __ENV.HOLD || '1m';

const stages = [];
for (const rps of STEPS) {
  stages.push({ target: rps, duration: '10s' }); // 다음 단계로 오르기
  stages.push({ target: rps, duration: HOLD }); // 유지하며 관찰
}

export const options = {
  scenarios: {
    capacity: {
      executor: 'ramping-arrival-rate',
      exec: 'mixed',
      startRate: STEPS[0],
      timeUnit: '1s',
      preAllocatedVUs: 50,
      // 가상 사용자 상한 (k6 메모리 보호). 장비 메모리에 맞춰 MAX_VUS로 바꾼다
      maxVUs: Number(__ENV.MAX_VUS || Math.max(200, STEPS[STEPS.length - 1] * 10)),
      stages,
    },
  },
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'],
  thresholds: {
    ...api.perApiThresholds,
    // 완전히 무너진 상태(p95 2초 초과)가 1분 이어지면 더 올려도 의미가 없으므로 멈춘다
    http_req_duration: [{ threshold: 'p(95)<2000', abortOnFail: true, delayAbortEval: '1m' }],
  },
};

// 요청마다 하루 요청 수 비율로 API를 하나 고른다
const entries = Object.entries(DAILY);
const total = entries.reduce((a, [, v]) => a + v, 0);
const pickApi = () => {
  let r = Math.random() * total;
  for (const [name, w] of entries) {
    if ((r -= w) < 0) return name;
  }
  return entries[0][0];
};

export function mixed() {
  switch (pickApi()) {
    case 'list':
      return api.listByWeekday();
    case 'detail':
      return api.webtoonDetail(api.pick(api.targets.opened), false);
    case 'view':
      return api.viewEpisode(api.pick(api.targets.opened), false);
    case 'purchase':
      return api.purchase(api.pick(api.targets.paid), 1);
    case 'charge':
      return api.charge();
    default:
      return api.subscribe();
  }
}
