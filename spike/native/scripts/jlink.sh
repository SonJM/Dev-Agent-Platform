#!/usr/bin/env bash
# jlink 판 시험. 사용: jlink.sh linux|windows   마지막 줄: SPIKE JLINK <os> PASS|FAIL
HERE=$(cd "$(dirname "$0")" && pwd)
os=${1:-}
case "$os" in
  linux)
    # shellcheck source=lib-linux.sh
    source "$HERE/lib-linux.sh"
    LINUX_RESULT="FAIL"
    linux_run jlink
    echo "SPIKE JLINK linux $LINUX_RESULT"
    ;;
  windows)
    # shellcheck source=lib-windows.sh
    source "$HERE/lib-windows.sh"
    WIN_RESULT="FAIL"
    win_jlink_run
    echo "SPIKE JLINK windows $WIN_RESULT"
    ;;
  *)
    echo "usage: jlink.sh linux|windows" >&2
    exit 2
    ;;
esac
