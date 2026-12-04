// 요구사항의 하루 요청 수로 정한 API별 비율 (단위: 백만 건/일). 합계 66.4
// 요일별 목록 15, 회차 목록(작품 상세) 20, 회차 보기 30, 쿠키 구매 1, 쿠키 충전 0.1, 관심 등록·취소 0.3
export const DAILY = { list: 15, detail: 20, view: 30, purchase: 1, charge: 0.1, subscribe: 0.3 };
const TOTAL = Object.values(DAILY).reduce((a, b) => a + b, 0);

// BASE_RPS: 평시 전체 초당 요청 수. 실서비스 평균(약 770)의 1/50인 15가 기본값이다
// (서버 한 대 기준 한계가 초당 80~100건이라, 평시는 여유 있게 버티고 23시 최고점 약 230건은 한계를 넘는 크기)
export const BASE_RPS = Number(__ENV.BASE_RPS || 15);

// API별 평시 초당 요청 수 (최소 1)
export function rate(api) {
  return Math.max(1, Math.round((BASE_RPS * DAILY[api]) / TOTAL));
}

// 공개 직후 몰림: 뷰어·회차 목록이 평시의 약 15배, 요청의 약 60%가 상위 20개 작품의 새 회차
export const BURST_FACTOR = Number(__ENV.BURST_FACTOR || 15);
export const TOP_SHARE = Number(__ENV.TOP_SHARE || 0.6);
