#!/usr/bin/env bash
# 생성한 CSV를 MySQL 컨테이너에 LOAD DATA INFILE로 적재하고, 끝나면 verify.sql로 검증한다.
#
# 사용: CONTAINER=nwebtoon-mysql-1 DB=nwebtoon ROOT_PW=... ./load.sh [데이터 폴더] [--yes]
#   - 마이그레이션 기준선(V1)으로 시드 테이블을 새로 만든다 (기존 테이블과 flyway_schema_history는 지운다, --yes가 없으면 확인을 묻는다)
#   - 데이터 폴더 기본값은 저장소 밖 $SEED_HOME/data (SEED_HOME 기본값: 저장소와 나란한 nwebtoon-seed)
#   - 적재 속도를 위해 외래 키 검사를 끈 채로 적재하고, 적재 뒤 verify.sql로 확인한다
#   - 검증에서 하나라도 어긋나면 어긋난 항목을 출력하고 0이 아닌 값으로 끝난다 (성공 메시지는 출력하지 않는다)
#   - 적재 직후에는 기본 구조(외래 키 2개)만 있다. 앱을 한 번 실행하면 마이그레이션 V2가 나머지 10개를 추가한다
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"
# 생성 결과물(CSV, 스냅샷)은 저장소 밖에 둔다
SEED_HOME="${SEED_HOME:-$(cd "$REPO_DIR/.." && pwd)/nwebtoon-seed}"
DATA_DIR="${1:-$SEED_HOME/data}"
V1_SQL="$REPO_DIR/src/main/resources/db/migration/V1__baseline.sql"
CONTAINER="${CONTAINER:?CONTAINER is required}"
DB="${DB:?DB is required}"
ROOT_PW="${ROOT_PW:?ROOT_PW is required}"
YES="${2:-}"

mysql_exec() { docker exec -i -e MYSQL_PWD="$ROOT_PW" "$CONTAINER" mysql -uroot --default-character-set=utf8mb4 "$DB" "$@"; }

echo "target: container=$CONTAINER db=$DB data=$DATA_DIR"
if [ "$YES" != "--yes" ]; then
  read -r -p "시드 테이블의 모든 행이 삭제된다. 계속할까? [y/N] " ans
  [ "$ans" = "y" ] || { echo "aborted"; exit 1; }
fi

TABLES="users webtoons episodes episode_images subscriptions notifications episode_passes cookie_wallets cookie_histories"
declare -A COLS=(
  [users]="id, name, role, created_at"
  [webtoons]="id, author_id, title, description, weekday, thumbnail_url, thumbnail_width, thumbnail_height, created_at"
  [episodes]="id, webtoon_id, episode_no, title, thumbnail_url, thumbnail_width, thumbnail_height, open_at, free_at, price, notified_at, created_at, updated_at"
  [episode_images]="id, episode_id, seq, url, width, height"
  [subscriptions]="id, user_id, webtoon_id, created_at"
  [notifications]="id, user_id, episode_id, type, created_at"
  [episode_passes]="id, user_id, episode_id, purchased_at"
  [cookie_wallets]="user_id, balance, updated_at"
  [cookie_histories]="id, user_id, type, amount, episode_id, idempotency_key, created_at"
)

# 파일 복사를 표마다 동시에 진행
docker exec "$CONTAINER" mkdir -p /var/lib/mysql-files/seed
for t in $TABLES; do
  docker cp "$DATA_DIR/$t.csv" "$CONTAINER:/var/lib/mysql-files/seed/$t.csv" &
done
wait

# 기본 구조를 마이그레이션 기준선(V1)으로 새로 만든다. 마이그레이션 이력 표도 지워 앱이 처음부터 기준선을 잡게 한다.
mysql_exec -e "SET FOREIGN_KEY_CHECKS=0; DROP TABLE IF EXISTS flyway_schema_history, $(echo $TABLES | tr ' ' ',');"
mysql_exec < "$V1_SQL"

# 외래 키 검사는 각 적재 세션 안에서 끄고 표마다 동시에 적재한다 (검사는 적재 뒤 verify.sql이 대신한다)
load() { # table
  local t="$1" s=$(date +%s)
  mysql_exec -e "SET FOREIGN_KEY_CHECKS=0; SET UNIQUE_CHECKS=0;
    LOAD DATA INFILE '/var/lib/mysql-files/seed/$t.csv' INTO TABLE $t
    CHARACTER SET utf8mb4 FIELDS TERMINATED BY ',' LINES TERMINATED BY '\n' (${COLS[$t]});"
  echo "  $t loaded in $(( $(date +%s) - s ))s"
}
pids=()
for t in $TABLES; do load "$t" & pids+=($!); done
fail=0
for p in "${pids[@]}"; do wait "$p" || fail=1; done
[ "$fail" = 0 ] || { echo "LOAD FAILED"; exit 1; }

mysql_exec -e "ANALYZE TABLE users, webtoons, episodes, episode_images, subscriptions, notifications, episode_passes, cookie_wallets, cookie_histories;" >/dev/null

# 검증: 기본 구조만 있는 상태이므로 외래 키는 2개가 기대값이다
out="$( { echo "SET @fk_expected = 2;"; cat "$SCRIPT_DIR/verify.sql"; } | mysql_exec -B 2>&1 )" || { echo "$out"; echo "VERIFY FAILED (could not run verify.sql)"; exit 1; }
echo "$out"
bad="$(echo "$out" | awk -F'\t' '$1 ~ /^violations:/ && $2 != "0"')"
if [ -n "$bad" ]; then
  echo; echo "VERIFY FAILED:"; echo "$bad"
  exit 1
fi
echo "done. verify passed."
