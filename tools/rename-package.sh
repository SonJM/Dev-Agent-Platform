#!/usr/bin/env bash
# 패키지·group·jar 이름 변경 (T-044). Git Bash · Linux 공통. 멱등.
#
#   bash tools/rename-package.sh
#
# 하는 일
#   1. 옛 이름을 저장소에서 읽는다 — 옛 패키지 = @SpringBootApplication 클래스의 package 선언,
#      옛 group = build.gradle 의 group. (이 파일에는 옛 이름을 쓰지 않는다.)
#   2. 바꿀 파일을 실행 때 찾는다 — git 추적 + 추적 안 된 비무시 파일 중 텍스트 파일, docs/ · spike/ 제외.
#   3. 옛 패키지 디렉터리를 git mv 로 옮기고(이력 보존), 내용의 옛 패키지(점·슬래시 표기)와
#      옛 group 을 새 이름으로, jar 파일 이름과 "jar 이름 `…`" 표기를 새 이름으로 바꾼다.
#   4. docs/ · spike/ 밖에 옛 이름이 남았으면 파일:줄 만 출력하고 종료 코드 1, 깨끗하면 마지막 줄 RENAME OK.
#
# 바꾸지 않는 것(OI-63): DEV_AGENT_ 환경변수, 로그·unit 이름, 화면 표시 이름, 진입 클래스 이름, 데이터 경로.
# 출력에는 옛 이름 값을 내지 않는다(개수·위치만).
set -u
cd "$(git rev-parse --show-toplevel)" || exit 3
export LC_ALL=C

NEW_PKG='io.github.forgestead'
NEW_GROUP='io.github.forgestead'
NEW_JAR='forgestead'
OLD_JAR_FILE="dev-agent"".jar"                 # 옛 jar 파일 이름(리터럴이 이 파일에 남지 않게 이어 붙임)
OLD_JAR_BASE="dev-agent"
EXCLUDE_RE='^(docs|spike)/|^tools/rename-package\.sh$'

# ───────── 1. 옛 이름 읽기 ─────────
app_file=$(git grep -l -F '@SpringBootApplication' -- 'src/main/java' | head -1)
[ -n "$app_file" ] || { echo "ERROR: @SpringBootApplication class not found" >&2; exit 3; }
OLD_PKG=$(sed -nE 's/^package +([A-Za-z0-9_.]+) *;.*/\1/p' "$app_file" | head -1 | tr -d '\r')
OLD_GROUP=$(sed -nE "s/^group *= *['\"]([^'\"]+)['\"].*/\1/p" build.gradle | head -1 | tr -d '\r')
[ -n "$OLD_PKG" ] && [ -n "$OLD_GROUP" ] || { echo "ERROR: cannot read current package/group" >&2; exit 3; }

esc_re() { printf '%s' "$1" | sed -e 's/[.[\*^$/]/\\&/g'; }
# 치환 문자열용(& 와 \ 만)
esc_rep() { printf '%s' "$1" | sed -e 's/[&\\#]/\\&/g'; }

# ───────── 2. 바꿀 파일 찾기 ─────────
list_files() {
  # 프로세스를 파일마다 띄우지 않는다(Windows 에서 매우 느림): 목록을 한 번에 걸러 grep -I 로 텍스트만 남긴다.
  git ls-files -z -c -o --exclude-standard \
    | grep -zvE "$EXCLUDE_RE" \
    | xargs -0 grep -Il . 2>/dev/null
}
FILES=$(list_files)

# ───────── 3-a. 패키지 디렉터리 이동 ─────────
MOVED_DIRS=0
if [ "$OLD_PKG" != "$NEW_PKG" ]; then
  OLD_PATH=${OLD_PKG//./\/}
  NEW_PATH=${NEW_PKG//./\/}
  dirs=$(git ls-files -c -o --exclude-standard | grep -E "(^|/)${OLD_PATH//\//\\/}/" \
    | grep -vE "$EXCLUDE_RE" | sed -E "s#^(.*(^|/)${OLD_PATH//\//\\/})/.*#\1#" | sort -u)
  for d in $dirs; do
    nd="${d%"$OLD_PATH"}${NEW_PATH}"
    mkdir -p "$(dirname "$nd")"
    git mv "$d" "$nd" || { echo "ERROR: git mv failed for a package directory" >&2; exit 3; }
    MOVED_DIRS=$((MOVED_DIRS + 1))
    # 비어 버린 옛 상위 디렉터리 정리(공통 접두어까지는 건드리지 않음)
    od=$(dirname "$d")
    rmdir -p "$od" 2>/dev/null || true
  done
  FILES=$(list_files)
fi

# ───────── 3-b. 내용 치환 ─────────
SED_ARGS=()
add_rule() { SED_ARGS+=(-e "s#$(esc_re "$1")#$(esc_rep "$2")#g"); }
GREP_ARGS=()
add_pat() { GREP_ARGS+=(-e "$1"); }

if [ "$OLD_PKG" != "$NEW_PKG" ]; then
  add_rule "$OLD_PKG" "$NEW_PKG";            add_pat "$OLD_PKG"
  add_rule "${OLD_PKG//./\/}" "${NEW_PKG//./\/}"; add_pat "${OLD_PKG//./\/}"
fi
if [ "$OLD_GROUP" != "$NEW_GROUP" ]; then
  add_rule "$OLD_GROUP" "$NEW_GROUP";        add_pat "$OLD_GROUP"
  add_rule "${OLD_GROUP//./\/}" "${NEW_GROUP//./\/}"; add_pat "${OLD_GROUP//./\/}"
fi
add_rule "$OLD_JAR_FILE" "${NEW_JAR}.jar";   add_pat "$OLD_JAR_FILE"
add_rule "jar 이름 \`${OLD_JAR_BASE}\`" "jar 이름 \`${NEW_JAR}\`"; add_pat "jar 이름 \`${OLD_JAR_BASE}\`"

CHANGED=0
if [ -n "$FILES" ]; then
  targets=$(printf '%s\n' "$FILES" | tr '\n' '\0' | xargs -0 grep -lIF "${GREP_ARGS[@]}" 2>/dev/null)
  for f in $targets; do
    sed -i "${SED_ARGS[@]}" "$f" && CHANGED=$((CHANGED + 1))
  done
fi
echo "files changed: $CHANGED, directories moved: $MOVED_DIRS"

# ───────── 4. 남은 것 검사 ─────────
LEFT=0
FILES=$(list_files)
if [ -n "$FILES" ]; then
  left_args=(-e "$OLD_JAR_FILE")
  [ "$OLD_PKG" != "$NEW_PKG" ] && left_args+=(-e "$OLD_PKG" -e "${OLD_PKG//./\/}")
  [ "$OLD_GROUP" != "$NEW_GROUP" ] && left_args+=(-e "$OLD_GROUP" -e "${OLD_GROUP//./\/}")
  hits=$(printf '%s\n' "$FILES" | tr '\n' '\0' | xargs -0 grep -nIF "${left_args[@]}" 2>/dev/null | cut -d: -f1,2)
  if [ -n "$hits" ]; then
    LEFT=$(printf '%s\n' "$hits" | wc -l)
    echo "remaining old-name locations: $LEFT" >&2
    printf '%s\n' "$hits" >&2
  fi
fi
[ "$LEFT" -eq 0 ] || exit 1
echo "RENAME OK"
