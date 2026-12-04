# 트래픽 생성 도구

부하 테스트용 시드 데이터와 부하 발생기(k6). 스크립트만 저장소에 두고, 생성 데이터·스냅샷·측정 원본은 저장소 밖에 둔다.

| 폴더 | 내용 |
|------|------|
| `seed/` | 시드 생성·적재·검증·공개 시각 조정·스냅샷 (사용법은 `seed/README.md`) |
| `k6/` | 부하 시나리오 (평시, 23시 공개 몰림), 대상 추출, 실행·요약 스크립트 |

## 시나리오

| 시나리오 | 내용 |
|----------|------|
| `normal` | 평시. 작품·회차 전반에 고르게. API별 비율은 하루 요청 수(요일별 목록 15, 회차 목록 20, 회차 보기 30, 구매 1, 충전 0.1, 관심 등록·취소 0.3 · 단위 백만 건)를 따른다 |
| `release` | 23시 공개 몰림. 공개 전엔 평시, 공개 순간부터 10분간 회차 목록·뷰어·구매가 평시의 15배, 그중 약 60%가 상위 20개 작품의 새 회차. 구매는 같은 독자의 1~3번 연속 클릭을 섞는다 |
| `capacity` | 용량. 전체 요청량을 초당 10건부터 1분마다 올리며 목표 응답 시간을 지키는 최대 처리량을 찾는다. p95가 2초를 넘는 상태가 1분 이어지면 멈춘다 |

- `BASE_RPS`(기본 15)는 평시 전체 초당 요청 수로, 실서비스 평균(약 770)의 1/50이다. 서버 한 대(앱 CPU 2·1GB, DB CPU 2·2GB) 기준 한계가 초당 80~100건이라, 평시는 여유 있게 버티고 23시 최고점(약 230건)은 한계를 넘는 크기로 골랐다.
- 403(유료 미구매), 404(공개 전), 409(잔액 부족)는 업무상 정상 응답이라 실패로 세지 않는다.

## 측정 순서

```bash
# 0. 환경 변수
set -a; source .env; set +a
export CONTAINER=nwebtoon-mysql-1 DB=$MYSQL_DATABASE ROOT_PW=$MYSQL_ROOT_PASSWORD

# 1. 시드 스냅샷 복원 (측정마다 같은 초기 상태에서 시작)
CONTAINER=$CONTAINER traffic-generator/seed/snapshot.sh restore seed

# 2. 앱과 모니터링 기동
docker compose up -d --build app
docker compose --profile monitoring up -d        # Grafana http://localhost:3000

# 3. (release만) 새 회차 공개 시각을 "지금 + N분"으로
traffic-generator/seed/adjust_open_time.sh 3

# 4. 대상 추출: 반드시 복원·공개 시각 조정 뒤에 (새 회차·유료 회차가 그때 정해진다)
traffic-generator/k6/targets.sh

# 5. 실행 (RESULT_DIR에 <날짜-시각>-<시나리오>/ 로 요약 JSON·로그가 남는다)
RESULT_DIR=<결과 폴더> traffic-generator/k6/run.sh capacity
RESULT_DIR=<결과 폴더> DURATION=5m traffic-generator/k6/run.sh normal
RESULT_DIR=<결과 폴더> traffic-generator/k6/run.sh release
```

- `SUMMARY_FILE=<요약표 파일>`을 주면 실행마다 "실행 기록"·"API별 p95" 표에 한 줄씩 덧붙인다.
- 결과 줄의 "상위 20 새 회차 비중"으로 몰림 분포(목표 약 60%)를 확인한다.
- 지표는 Prometheus로 보내지고(k6 원격 쓰기), Grafana 대시보드에서 앱·MySQL 지표와 함께 본다.
