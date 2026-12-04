// API 호출 모음. 요청마다 name 태그를 붙여 API별 p95·처리량·에러율을 나눠 본다.
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { SharedArray } from 'k6/data';
import exec from 'k6/execution';

export const BASE_URL = __ENV.BASE_URL || 'http://app:8080';

// API마다 업무상 정상인 응답을 따로 정한다. 목록·상세는 200만, 회차 보기는 403(유료 미구매)·404(공개 전)도,
// 구매는 404(공개 전)·409(잔액 부족)도 정상이다. 그 밖의 응답은 실패로 센다
const OK_200 = http.expectedStatuses(200);
const OK_VIEW = http.expectedStatuses(200, 403, 404);
const OK_PURCHASE = http.expectedStatuses(200, 404, 409);

// API 이름 태그. 요약 파일에 API별 통계가 남도록 임계값을 건다 (판정용이 아니라 집계용)
export const API_NAMES = [
  'GET /webtoons',
  'GET /webtoons/{id}',
  'GET /episodes/{no}',
  'POST /subscriptions',
  'DELETE /subscriptions',
  'POST /cookies/charges',
  'POST /purchases',
];
export const perApiThresholds = Object.fromEntries(
  API_NAMES.map((n) => [`http_req_duration{name:${n}}`, ['max>=0']]),
);

// 요청 분포 확인용 (상위 20개 새 회차에 간 요청 / 전체 조회 요청)
export const topNewRequests = new Counter('top_new_requests');
export const readRequests = new Counter('read_requests');

export const targets = new SharedArray('targets', () => [JSON.parse(open(__ENV.TARGETS || '../targets.json'))])[0];

const pick = (arr) => arr[Math.floor(Math.random() * arr.length)];
const randomReader = () => {
  const [lo, hi] = targets.readerIdRange;
  return lo + Math.floor(Math.random() * (hi - lo + 1));
};
// 요청 시간 초과 10초: 무너진 서버를 끝없이 기다리며 가상 사용자가 쌓이지 않게 한다
const TIMEOUT = __ENV.HTTP_TIMEOUT || '10s';
const headers = (userId) => ({ headers: { 'X-User-Id': String(userId) }, timeout: TIMEOUT });

// 정상 응답 범위: 403(유료 미구매), 409(잔액 부족)는 업무상 정상 응답이라 실패로 세지 않는다
const ok = (res, allowed) => check(res, { 'status ok': (r) => allowed.includes(r.status) });

export function listByWeekday() {
  const res = http.get(`${BASE_URL}/api/v1/webtoons?weekday=${pick(targets.weekdays)}`, {
    ...headers(randomReader()),
    responseCallback: OK_200,
    tags: { name: 'GET /webtoons' },
  });
  readRequests.add(1);
  ok(res, [200]);
}

export function webtoonDetail(ep, onTop) {
  const res = http.get(`${BASE_URL}/api/v1/webtoons/${ep.webtoonId}?page=1&size=20`, {
    ...headers(randomReader()),
    responseCallback: OK_200,
    tags: { name: 'GET /webtoons/{id}' },
  });
  readRequests.add(1);
  if (onTop) topNewRequests.add(1);
  ok(res, [200]);
}

export function viewEpisode(ep, onTop) {
  const res = http.get(`${BASE_URL}/api/v1/webtoons/${ep.webtoonId}/episodes/${ep.episodeNo}`, {
    ...headers(randomReader()),
    responseCallback: OK_VIEW,
    tags: { name: 'GET /episodes/{no}' },
  });
  readRequests.add(1);
  if (onTop) topNewRequests.add(1);
  // 공개 직전·유료 구간이면 404·403도 정상
  ok(res, [200, 403, 404]);
}

export function subscribe() {
  const ep = pick(targets.opened);
  const method = Math.random() < 0.7 ? 'POST' : 'DELETE';
  const res = http.request(method, `${BASE_URL}/api/v1/webtoons/${ep.webtoonId}/subscriptions`, null, {
    ...headers(randomReader()),
    responseCallback: OK_200,
    tags: { name: `${method} /subscriptions` },
  });
  ok(res, [200]);
}

export function charge() {
  const res = http.post(
    `${BASE_URL}/api/v1/users/me/cookies/charges`,
    JSON.stringify({ amount: 10 }),
    {
      headers: {
        'X-User-Id': String(pick(targets.buyers)),
        'Content-Type': 'application/json',
        'Idempotency-Key': crypto.randomUUID(),
      },
      timeout: TIMEOUT,
      responseCallback: OK_200,
      tags: { name: 'POST /cookies/charges' },
    },
  );
  ok(res, [200]);
}

// 같은 독자의 연속 클릭: 같은 구매를 짧은 간격으로 clicks번 보낸다
export function purchase(ep, clicks = 1) {
  const userId = pick(targets.buyers);
  for (let i = 0; i < clicks; i++) {
    const res = http.post(`${BASE_URL}/api/v1/webtoons/${ep.webtoonId}/episodes/${ep.episodeNo}/purchases`, null, {
      ...headers(userId),
      responseCallback: OK_PURCHASE,
      tags: { name: 'POST /purchases' },
    });
    ok(res, [200, 404, 409]);
  }
}

export { pick, exec };
