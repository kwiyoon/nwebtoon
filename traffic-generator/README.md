# 트래픽 생성 도구

부하 테스트용 시드 데이터와 부하 발생기(k6). 스크립트만 저장소에 두고, 생성 데이터·스냅샷·측정 원본은 저장소 밖에 둔다.

| 폴더 | 내용 |
|------|------|
| `seed/` | 시드 생성·적재·검증·공개 시각 조정·스냅샷 (사용법은 `seed/README.md`) |
| `k6/` | 부하 시나리오 (평시, 23시 공개 몰림, 용량, 한 작품 몰림), 대상 추출, 실행·요약 스크립트 |

## 시나리오

| 시나리오 | 내용 |
|----------|------|
| `normal` | 평시. 작품·회차 전반에 고르게. API별 비율은 하루 요청 수(요일별 목록 15, 회차 목록 20, 회차 보기 30, 구매 1, 충전 0.1, 관심 등록·취소 0.3 · 단위 백만 건)를 따른다 |
| `release` | 23시 공개 몰림. 공개 전엔 평시, 공개 순간부터 10분간 회차 목록·뷰어·구매가 평시의 15배, 회차 목록·뷰어의 약 60%가 상위 20개 작품의 새 회차. 요일별 목록은 평시 그대로. 같은 독자의 연속 클릭은 넣지 않는다 (한 번만 차감되는지는 동시성 테스트가 검증) |
| `capacity` | 용량. 전체 요청량을 단계(`STEPS`)마다 올리며 목표 응답 시간을 지키는 최대 처리량을 찾는다. p95가 2초를 넘는 상태가 1분 이어지면 멈춘다 |
| `hot` | 한 작품 몰림. 전체(`HOT_RPS`, 기본 600)의 80%가 회차 보기이고 그중 80%가 관심 등록자 수 1위 작품의 무료 회차, 나머지는 하루 요청 비율대로. 조회수 쓰기가 한 행에 몰릴 때 회차 보기 지연과 행 락 대기를 본다 |

- `BASE_RPS`(기본 80)는 평시 전체 초당 요청 수로, 실서비스 평균(약 770)의 1/10이다. 서버 한 대(앱 CPU 2·1GB, DB CPU 2·2GB)에서 잰 한계가 약 700 RPS라, 평시는 여유 있게 버티고 23시 최고점(약 1,050)은 한계의 약 1.5배다.
- 측정마다 먼저 30초(`WARMUP`) 동안 평시 비율로 300 RPS(`WARMUP_RPS`)를 보내 앱과 DB를 데운다. 예열 요청은 결과에 남기지 않는다.
- 가상 사용자(VU) 수는 "초당 요청 수 × 응답 시간"만큼 필요하다. 서버가 느려지면 VU가 끝없이 늘어 k6가 메모리 부족으로 죽으므로 `MAX_VUS`로 상한을 둔다. 상한에 닿아 보내지 못한 요청은 "못 보낸 요청"으로 센다. 넘치는 구간은 p95보다 처리한 요청 수와 못 보낸 요청으로 비교한다.
- API마다 업무상 정상 응답을 따로 정한다. 회차 보기의 403(유료 미구매)·404(공개 전), 구매의 404·409(잔액 부족)는 실패로 세지 않고, 그 밖의 응답은 실패로 센다.
- "못 보낸 요청"(`dropped_iterations`)은 k6가 VU가 모자라 시작하지 못한 반복 수다.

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

# 3. 공개 시각 조정 → 대상 추출 → 실행을 측정마다 연달아 한다 (공개 시각이 지나면 새 회차·유료 회차가 달라진다)
#    capacity·평시: 공개를 측정 뒤로 미뤄 알림이 섞이지 않게
traffic-generator/seed/adjust_open_time.sh 60 && traffic-generator/k6/targets.sh
RESULT_DIR=<결과 폴더> traffic-generator/k6/run.sh capacity
#    23시 몰림: 매번 1번(복원)부터 다시, 공개 1분 전에 시작
traffic-generator/seed/adjust_open_time.sh 1 && traffic-generator/k6/targets.sh && RESULT_DIR=<결과 폴더> traffic-generator/k6/run.sh release
```

- `SUMMARY_FILE=<요약표 파일>`을 주면 실행마다 "실행 기록"·"API별 p95" 표에 한 줄씩 덧붙인다.
- 결과 줄의 "상위 20 새 회차 비중"으로 몰림 분포(목표 약 60%)를 확인한다.
- 지표는 Prometheus로 보내지고(k6 원격 쓰기), Grafana 대시보드에서 앱·MySQL 지표와 함께 본다.
