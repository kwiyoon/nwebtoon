#!/usr/bin/env bash
# 측정 대상(작품·회차·독자)을 DB에서 뽑아 k6 입력 파일(targets.json)을 만든다.
# 반드시 스냅샷 복원과 공개 시각 조정(seed/adjust_open_time.sh) "뒤에" 실행한다. 공개 시각이 바뀌면 새 회차·유료 회차가 달라지기 때문이다.
#
# 사용: CONTAINER=nwebtoon-mysql-1 DB=nwebtoon ROOT_PW=... ./targets.sh [출력 파일]
set -euo pipefail

OUT="${1:-$(cd "$(dirname "$0")" && pwd)/targets.json}"
CONTAINER="${CONTAINER:?CONTAINER is required}"
DB="${DB:?DB is required}"
ROOT_PW="${ROOT_PW:?ROOT_PW is required}"

q() { docker exec -i -e MYSQL_PWD="$ROOT_PW" "$CONTAINER" mysql -uroot -N -B "$DB" -e "$1"; }

# 관심 등록자 수 상위 20개 작품과, 그 작품의 "곧 공개될 새 회차"(알림 발송 전, 가장 가까운 공개 시각)
TOP_NEW="$(q "
  SELECT CONCAT('{\"webtoonId\":', t.webtoon_id, ',\"episodeNo\":', e.episode_no, ',\"openAt\":\"', DATE_FORMAT(e.open_at, '%Y-%m-%dT%H:%i:%s+09:00'), '\",\"price\":', e.price, '}')
  FROM (SELECT webtoon_id FROM subscriptions GROUP BY webtoon_id ORDER BY COUNT(*) DESC LIMIT 20) t
  JOIN episodes e ON e.id = (
    SELECT e2.id FROM episodes e2 WHERE e2.webtoon_id = t.webtoon_id AND e2.notified_at IS NULL
    ORDER BY e2.open_at LIMIT 1)")"

# 평시 조회용: 이미 공개된 회차를 고르게 2,000개
OPENED="$(q "
  SELECT CONCAT('{\"webtoonId\":', webtoon_id, ',\"episodeNo\":', episode_no, '}')
  FROM episodes WHERE open_at <= NOW() ORDER BY RAND(20261203) LIMIT 2000")"

# 구매용: 지금 유료 구간인 회차 (공개됨, 무료 전환 전, 가격 > 0)
PAID="$(q "
  SELECT CONCAT('{\"webtoonId\":', webtoon_id, ',\"episodeNo\":', episode_no, ',\"price\":', price, '}')
  FROM episodes WHERE open_at <= NOW() AND free_at > NOW() AND price > 0 ORDER BY RAND(20261203) LIMIT 2000")"

# 한 작품 몰림(hot)용: 관심 등록자 수 1위 작품의 공개된 무료 회차 (유료 구간은 열람권 없는 독자에게 403이라 조회수가 쌓이지 않는다)
HOT="$(q "
  SELECT CONCAT('{\"webtoonId\":', e.webtoon_id, ',\"episodeNo\":', e.episode_no, '}')
  FROM episodes e
  WHERE e.webtoon_id = (SELECT id FROM webtoons ORDER BY subscriber_count DESC, id LIMIT 1)
    AND e.open_at <= NOW() AND (e.price = 0 OR e.free_at <= NOW())")"

# 구매·충전용 독자: 잔액이 넉넉한 독자 5,000명 (같은 독자 연속 클릭 재현에 쓴다)
BUYERS="$(q "SELECT user_id FROM cookie_wallets WHERE balance >= 10 AND user_id > 1000 ORDER BY RAND(20261203) LIMIT 5000" | paste -sd, -)"

{
  echo "{"
  echo "  \"generatedAt\": \"$(date '+%Y-%m-%dT%H:%M:%S%z')\","
  echo "  \"topNew\": [$(echo "$TOP_NEW" | paste -sd, -)],"
  echo "  \"opened\": [$(echo "$OPENED" | paste -sd, -)],"
  echo "  \"paid\": [$(echo "$PAID" | paste -sd, -)],"
  echo "  \"hot\": [$(echo "$HOT" | paste -sd, -)],"
  echo "  \"buyers\": [$BUYERS],"
  echo "  \"readerIdRange\": [1001, 1000000],"
  echo "  \"weekdays\": [\"MON\",\"TUE\",\"WED\",\"THU\",\"FRI\",\"SAT\",\"SUN\"]"
  echo "}"
} > "$OUT"

python3 - "$OUT" <<'PY'
import json, sys
t = json.load(open(sys.argv[1]))
print(f"targets: topNew={len(t['topNew'])} opened={len(t['opened'])} paid={len(t['paid'])} hot={len(t['hot'])} buyers={len(t['buyers'])}")
if len(t["topNew"]) < 20:
    sys.exit("상위 20개 작품의 새 회차가 20개보다 적다. 공개 시각 조정(adjust_open_time.sh)을 먼저 실행했는지 확인")
if not t["paid"] or not t["buyers"]:
    sys.exit("유료 회차 또는 구매 독자가 없다")
PY
