#!/usr/bin/env bash
# 데이터를 적재한 MySQL 컨테이너의 데이터 볼륨을 tar.gz로 저장하거나 복원한다.
# 작업하는 동안 컨테이너를 멈추고, 끝나면 다시 켠다.
#
# 사용: CONTAINER=nwebtoon-mysql-1 ./snapshot.sh save    [이름]   # -> $SEED_HOME/snapshot/<이름>.tar.gz
#       CONTAINER=nwebtoon-mysql-1 ./snapshot.sh restore [이름]   # 현재 데이터를 덮어씀
set -euo pipefail

CONTAINER="${CONTAINER:?CONTAINER is required}"
ACTION="${1:?save or restore}"
NAME="${2:-seed}"
# 스냅샷은 저장소 밖 $SEED_HOME/snapshot (SEED_HOME 기본값: 저장소와 나란한 nwebtoon-seed)
SEED_HOME="${SEED_HOME:-$(cd "$(dirname "$0")/../../.." && pwd)/nwebtoon-seed}"
mkdir -p "$SEED_HOME/snapshot"
SNAP_DIR="$(cd "$SEED_HOME/snapshot" && pwd)"
IMAGE="$(docker inspect "$CONTAINER" --format '{{.Config.Image}}')"
VOLUME="$(docker inspect "$CONTAINER" --format '{{range .Mounts}}{{if eq .Destination "/var/lib/mysql"}}{{.Name}}{{end}}{{end}}')"
[ -n "$VOLUME" ] || { echo "no data volume found on $CONTAINER"; exit 1; }

tar_run() { docker run --rm --entrypoint tar -v "$VOLUME":/data -v "$SNAP_DIR":/snap "$IMAGE" "$@"; }

docker stop "$CONTAINER" >/dev/null
trap 'docker start "$CONTAINER" >/dev/null' EXIT

case "$ACTION" in
  save)
    tar_run czf "/snap/$NAME.tar.gz" -C /data .
    ls -lh "$SNAP_DIR/$NAME.tar.gz" ;;
  restore)
    [ -f "$SNAP_DIR/$NAME.tar.gz" ] || { echo "snapshot not found: $NAME"; exit 1; }
    docker run --rm --entrypoint sh -v "$VOLUME":/data "$IMAGE" -c 'rm -rf /data/* /data/.[!.]* 2>/dev/null; true'
    tar_run xzf "/snap/$NAME.tar.gz" -C /data
    echo "restored $NAME" ;;
  *) echo "usage: $0 save|restore [name]"; exit 1 ;;
esac
