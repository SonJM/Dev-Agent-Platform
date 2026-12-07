#!/usr/bin/env bash
# TC-042(SqliteWriteSerializationTest)를 Linux 컨테이너(podman)에서 돌린다.
# 사용: tools/sqlite-linux-test.sh [결과 tsv 경로]   (기본 build/tc042-linux-results.tsv)
# 이미지는 SQLITE_TEST_IMAGE 로 바꿀 수 있다(기본 eclipse-temurin:17-jdk — 빌드 toolchain 이 17).
set -u
export MSYS_NO_PATHCONV=1
IMAGE=${SQLITE_TEST_IMAGE:-docker.io/library/eclipse-temurin:17-jdk}
ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
winp() { (cd "$1" && { pwd -W 2>/dev/null || pwd; }); }
OUT=${1:-$ROOT/build/tc042-linux-results.tsv}
W=$ROOT/build/sqlite-linux
NAME=forgestead-sqlite-linux-test

command -v podman >/dev/null || { echo "SKIP: podman 없음"; exit 2; }
rm -rf "$W"; mkdir -p "$W/stage"
for f in gradle gradlew build.gradle settings.gradle src; do cp -r "$ROOT/$f" "$W/stage/"; done
rm -f "$W/stage/gradlew.bat"
sed -i 's/$//' "$W/stage/gradlew"   # Windows 체크아웃의 CRLF 제거
mkdir -p "$(dirname "$OUT")"

podman rm -f "$NAME" >/dev/null 2>&1
podman volume create forgestead-spike-gradle >/dev/null 2>&1
podman create --name "$NAME" --entrypoint sh -v forgestead-spike-gradle:/root/.gradle -w /src "$IMAGE" \
  -c 'sh gradlew test --tests "*SqliteWriteSerializationTest" --no-daemon -q; echo EXIT=$?; cat /etc/os-release | head -1' >/dev/null || exit 1
podman cp "$(winp "$W/stage")/." "$NAME:/src" || exit 1
podman start -a "$NAME" > "$W/run.log" 2>&1
rc=$?
podman cp "$NAME:/src/build/tc042-results.tsv" "$(winp "$W")/tc042.tsv" >/dev/null 2>&1
podman rm -f "$NAME" >/dev/null 2>&1
tail -15 "$W/run.log"
[ -f "$W/tc042.tsv" ] && awk -F'	' 'BEGIN{OFS=FS}{$1="Linux";print}' "$W/tc042.tsv" > "$OUT" && echo "RESULT: $OUT"
exit $rc
