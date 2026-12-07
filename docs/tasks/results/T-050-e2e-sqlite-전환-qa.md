# T-050 QA 보고서 — e2e 시드·격리 기동을 SQLite로 옮기기
> 담당: qa (qa) · 2026-12-07 · 지시서: [T-050](../T-050-e2e-sqlite-전환.md) · 유형: 유지(QA 확인 아니오 — T-049 qa 확인 판정 아님)

## 판정
**전환 완료, `@core`는 12 통과 / 1 실패.** 실패 1건(TC-024 390px)은 T-049·T-050 원인이 아니다 — T-048 qa(2026-12-07, T-049 이전 jar)에서 같은 값(404)으로 이미 실패했다(기존 결함, T-048 qa 보고서에 기록됨). 핵심 묶음이 전부 통과하지 못해 `qa-baseline.md`는 갱신하지 않았다. 세션 시드 시험(TC-039)은 시드 세션을 보고 7건 중 5건 통과, 실패 2건은 T-041 qa에서 이미 있던 1440px 가로 넘침(아래)이다.

## 요약
- `e2e/seed/IssueSessions.java`를 PostgreSQL JDBC에서 sqlite-jdbc로 옮겼다(날짜는 Java에서 UTC ISO 3자리 문자열, `busy_timeout=30000`, 파일 경로는 인자 → `QA_DB_PATH` → 기본값).
- 8778 격리 기동(빈 SQLite DB) 뒤 시드가 성공했고(`seed: 2613 rows, boundary 2`) `GET /api/issues`와 에이전트 화면 시험이 시드 세션을 봤다.
- `git grep -n -E '54329|pgdata|postgresql' -- e2e` 결과 0줄.

## 변경 파일
| 파일 | 변경 |
|---|---|
| `e2e/seed/IssueSessions.java` | 수정 — 접속 `jdbc:sqlite:<파일>?busy_timeout=30000`, 날짜 Java 계산(`yyyy-MM-dd'T'HH:mm:ss.SSS'Z'`, UTC), `RETURNING id` 유지, `--dry-run` 유지, 머리 주석(실행 방법·드라이버 얻는 법) 교체 |
| `e2e/scripts/start-app.sh` | 변경 없음(T-049가 바꾼 DB 파일 초기화 줄·머리 주석 확인만. `DB_URL DB_PATH` unset, 54329·pgdata 언급 없음) |
| `docs/tasks/results/T-050-qa-core/`, `T-050-qa-seed/` | 증거(스크린샷, `.gitignore`에 `trace.zip`·`app.log`·`report.json` — 홈 경로 포함) |

그 밖에 `e2e/`에서 54329·pgdata·postgresql이 남은 곳은 위 시드 파일 두 줄뿐이었고 모두 정리했다.

## 04 §8에 옮길 실행 방법 (PM이 반영)
- **DB**: PostgreSQL 아님. 앱의 SQLite 파일 `<작업 디렉터리>/forgestead.db`(기본 `e2e/test-results/qa-home/forgestead.db`). 내장 DB·포트 54329·`pgdata-embedded/`·`pg-bin/` 없음. 앱을 기동할 때 테이블이 만들어진다.
- **DB 초기화**: `start-app.sh`가 기동 전에 `forgestead.db`, `forgestead.db-wal`, `forgestead.db-shm`을 지운다.
- **시드 드라이버 얻기**: 앱 jar에 들어 있다. `unzip -o -q build/libs/forgestead.jar 'BOOT-INF/lib/sqlite-jdbc-*.jar'`를 `e2e/test-results/drv/`(git 제외)에서 실행하면 `e2e/test-results/drv/BOOT-INF/lib/sqlite-jdbc-<버전>.jar`가 생긴다(이번 3.54.1.0).
- **시드 명령**(앱이 떠 있는 상태에서, 저장소 루트): `java -cp e2e/test-results/drv/BOOT-INF/lib/sqlite-jdbc-3.54.1.0.jar e2e/seed/IssueSessions.java [--dry-run] [<db 파일>]` → 마지막 줄 `seed: 2613 rows, boundary 2`. 파일 위치는 인자 또는 `QA_DB_PATH`.
- **세션 시드 실행 원문**(`@core`와 같은 실행에 넣지 않는다 — 기존 규칙 그대로): `bash ~/.claude/skills/qa-e2e/scripts/qa-run.sh --e2e e2e --up "ISSUE_ENABLED=true GITHUB_API_URL=http://127.0.0.1:9 bash e2e/scripts/start-app.sh" --health http://127.0.0.1:8778/api/system/status --down "bash e2e/scripts/stop-app.sh" --seed "<시드 명령> && curl -s --max-time 20 http://127.0.0.1:8778/api/issues > <파일>" --grep "@task:T-041" --output docs/tasks/results/T-050-qa-seed`
- **`@core` 실행 원문**: `bash ~/.claude/skills/qa-e2e/scripts/qa-run.sh --e2e e2e --up "bash e2e/scripts/start-app.sh" --health http://127.0.0.1:8778/api/system/status --down "bash e2e/scripts/stop-app.sh" --grep "@core" --output docs/tasks/results/T-050-qa-core` (Bash `timeout: 600000`)
- 시험 주의: 04 §8의 `QA_JAR` 기본 이름은 `forgestead.jar`(04에는 아직 `dev-agent.jar`로 적힘).

## 데이터
- 규모: 07 §3 가정(세션 수백 건)의 2배 — 600 세션 + 한 세션에 이벤트 2,000건 + 경계값 2건. 기존 생성기 그대로, 고정 난수. 주입 경로: SQLite 파일에 SQL 직접(앱 API는 세션 생성이 없다). 정리한 테스트 파일 없음.
- 시드 직후 `GET /api/issues` 응답 12,408바이트, 이슈 번호 9001이 응답에 나타나고 `DONE` 상태 항목이 보였다(값은 옮기지 않음). 에이전트 화면 시험 TC-039 (1)(2)(3)(4)(5)(6)(8)(7)이 시드 세션 「변경 확인 대기 이슈 PR 있음」을 열어 통과했다.

## 핵심 TC 묶음 결과 (시드 없음, 앱 3.0.0-alpha.1 jar)
통과 12 / 실패 1 / skipped 0 (`report.json`). 전체 실행(기동 포함) 1분 15초, 테스트 37.6초.

| TC | 결과 | 비고 |
|---|---|---|
| TC-006·007·008·009·010·013·023·025·032 등 12개 테스트 | 통과 | |
| TC-024 390px | **실패** | `/home.html` scrollWidth 404 > 390 |
| TC-024 768px·1440px | 통과 | |

## 실패
| TC | 기대 | 실제 | 분류·근거 | 증거 |
|---|---|---|---|---|
| TC-024 390px | 가로 폭 ≤ 390 | 404 | **기존 결함**. 홈의 「메신저 (none) — 메신저 미연결 …」 경고 카드에서 「연동 확인」 링크가 오른쪽으로 삐져나옴. T-048 qa(T-049 반영 전 jar)에서 같은 404로 실패했고 `static/`은 T-049에서 바뀌지 않았다(`git status`). 문구는 T-013(2.5.0) 이후 | [실패 화면](./T-050-qa-core/artifacts/core-narrow-topbar-TC-024--cbd4c--가로-넘침-없음-탭-아이콘-이동-종-버튼-알림함-chromium/test-failed-1.png) |
| TC-039 (9) light 1440px | 페이지 가로 폭 ≤ 1440 | 1492 | **기존 결함**. T-041 qa(PostgreSQL 시드 시절)에서 같은 시험이 이미 실패 중(같은 TC·같은 위치). 데이터 계층과 무관 | `T-050-qa-seed/` |
| TC-039 (9) dark 1440px | 위와 같음 | 위와 같음 | 위와 같음 | 위와 같음 |

참고: 분류 규칙으로는 TC-024가 기준 기록(2026-11-30)에 통과로 있어 「회귀」이나, T-048 qa가 이미 같은 결과를 회귀로 올렸고 원인이 T-049/T-050 변경 밖이다. 수정 지시서(홈 메신저 경고 카드 390px) 발행 권장은 T-048 qa 보고서에 있다.

## 묶음 제안
없음

## 제안
- 04 §8 갱신: 위 「04 §8에 옮길 실행 방법」(내장 DB·54329·pgdata·jar 이름 `dev-agent.jar` 표기 교체).
- 07 §8 변경 없음. 세션 시드 시험은 계속 `@core` 밖.

## 검증
- 로그(`@core`): `/c/Users/Public/Documents/ESTsoft/CreatorTemp/qa-run-20261207-171354-35221.log`
```
    attachment #1: screenshot (image/png) ──────────────────────────────────────────────────────────
    ..\docs\tasks\results\T-050-qa-core\artifacts\core-narrow-topbar-TC-024--cbd4c--가로-넘침-없음-탭-아이콘-이동-종-버튼-알림함-chromium\test-failed-1.png
    ────────────────────────────────────────────────────────────────────────────────────────────────

    Error Context: ..\docs\tasks\results\T-050-qa-core\artifacts\core-narrow-topbar-TC-024--cbd4c--가로-넘침-없음-탭-아이콘-이동-종-버튼-알림함-chromium\error-context.md

    attachment #3: trace (application/zip) ─────────────────────────────────────────────────────────
    ..\docs\tasks\results\T-050-qa-core\artifacts\core-narrow-topbar-TC-024--cbd4c--가로-넘침-없음-탭-아이콘-이동-종-버튼-알림함-chromium\trace.zip
    Usage:

        npx playwright show-trace ..\docs\tasks\results\T-050-qa-core\artifacts\core-narrow-topbar-TC-024--cbd4c--가로-넘침-없음-탭-아이콘-이동-종-버튼-알림함-chromium\trace.zip

    ────────────────────────────────────────────────────────────────────────────────────────────────

  1 failed
    [chromium] › core\narrow-topbar.spec.ts:22:1 › TC-024 390px: 다섯 화면 가로 넘침 없음, 탭 아이콘 이동, 종 버튼 알림함 @core 
  12 passed (37.6s)
playwright exited with code 1
== down
QA FAIL: test
```
- 로그(세션 시드 실행): `/c/Users/Public/Documents/ESTsoft/CreatorTemp/qa-run-20261207-171632-35316.log`
```
    ..\docs\tasks\results\T-050-qa-seed\artifacts\tasks-T-041-TC-039-9-dark--3489c-w-code-scrolls-inside-block-chromium\test-failed-1.png
    ────────────────────────────────────────────────────────────────────────────────────────────────

    Error Context: ..\docs\tasks\results\T-050-qa-seed\artifacts\tasks-T-041-TC-039-9-dark--3489c-w-code-scrolls-inside-block-chromium\error-context.md

    attachment #3: trace (application/zip) ─────────────────────────────────────────────────────────
    ..\docs\tasks\results\T-050-qa-seed\artifacts\tasks-T-041-TC-039-9-dark--3489c-w-code-scrolls-inside-block-chromium\trace.zip
    Usage:

        npx playwright show-trace ..\docs\tasks\results\T-050-qa-seed\artifacts\tasks-T-041-TC-039-9-dark--3489c-w-code-scrolls-inside-block-chromium\trace.zip

    ────────────────────────────────────────────────────────────────────────────────────────────────

  2 failed
    [chromium] › tasks\T-041.spec.ts:257:5 › TC-039 (9) light 1440px no page overflow, code scrolls inside block @task:T-041 
    [chromium] › tasks\T-041.spec.ts:257:5 › TC-039 (9) dark 1440px no page overflow, code scrolls inside block @task:T-041 
  7 passed (37.8s)
playwright exited with code 1
== down
QA FAIL: test
```
- 정리 확인: 두 실행 뒤 `curl http://127.0.0.1:8778/api/system/status` 연결 실패(닫힘). 컨테이너 기반 아님. 8777은 조회하지 않았다.
