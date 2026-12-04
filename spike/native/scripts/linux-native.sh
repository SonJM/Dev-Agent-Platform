#!/usr/bin/env bash
# Linux x86_64 native 시험 (podman). 마지막 줄: SPIKE LINUX PASS|FAIL
HERE=$(cd "$(dirname "$0")" && pwd)
# shellcheck source=lib-linux.sh
source "$HERE/lib-linux.sh"
LINUX_RESULT="FAIL"
linux_run native
echo "SPIKE LINUX $LINUX_RESULT"
