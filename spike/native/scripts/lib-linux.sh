#!/usr/bin/env bash
# source 해서 쓴다. Linux x86_64 시험(podman 컨테이너): linux_run native|jlink
# 빌더: GraalVM CE 25 이미지, 실행: debian-slim(glibc). 이미지·산출물은 spike/native/build/ 아래(git 제외).

BUILDER_IMAGE=${SPIKE_BUILDER_IMAGE:-ghcr.io/graalvm/native-image-community:25}
export MSYS_NO_PATHCONV=1    # Git Bash 가 컨테이너 경로(/src)를 바꾸지 않게

winp() { (cd "$1" && { pwd -W 2>/dev/null || pwd; }); }
mib() { awk "BEGIN{printf \"%.1f\", $1/1048576}"; }

# 사용: linux_run native|jlink  → 마지막 줄을 호출자가 출력
linux_run() {
  local mode=$1 here root w name rc fails
  here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
  root=$(cd "$here/.." && pwd)
  w=$root/build/linux-$mode
  rm -rf "$w"; mkdir -p "$w/stage" "$w/ctx"
  for f in gradle gradlew build.gradle settings.gradle src; do cp -r "$root/$f" "$w/stage/"; done
  cp "$here/in-container-build.sh" "$w/stage/"

  name=spk-build-$mode
  podman rm -f "$name" >/dev/null 2>&1
  podman volume create forgestead-spike-gradle >/dev/null 2>&1
  # 빌드 때 어댑터 값을 a 로 고정해 만든다(ⓔ 에서 실행 때 b 로 띄워 본다)
  podman create --name "$name" --entrypoint sh -e SPIKE_COND=a \
    -v forgestead-spike-gradle:/root/.gradle -w /src "$BUILDER_IMAGE" /src/in-container-build.sh "$mode" >/dev/null || return 1
  podman cp "$(winp "$w/stage")/." "$name:/src" || return 1
  podman start -a "$name" > "$w/build.log" 2>&1; rc=$?
  podman cp "$name:/pkg/app.tar" "$(winp "$w/ctx")/app.tar" >/dev/null 2>&1
  podman rm -f "$name" >/dev/null 2>&1
  grep '^MEASURE' "$w/build.log"
  if [ $rc -ne 0 ]; then
    tail -25 "$w/build.log" | sed 's/^/NOTE /'
    LINUX_RESULT="FAIL (build rc=$rc, $w/build.log)"; return 0
  fi

  local runcmd="/opt/spike/spike"
  [ "$mode" = jlink ] && runcmd="/opt/spike/jre/bin/java -XX:+UseSerialGC -jar /opt/spike/spike.jar"

  cp "$here/Containerfile.runtime" "$w/ctx/Containerfile"; cp "$here/checks.sh" "$w/ctx/"
  podman build -q -t "spk-run-$mode" -f "$(winp "$w/ctx")/Containerfile" "$(winp "$w/ctx")" >/dev/null || { LINUX_RESULT="FAIL (runtime image build)"; return 0; }
  # shellcheck disable=SC2086
  podman run --rm "spk-run-$mode" /opt/spike/checks.sh $runcmd > "$w/run.log" 2>&1
  grep -E '^(CHECK|MEASURE|NOTE)' "$w/run.log"
  fails=$(grep -c '^CHECK .* FAIL' "$w/run.log")
  if [ "$(grep -c '^CHECK .* PASS' "$w/run.log")" -lt 11 ] || [ "$fails" -gt 0 ]; then
    LINUX_RESULT="FAIL ($fails CHECK FAIL, log: $w/run.log)"
  else
    LINUX_RESULT="PASS"
  fi
}
