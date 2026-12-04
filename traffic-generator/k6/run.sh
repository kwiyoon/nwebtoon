#!/usr/bin/env bash
# k6 시나리오를 도커로 실행한다. 앱과 같은 docker compose 네트워크에서 돌고, 지표는 Prometheus로 보낸다.
# 결과(요약 JSON, 실행 로그, 요약표 한 줄)는 RESULT_DIR/<날짜-시각>-<시나리오>/ 에 남긴다.
#
# 사용: RESULT_DIR=<결과 폴더> [SUMMARY_FILE=<요약표 파일>] [BASE_RPS=80] [DURATION=5m] [WARMUP=30s] ./run.sh normal|release|capacity|hot [메모]
#   - 앱(docker compose up -d app)과 모니터링(docker compose --profile monitoring up -d)이 먼저 떠 있어야 한다
#   - release는 seed/adjust_open_time.sh 와 targets.sh 를 이 순서로 실행한 뒤 돌린다
#   - SUMMARY_FILE을 주면 실행마다 요약표에 한 줄씩 덧붙인다
#   - 측정 전에 WARMUP(기본 30s) 동안 평시 비율로 WARMUP_RPS(기본 300)를 보내 앱을 데운다. 결과에는 남기지 않는다 (0이면 생략)
set -euo pipefail

SCENARIO="${1:?normal, release, capacity, hot 중 하나}"
NOTE="${2:-}"
K6_DIR="$(cd "$(dirname "$0")" && pwd)"
RESULT_DIR="${RESULT_DIR:-$K6_DIR/results}"
NETWORK="${NETWORK:-nwebtoon_default}"
K6_IMAGE="${K6_IMAGE:-grafana/k6:2.4.0}"
STAMP="$(date '+%Y%m%d-%H%M%S')"
RUN_DIR="$RESULT_DIR/$STAMP-$SCENARIO"
mkdir -p "$RUN_DIR"

[ -f "$K6_DIR/targets.json" ] || { echo "targets.json 이 없다. targets.sh 를 먼저 실행"; exit 1; }
cp "$K6_DIR/targets.json" "$RUN_DIR/targets.json"
# 재현용: 실행한 코드 커밋과 주요 설정을 함께 남긴다
{ echo "commit=$(git -C "$K6_DIR" rev-parse --short HEAD 2>/dev/null)"; echo "scenario=$SCENARIO base_rps=${BASE_RPS:-80} duration=${DURATION:-5m} max_vus=${MAX_VUS:-} steps=${STEPS:-} hold=${HOLD:-1m} warmup=${WARMUP:-30s}"; } > "$RUN_DIR/run-info.txt"

# 예열: 복원·기동 직후 앱(JIT)과 DB 버퍼 풀이 차갑다. 측정 첫 구간이 튀지 않게 평시 비율로 먼저 데운다
if [ "${WARMUP:-30s}" != "0" ]; then
  echo "warmup ${WARMUP:-30s} at ${WARMUP_RPS:-300} rps"
  docker run --rm --network "$NETWORK" -v "$K6_DIR":/scripts:ro \
    -e BASE_URL="${BASE_URL:-http://app:8080}" -e TARGETS=/scripts/targets.json \
    -e BASE_RPS="${WARMUP_RPS:-300}" -e DURATION="${WARMUP:-30s}" -e TZ=Asia/Seoul \
    "$K6_IMAGE" run --quiet --no-summary --no-thresholds /scripts/normal.js > /dev/null 2>&1 || true
fi

echo "scenario=$SCENARIO base_rps=${BASE_RPS:-80} duration=${DURATION:-5m} out=$RUN_DIR"
docker run --rm --network "$NETWORK" \
  -v "$K6_DIR":/scripts:ro -v "$RUN_DIR":/out \
  -e BASE_URL="${BASE_URL:-http://app:8080}" -e TARGETS=/scripts/targets.json \
  -e BASE_RPS="${BASE_RPS:-80}" -e DURATION="${DURATION:-5m}" \
  -e BURST_FACTOR="${BURST_FACTOR:-15}" -e TOP_SHARE="${TOP_SHARE:-0.6}" \
  -e BURST_MINUTES="${BURST_MINUTES:-10}" -e AFTER_MINUTES="${AFTER_MINUTES:-2}" \
  -e STEPS="${STEPS:-}" -e HOLD="${HOLD:-1m}" -e MAX_VUS="${MAX_VUS:-}" \
  -e K6_PROMETHEUS_RW_SERVER_URL="${K6_PROMETHEUS_RW_SERVER_URL:-http://prometheus:9090/api/v1/write}" \
  -e K6_PROMETHEUS_RW_TREND_STATS="p(95),p(99),avg" \
  -e TZ=Asia/Seoul \
  "$K6_IMAGE" run -o experimental-prometheus-rw --tag testid="$STAMP-$SCENARIO" \
  --summary-export /out/summary.json "/scripts/$SCENARIO.js" 2>&1 | tee "$RUN_DIR/k6.log" || true
# k6는 임계값을 넘거나 스스로 멈추면 0이 아닌 값으로 끝난다 (용량 시나리오는 정상적으로 멈춘다). 요약은 그대로 남긴다
[ -f "$RUN_DIR/summary.json" ] || { echo "summary.json 이 없다. k6.log 확인"; exit 1; }

python3 "$K6_DIR/summarize.py" "$RUN_DIR" "$SCENARIO" "${BASE_RPS:-80}" "$NOTE" | tee "$RUN_DIR/summary-row.md"
if [ -n "${SUMMARY_FILE:-}" ]; then
  python3 "$K6_DIR/summarize.py" "$RUN_DIR" "$SCENARIO" "${BASE_RPS:-80}" "$NOTE" --append "$SUMMARY_FILE"
fi
