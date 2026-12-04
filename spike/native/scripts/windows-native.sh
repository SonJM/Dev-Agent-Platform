#!/usr/bin/env bash
# Windows x86_64 native 시험. 마지막 줄: SPIKE WINDOWS PASS|FAIL|SKIP (MSVC 없음)
# MSVC 빌드 도구(Visual Studio Build Tools 의 "C++를 사용한 데스크톱 개발" 중 MSVC v143 x64/x86 빌드 도구 + Windows SDK)가 없으면 보류한다. 설치하지 않는다.
HERE=$(cd "$(dirname "$0")" && pwd)
# shellcheck source=lib-windows.sh
source "$HERE/lib-windows.sh"

vs=$(find_msvc)
if [ -z "$vs" ] && ! command -v cl.exe >/dev/null 2>&1; then
  echo "SPIKE WINDOWS SKIP (MSVC 없음)"
  exit 0
fi
gh=$(find_graalvm)
if [ -z "$gh" ]; then echo "SPIKE WINDOWS FAIL (GraalVM 25 없음: ~/tools/graalvm* 에 설치)"; exit 0; fi

# 아래는 MSVC 가 있는 PC 용 경로다 (이 PC 에서는 실행해 보지 못했다 — 미검증).
w=$WIN_ROOT/build/windows-native
rm -rf "$w"; mkdir -p "$w"
vcvars="$vs\\VC\\Auxiliary\\Build\\vcvars64.bat"
t0=$(date +%s)
SPIKE_COND=a cmd.exe /c "call \"$vcvars\" && set JAVA_HOME=$(cygpath -w "$gh") && cd /d $(cygpath -w "$WIN_ROOT") && gradlew.bat --no-daemon nativeCompile" >"$w/build.log" 2>&1
rc=$?
t1=$(date +%s)
if [ $rc -ne 0 ]; then
  tail -25 "$w/build.log" | sed 's/^/NOTE /'
  echo "SPIKE WINDOWS FAIL (build rc=$rc, $w/build.log)"
  exit 0
fi
echo "MEASURE build-time $((t1 - t0)) s"
exe=$WIN_ROOT/build/native/nativeCompile/spike.exe
echo "MEASURE package-size $(mib "$(stat -c %s "$exe")") MiB"
echo "MEASURE package-compressed-tgz $(mib "$(tar czf - -C "$(dirname "$exe")" spike.exe | wc -c)") MiB"
win_run "$exe" "" "$w/work"
echo "SPIKE WINDOWS $WIN_RESULT"
