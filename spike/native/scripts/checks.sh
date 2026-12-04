#!/bin/sh
# 컨테이너 안에서 실행: 앱을 띄워 기동 시간(3회 중앙값)·대기 메모리·CHECK 줄을 낸다.
# 사용: checks.sh <실행 명령> [인자...]   (native 실행 파일 또는 java -jar ...)
PORT=18080
WORK=/work
rm -rf "$WORK"; mkdir -p "$WORK"; cd "$WORK" || exit 1
echo 'SPIKE_DOTENV=from-dotenv' > .env
export SERVER_PORT=$PORT SPIKE_SECRET_TOKEN=s3cret-value SPIKE_COND=b SPIKE_ADAPTER=b
URL=http://127.0.0.1:$PORT

now_ms() { echo $(( $(date +%s%N) / 1000000 )); }

start_app() {
  rm -f spike.db*
  START_MS=$(now_ms)
  "$@" > app.log 2>&1 &
  APP_PID=$!
}

wait_status() {
  while :; do
    code=$(curl -s -o /dev/null -w '%{http_code}' "$URL/status" 2>/dev/null)
    if [ "$code" = 200 ]; then echo $(( $(now_ms) - START_MS )); return; fi
    if [ $(( $(now_ms) - START_MS )) -gt 60000 ]; then echo -1; return; fi
    sleep 0.02
  done
}

stop_app() { kill "$APP_PID" 2>/dev/null; wait "$APP_PID" 2>/dev/null; }

times=""
for i in 1 2 3; do
  start_app "$@"; ms=$(wait_status); times="$times $ms"; stop_app
done
median=$(echo $times | tr ' ' '\n' | sort -n | sed -n 2p)
echo "MEASURE startup-median $median ms"
echo "MEASURE startup-runs $(echo $times | tr ' ' ',') ms"

start_app "$@"
ms=$(wait_status)
if [ "$ms" -lt 0 ]; then
  echo "CHECK a-web FAIL not-started (see app.log)"; tail -30 app.log | sed 's/^/NOTE /'; exit 1
fi
sleep 30
mem=$(awk '/^Private_(Clean|Dirty)/{s+=$2} END{printf "%.1f", s/1024}' /proc/$APP_PID/smaps_rollup)
echo "MEASURE idle-memory-private $mem MiB"

st=$(curl -s "$URL/status"); idx=$(curl -s "$URL/index.html"); js=$(curl -s "$URL/vendor/mini.js")
if echo "$st" | grep -q ok && echo "$idx" | grep -q SPIKE-INDEX-MARKER && echo "$js" | grep -q SPIKE-VENDOR-MARKER; then
  echo "CHECK a-web PASS status=200 html+vendor-js served"
else
  echo "CHECK a-web FAIL status='$st'"
fi
curl -s "$URL/checks"
stop_app

# ⓔ 실행 때 어댑터를 a 로 골랐을 때(02 D-16 구조)
SPIKE_ADAPTER=a
export SPIKE_ADAPTER
start_app "$@"; ms=$(wait_status)
curl -s "$URL/checks" | grep '^CHECK e-runtime-select' | sed 's/^CHECK e-runtime-select/CHECK e-runtime-select-a/'
stop_app
