#!/usr/bin/env bash
# 공개 전 검사 (T-043). Git Bash · Linux 공통.
#
#   bash tools/public-check.sh            작업 트리(docs/ 제외) 검사 — 개인 정보·주소 형태. 판정 PASS/FAIL, 종료 코드 0/1
#   bash tools/public-check.sh --docs     docs/ 만 같은 방식으로 위치 목록(판정 없음, 종료 코드 0)
#   bash tools/public-check.sh --history  gitleaks 로 전체 git 이력 검사. 종료 코드 0(PASS) / 1(FAIL) / 2(SKIP)
#
# 규칙: 검색어(계정 이름·메일·홈 경로)는 실행 때 git 설정·로그·환경에서 얻는다. 이 파일에는 값을 쓰지 않는다.
#       출력은 위치와 종류뿐 — 일치한 값·줄 내용은 어디에도 내지 않는다.
set -u
cd "$(git rev-parse --show-toplevel)" || exit 3

MODE=tree
case "${1:-}" in
  --docs) MODE=docs ;;
  --history) MODE=history ;;
  "") ;;
  *) echo "사용법: $0 [--docs|--history]" >&2; exit 3 ;;
esac

TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

MIN_LEN=4          # 이보다 짧은 검색어는 버린다
COMMON_LIMIT=20    # 한 검색어의 일치 줄이 이보다 많으면 일반 낱말로 보고 단어 경계로 바꾼다(그래도 많으면 제외)

# ───────── history ─────────
run_history() {
  local gl=""
  if command -v gitleaks >/dev/null 2>&1; then gl=gitleaks
  else
    for c in "$HOME/tools/gitleaks/gitleaks" "$HOME/tools/gitleaks/gitleaks.exe" "$HOME/tools/gitleaks"; do
      [ -f "$c" ] && gl="$c" && break
    done
  fi
  if [ -z "$gl" ]; then echo "HISTORY-CHECK SKIP (gitleaks 없음)"; exit 2; fi
  local rep="$TMP/gitleaks.json"
  "$gl" git --redact --no-banner --exit-code 0 --report-format json --report-path "$rep" . >/dev/null 2>&1
  if [ ! -f "$rep" ]; then echo "HISTORY-CHECK SKIP (gitleaks 실행 실패)"; exit 2; fi
  # 보고서에서 커밋·파일·규칙 이름만 뽑는다(값 필드는 읽지 않는다)
  awk -F'"' '
    /"RuleID":/      { rule=$4 }
    /"File":/        { file=$4 }
    /"Commit":/      { commit=substr($4,1,8) }
    /"Fingerprint":/ { print commit " · " file " · " rule }
  ' "$rep" | sort -u > "$TMP/hist.txt"
  local n; n=$(wc -l < "$TMP/hist.txt" | tr -d ' ')
  cat "$TMP/hist.txt"
  if [ "$n" -eq 0 ]; then echo "HISTORY-CHECK PASS (0건)"; exit 0; fi
  echo "HISTORY-CHECK FAIL ($n건)"; exit 1
}
[ "$MODE" = history ] && run_history

# ───────── 검색어 수집(값은 파일에도 출력에도 쓰지 않는다) ─────────
: > "$TMP/acct.txt"; : > "$TMP/mail.txt"; : > "$TMP/homep.txt"

add() { # add <파일> <값>
  local v="$2"
  [ "${#v}" -ge "$MIN_LEN" ] && printf '%s\n' "$v" >> "$1"
}

# git 이력의 작성자·커미터
git log --all --format='%an%n%cn' 2>/dev/null | sort -u | while IFS= read -r v; do add "$TMP/acct.txt" "$v"; done
git log --all --format='%ae%n%ce' 2>/dev/null | sort -u | while IFS= read -r m; do
  # GitHub 웹 병합 커밋의 공용 주소(noreply@github.com)는 개인 정보가 아니다
  case "$m" in *users.noreply.github.com|noreply@github.com|"") continue ;; esac
  add "$TMP/mail.txt" "$m"
  add "$TMP/acct.txt" "${m%%@*}"
  add "$TMP/mail.txt" "@${m#*@}"
done
# git 설정
for k in user.name; do v=$(git config "$k" 2>/dev/null || true); [ -n "$v" ] && add "$TMP/acct.txt" "$v"; done
m=$(git config user.email 2>/dev/null || true)
case "$m" in ""|*users.noreply.github.com) ;; *) add "$TMP/mail.txt" "$m"; add "$TMP/acct.txt" "${m%%@*}"; add "$TMP/mail.txt" "@${m#*@}" ;; esac
# remote 주소의 소유자(https://host/owner/repo · git@host:owner/repo)
git remote -v 2>/dev/null | awk '{print $2}' | sort -u | while IFS= read -r u; do
  p="${u#*://}"; p="${p#*@}"; p="${p#*[:/]}"
  add "$TMP/acct.txt" "${p%%/*}"
done
# 홈 디렉터리
for h in "${HOME:-}" "${USERPROFILE:-}"; do
  [ -z "$h" ] && continue
  hs="${h//\\//}"
  add "$TMP/acct.txt" "$(basename "$hs")"
  add "$TMP/homep.txt" "$hs"
  add "$TMP/homep.txt" "${h}"
done
# 중복 제거(대소문자 무시)
for f in acct mail homep; do sort -f -u "$TMP/$f.txt" -o "$TMP/$f.txt"; done

# ───────── 검색 범위 ─────────
if [ "$MODE" = docs ]; then SPEC=(-- docs); else SPEC=(-- . ':(exclude)docs'); fi
GG=(git -c core.quotepath=false grep --untracked -n -I --no-color)

hits() { # hits <git grep 옵션…> → file:line 목록
  "${GG[@]}" "$@" "${SPEC[@]}" 2>/dev/null | cut -d: -f1,2 | sort -u
}

# 옛 패키지(group) 줄은 T-044 가 바꾸므로 판정에서 뺀다
OLDPKG=""
g=$(sed -n "s/^group *= *['\"]\([^'\"]*\)['\"].*/\1/p" build.gradle 2>/dev/null | head -1)
[ -n "$g" ] && hits -F -e "$g" > "$TMP/oldpkg.txt" || : > "$TMP/oldpkg.txt"
OLDPKG=$(wc -l < "$TMP/oldpkg.txt" | tr -d ' ')

: > "$TMP/all.txt"      # file:line<TAB>종류
SKIPPED=0
emit() { # emit <종류> <파일> — file:line 목록을 종류와 함께 누적
  while IFS= read -r l; do printf '%s\t%s\n' "$l" "$1" >> "$TMP/all.txt"; done < "$2"
}

# 고정 문자열 검색어(계정·메일·홈 경로)
scan_terms() { # scan_terms <종류> <검색어 파일>
  local kind="$1" tf="$2" t n
  while IFS= read -r t; do
    [ -z "$t" ] && continue
    hits -i -F -e "$t" > "$TMP/h.txt"
    n=$(wc -l < "$TMP/h.txt" | tr -d ' ')
    if [ "$n" -gt "$COMMON_LIMIT" ]; then
      hits -i -w -F -e "$t" > "$TMP/h.txt"
      n=$(wc -l < "$TMP/h.txt" | tr -d ' ')
      if [ "$n" -gt "$COMMON_LIMIT" ]; then SKIPPED=$((SKIPPED + 1)); continue; fi
    fi
    emit "$kind" "$TMP/h.txt"
  done < "$tf"
}
scan_terms "계정" "$TMP/acct.txt"
scan_terms "메일" "$TMP/mail.txt"
scan_terms "홈 경로" "$TMP/homep.txt"

# 정규식(값이 아니라 형태)
OCT='(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])'
IPV4="(?<![0-9.])${OCT}(\\.${OCT}){3}(?![0-9]|\\.[0-9])"
hits -P -e "$IPV4" > "$TMP/ip_raw.txt"
# 예외(루프백 127.0.0.0/8·0.0.0.0·문서용 대역 192.0.2/198.51.100/203.0.113)만 든 줄을 뺀다 — 시험의 예시 주소는 문서용 대역을 쓸 것
EXCL='(?<![0-9.])(127\.0\.0\.1|0\.0\.0\.0|192\.0\.2\.[0-9]+|198\.51\.100\.[0-9]+|203\.0\.113\.[0-9]+)(?![0-9]|\.[0-9])'
# 의존성 좌표의 버전(group:artifact:3.54.1.0)은 주소가 아니다 — ':' 바로 뒤의 네 자리 숫자는 뺀다
hits -P -e "(?<![0-9.:])(?!127\\.[0-9]+\\.[0-9]+\\.[0-9]+(?![0-9.])|0\\.0\\.0\\.0(?![0-9.])|192\\.0\\.2\\.|198\\.51\\.100\\.|203\\.0\\.113\\.)${OCT}(\\.${OCT}){3}(?![0-9]|\\.[0-9])" > "$TMP/ip.txt"
emit "주소" "$TMP/ip.txt"
hits -i -P -e '[A-Za-z0-9-]+\.ts\.net\b' > "$TMP/tsnet.txt"; emit "주소" "$TMP/tsnet.txt"
hits -P -e '[A-Za-z]:[\\/]+Users[\\/]+(?!Public\b|Default\b|<|\$|%|\{|\.\.)[A-Za-z0-9._-]+' > "$TMP/winhome.txt"; emit "홈 경로" "$TMP/winhome.txt"

# ───────── 판정 ─────────
sort -u "$TMP/all.txt" | awk -F'\t' '!seen[$1 FS $2]++' | sort -t: -k1,1 -k2,2n > "$TMP/uniq.txt"
# 옛 패키지 줄 제외
awk -F'\t' 'NR==FNR { old[$0]=1; next } !($1 in old)' "$TMP/oldpkg.txt" "$TMP/uniq.txt" > "$TMP/final.txt"

SPIKE=$(awk -F'\t' '$1 ~ /^spike\// { n++ } END { print n+0 }' "$TMP/final.txt")
grep -v -E '^spike/' "$TMP/final.txt" > "$TMP/main.txt" || : > "$TMP/main.txt"

awk -F'\t' '{ split($1, a, ":"); printf "%s:%s  [%s]\n", a[1], a[2], $2 }' "$TMP/main.txt"
if [ "$SPIKE" -gt 0 ]; then
  echo "--- spike/ (T-045 작업 중, 판정 제외) ---"
  grep -E '^spike/' "$TMP/final.txt" | awk -F'\t' '{ split($1, a, ":"); printf "%s:%s  [%s]\n", a[1], a[2], $2 }'
fi
[ "$OLDPKG" -gt 0 ] && echo "[옛 패키지 — T-044] ${OLDPKG}줄"
[ "$SKIPPED" -gt 0 ] && echo "[일반 낱말이라 제외한 검색어] ${SKIPPED}개"

N=$(wc -l < "$TMP/main.txt" | tr -d ' ')
if [ "$MODE" = docs ]; then echo "DOCS-LIST (${N}건, 판정 없음)"; exit 0; fi
if [ "$N" -eq 0 ]; then echo "PUBLIC-CHECK PASS (0건)"; exit 0; fi
echo "PUBLIC-CHECK FAIL (${N}건)"; exit 1
