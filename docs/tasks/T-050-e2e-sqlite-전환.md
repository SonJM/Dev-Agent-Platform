# T-050. e2e 시드·격리 기동을 SQLite로 옮기기

```
id: T-050
담당: qa (qa)
상태: 완료
depends: [T-049]
병렬: 불가            # T-049 검수(코드) 통과 뒤, T-049의 qa 확인 전에
충돌: -
관련 제안: P-001
Redmine 일감: 없음
Figma 반영: 아니오
유형: 유지
QA 확인: 아니오       # 이 작업 자체가 QA 기반 유지다
DB 접속: 없음
대상: -
대상 저장소: -
클러스터 접속: 없음
수집 자료: -
작성: 2026-12-07
```

## 목적
T-049로 앱 DB가 SQLite 파일이 되면서 QA 기반의 내장 PostgreSQL 전제(포트 54329, `pgdata-embedded/`, PostgreSQL JDBC 시드)가 깨진다. 세션 시드와 격리 기동 설명을 SQLite 파일 기준으로 옮겨 T-049의 qa 확인과 이후 TC-039류 시험이 다시 돌게 한다.

## 근거
- 바뀐 것: [T-049](./T-049-db-계층-교체-sqlite.md) 범위 5(DB 파일 `DB_PATH`, 기본 실행 디렉터리의 `forgestead.db` — 가정 OI-75)·범위 7(`start-app.sh` DB 초기화 줄), [03 §4.2](../03-data-model.md)(`issue_session` SQLite DDL — 날짜는 ISO UTC 문자열 `…T…:…:….sssZ`, [03 §7.2](../03-data-model.md))
- QA 기반: [04 §8](../04-project-structure.md)(격리 기동·시드 확인 방법), [07 §8](../07-test-plan.md) 핵심 묶음, `TC-039`(세션 시드 사용)
- 시험 원본: `spike/sqlite/`(sqlite-jdbc 3.54.1.0 사용 예)

## 관련 코드 경로
- 수정: `e2e/seed/IssueSessions.java`(PostgreSQL JDBC → sqlite-jdbc, `now() - interval` → 날짜 계산을 Java에서 해 ISO UTC 3자리 문자열로), `e2e/scripts/start-app.sh`(머리 주석의 embedded DB 설명 — T-049가 바꾼 초기화 줄은 그대로 두고 확인만), 그 밖에 `e2e/`에서 54329·`pgdata`·`postgresql`을 가리키는 곳
- 참고: `e2e/test-results/qa-home/`(격리 디렉터리), `build/libs/forgestead.jar` 안의 sqlite-jdbc(시드 실행 클래스패스로 쓸 수 있으면)

## 범위
1. `IssueSessions.java`: 접속을 `jdbc:sqlite:<격리 디렉터리>/forgestead.db`로(경로는 인자나 환경변수 — 기본 `e2e/test-results/qa-home/forgestead.db`). 날짜는 Java에서 UTC로 계산해 `YYYY-MM-DDTHH:MM:SS.sssZ` 형식으로 넣는다. `RETURNING id`는 SQLite에서도 쓸 수 있다. `--dry-run` 유지. 앱이 떠 있는 동안 넣어도 되게 `busy_timeout`을 건다.
2. 실행 방법 머리 주석: sqlite-jdbc jar를 어디서 얻는지(Gradle 캐시 경로를 박지 말고 찾는 방법) 한 줄.
3. `e2e/`에서 `54329`·`pgdata`·`postgresql` 남은 곳 정리(주석 포함).
4. 확인: 8778 격리 기동 → 시드 실행 → `GET /api/issues` 또는 에이전트 화면 시험(TC-039 ①만)이 시드 세션을 본다. `@core` 전체 1회 실행.

## 범위 밖
- 앱 코드(`src/`), `build.gradle`, `deploy/`, T-049의 qa 확인 판정(이 작업 뒤 별도 qa 호출)
- 04·07 문서(바뀐 실행 방법은 보고서에 적는다 — PM이 04 §8에 옮긴다)

## 완료 조건
- [ ] `git grep -n -E '54329|pgdata|postgresql' -- e2e` 0줄
- [ ] 8778 격리 기동(빈 DB) 뒤 시드 실행이 성공하고 시드한 세션이 API/화면에 보인다(보고서에 명령과 출력 끝)
- [ ] `@core` 전체 실행 결과(통과·실패 수)를 보고서 `## 검증`에 적었다 — 실패가 있으면 T-049 원인인지 이 작업 원인인지 갈라 적는다
- [ ] 보고서(`docs/tasks/results/T-050-e2e-sqlite-전환-qa.md`)에 04 §8에 옮길 실행 방법(시드 명령·DB 파일 위치·초기화 방식)이 있다

## 변경 설명서
qa가 작성: [results/T-050-e2e-sqlite-전환-qa.md](./results/T-050-e2e-sqlite-전환-qa.md)

## 검증 명령
```bash
# 저장소 루트에서 (Git Bash). 8777은 건드리지 않는다
git grep -n -E '54329|pgdata|postgresql' -- e2e | wc -l     # 0
# @core 전체: qa 스킬의 qa-run.sh를 04 §8 방식(--up 등)으로 실행 — 명령 원문을 보고서에 남긴다
```

## 검증 증거
- 일시: 2026-12-07 17:25
- 명령: `git grep -n -E '54329|pgdata|postgresql' -- e2e | wc -l`; qa-run.sh `@core`(--up start-app.sh) 1회; qa-run.sh --seed(sqlite-jdbc로 IssueSessions.java) + `@task:T-041` 1회 (명령 원문은 보고서)
- 결과: grep 0줄. 시드 성공(`seed: 2613 rows, boundary 2`)·`/api/issues`와 에이전트 화면이 시드 세션을 봄(TC-039 7건 중 5 통과). `@core` 12 통과 / 1 실패(TC-024 390px — T-048 qa에서 이미 실패, T-049·T-050 원인 아님). TC-039 (9) 1440px 2건 실패는 T-041 qa 때부터 기존
- 변경 설명서: [results/T-050-e2e-sqlite-전환-qa.md](./results/T-050-e2e-sqlite-전환-qa.md)

## 이력
| 일자 | 상태 | 내용 |
|---|---|---|
| 2026-12-07 | 대기 | PM 작성(T-049와 함께). T-049 코드 검수 통과 뒤 착수, 끝나면 T-049 qa 확인. 리뷰 없음 |
| 2026-12-07 | 완료 | PM 검수. 변조 없음(HEAD 대비 상태·검증 증거만). PM 재실행: `git grep -n -E '54329\|pgdata\|postgresql' -- e2e \| wc -l` = 0. `qa-run.sh`는 재실행하지 않음(규칙) — `report.json` 대조: core 12/1/0, seed 7/2/0으로 보고서 표와 같고 `## 검증` 마지막 줄 `QA FAIL: test`가 실패 판정과 맞음. 파일 지도 대조(`e2e/` 단위): `IssueSessions.java` 수정·`start-app.sh`는 T-049 변경(설명서 표기와 같음). 증거 폴더 `.gitignore`(trace.zip·app.log·report.json) 확인, 커밋 대상에 로컬 경로 없음. 실패 3건은 모두 기존 결함 — TC-024 390px → OI-58, TC-039 ⑨ 1440 → OI-56(사용자 확인 대기, 지시서 없음). 제안(04 §8 갱신)은 PM이 04 0.27로 반영. 완료 조건 4개 충족 |
