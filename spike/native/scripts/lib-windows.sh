#!/usr/bin/env bash
# source 해서 쓴다. Windows x86_64 시험(이 PC, Git Bash).
# GraalVM 위치: SPIKE_GRAALVM_HOME, 없으면 ~/tools/graalvm* (저장소 밖 도구 폴더)

WIN_HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
WIN_ROOT=$(cd "$WIN_HERE/.." && pwd)

find_graalvm() {
  if [ -n "${SPIKE_GRAALVM_HOME:-}" ] && [ -x "$SPIKE_GRAALVM_HOME/bin/java.exe" ]; then echo "$SPIKE_GRAALVM_HOME"; return; fi
  local d
  for d in "$HOME"/tools/graalvm*; do
    [ -x "$d/bin/java.exe" ] && { echo "$d"; return; }
  done
}

# MSVC(cl.exe 를 쓸 수 있는 VS 설치 경로)를 찾는다. 없으면 빈 문자열.
find_msvc() {
  local vsw="C:/Program Files (x86)/Microsoft Visual Studio/Installer/vswhere.exe"
  if [ -x "$vsw" ]; then
    "$vsw" -latest -products '*' -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath 2>/dev/null | tr -d '\r'
  fi
}

# gradlew.bat 를 GraalVM JDK 로 실행: win_gradle <JAVA_HOME(unix)> <gradle 인자...>
win_gradle() {
  local jh=$1; shift
  (cd "$WIN_ROOT" && JAVA_HOME="$(cygpath -w "$jh")" ./gradlew.bat --no-daemon "$@")
}

mib() { awk "BEGIN{printf \"%.1f\", $1/1048576}"; }

# jlink 판: win_jlink_run → WIN_RESULT 설정
win_jlink_run() {
  local gh w t0 t1 mods size gz
  gh=$(find_graalvm)
  if [ -z "$gh" ]; then WIN_RESULT="FAIL (GraalVM 25 없음: ~/tools/graalvm* 에 설치)"; return 0; fi
  w=$WIN_ROOT/build/windows-jlink
  rm -rf "$w"; mkdir -p "$w"
  win_gradle "$gh" -q classes
  t0=$(date +%s)
  win_gradle "$gh" -q bootJar >"$w/build.log" 2>&1 || { WIN_RESULT="FAIL (bootJar, $w/build.log)"; return 0; }
  cp "$(ls "$WIN_ROOT"/build/libs/*.jar | grep -v plain | head -1)" "$w/spike.jar"
  mkdir "$w/x" && (cd "$w/x" && "$gh/bin/jar.exe" xf ../spike.jar)
  mods=$(cd "$w/x" && "$gh/bin/jdeps.exe" --ignore-missing-deps --multi-release 21 --print-module-deps --class-path 'BOOT-INF/lib/*' BOOT-INF/classes 2>/dev/null | tr -d '\r')
  mods="${mods:-java.base},java.logging,java.sql,java.naming,java.management,java.xml,java.desktop,java.instrument,java.net.http,jdk.unsupported,jdk.crypto.ec"
  "$gh/bin/jlink.exe" --add-modules "$mods" --strip-debug --no-header-files --no-man-pages --compress zip-6 \
    --output "$(cygpath -w "$w/jre")" >>"$w/build.log" 2>&1 || { WIN_RESULT="FAIL (jlink, $w/build.log)"; return 0; }
  t1=$(date +%s)
  rm -rf "$w/x"
  echo "MEASURE build-time $((t1 - t0)) s"
  size=$(du -sb "$w/jre" "$w/spike.jar" | awk '{s+=$1} END{print s}')
  gz=$(cd "$w" && tar czf - jre spike.jar | wc -c)
  echo "MEASURE package-size $(mib "$size") MiB"
  echo "MEASURE package-compressed-tgz $(mib "$gz") MiB"
  win_run "$w/jre/bin/java.exe" "$w/spike.jar" "$w/work"
}

# win_run <exe(unix 경로)> <jar(unix 경로, native 면 빈 문자열)> <작업 폴더(unix)> → 줄을 출력하고 WIN_RESULT 설정
win_run() {
  local out
  out=$(powershell -NoProfile -ExecutionPolicy Bypass -File "$(cygpath -w "$WIN_HERE/win-run.ps1")" \
    -Exe "$(cygpath -w "$1")" ${2:+-Jar "$(cygpath -w "$2")"} -Work "$(cygpath -w "$3")" 2>&1 | tr -d '\r')
  echo "$out" | grep -E '^(CHECK|MEASURE|NOTE)'
  if [ "$(echo "$out" | grep -c '^CHECK .* PASS')" -lt 11 ] || echo "$out" | grep -q '^CHECK .* FAIL'; then
    WIN_RESULT="FAIL ($(echo "$out" | grep -c '^CHECK .* FAIL') CHECK FAIL)"
  else
    WIN_RESULT="PASS"
  fi
}
