#!/bin/sh
# GraalVM 빌더 컨테이너 안에서 실행: native 빌드 또는 jar + jlink 런타임 만들기.
# 사용: in-container-build.sh native|jlink      결과물은 /out
set -e
mode=$1
cd /src
command -v xargs >/dev/null 2>&1 || microdnf install -y findutils >/dev/null 2>&1 || true
java -version 2>&1 | head -3
mkdir -p /out

case "$mode" in
native)
  sh gradlew --no-daemon -q classes processAot
  echo 0 > /sys/fs/cgroup/memory.peak 2>/dev/null || true
  t0=$(date +%s)
  sh gradlew --no-daemon nativeCompile
  t1=$(date +%s)
  echo "MEASURE build-time $((t1 - t0)) s"
  peak=$(cat /sys/fs/cgroup/memory.peak 2>/dev/null || echo 0)
  echo "MEASURE build-peak-memory $((peak / 1048576)) MiB"
  cp build/native/nativeCompile/spike /out/spike
  ;;
jlink)
  sh gradlew --no-daemon -q classes
  t0=$(date +%s)
  sh gradlew --no-daemon -q bootJar
  JAR=$(ls build/libs/*.jar | grep -v plain | head -1)
  cp "$JAR" /out/spike.jar
  mkdir /tmp/x && cd /tmp/x && jar xf /out/spike.jar
  MODS=$(jdeps --ignore-missing-deps --multi-release 21 --print-module-deps --class-path 'BOOT-INF/lib/*' BOOT-INF/classes 2>/dev/null || echo java.base)
  MODS="$MODS,java.logging,java.sql,java.naming,java.management,java.xml,java.desktop,java.instrument,java.net.http,jdk.unsupported,jdk.crypto.ec"
  echo "MODULES $MODS"
  jlink --add-modules "$MODS" --strip-debug --no-header-files --no-man-pages --compress zip-6 --output /out/jre
  t1=$(date +%s)
  echo "MEASURE build-time $((t1 - t0)) s"
  ;;
*)
  echo "usage: in-container-build.sh native|jlink" >&2
  exit 2
  ;;
esac

# 패키지 크기(native: 실행 파일, jlink: 런타임+jar) 측정, 실행 이미지용 tar 만들기(심볼릭 링크·권한 보존)
cd /out
if [ "$mode" = native ]; then
  list="spike"
  size=$(stat -c %s spike)
else
  list="jre spike.jar"
  size=$(du -sb jre spike.jar | awk '{s+=$1} END{print s}')
fi
gz=$(tar czf - $list | wc -c)
echo "MEASURE package-size $((size / 1048576)).$(((size % 1048576) * 10 / 1048576)) MiB"
echo "MEASURE package-compressed-tgz $((gz / 1048576)).$(((gz % 1048576) * 10 / 1048576)) MiB"
mkdir -p /pkg
tar cf /pkg/app.tar $list
