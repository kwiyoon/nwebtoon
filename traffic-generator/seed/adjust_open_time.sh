#!/usr/bin/env bash
# 미공개 회차(알림 발송 시각이 비어 있는 회차)의 공개 시각을 "지금 + N분"으로 옮긴다.
# 무료 전환 시각도 같은 간격으로 옮겨 유료 기간은 그대로 유지한다.
#
# 사용: CONTAINER=... DB=... ROOT_PW=... ./adjust_open_time.sh <분>
set -euo pipefail
MIN="${1:?분 단위 숫자가 필요하다 (예: 5)}"
CONTAINER="${CONTAINER:?}"; DB="${DB:?}"; ROOT_PW="${ROOT_PW:?}"

docker exec -i -e MYSQL_PWD="$ROOT_PW" "$CONTAINER" mysql -uroot "$DB" -e "
SET @t = NOW() + INTERVAL $MIN MINUTE;
-- free_at을 먼저 계산해야 예전 open_at 값을 쓴다
UPDATE episodes
   SET free_at = TIMESTAMPADD(SECOND, TIMESTAMPDIFF(SECOND, open_at, free_at), @t),
       open_at = @t, updated_at = NOW()
 WHERE notified_at IS NULL;
SELECT ROW_COUNT() AS adjusted_episodes, @t AS open_at;"
