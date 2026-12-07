# T-049 QA 보고서 — DB 계층 교체(MyBatis·PostgreSQL → JdbcClient·SQLite)
> 담당: qa (qa) · 2026-12-07 · 지시서: [T-049](../T-049-db-계층-교체-sqlite.md) · 설명서: [T-049-db-계층-교체-sqlite.md](./T-049-db-계층-교체-sqlite.md)

## 판정
**QA PASS** (실패 0: 변경 오류 0, 회귀 0, 기존 결함 0 — 이번 실행 범위). T-049 고유 확인 2개 흐름 통과, `@core`·세션 시드는 T-050 qa 결과를 그대로 인용(재실행 안 함, 아래 사유). 기준 기록: qa-baseline.md 2026-11-30 11:14(이번에 갱신하지 않음 — 핵심 묶음 전체를 이번에 돌리지 않았다).

## 요약
- jar `forgestead.jar`(3.0.0-alpha.1, 17:03 빌드)를 8778 격리 기동으로 띄워, 묶음 가져오기·화면 스킬 등록·알림 끄기·내보내기 왕복(TC-041 ⑦의 SQLite 위 확인)을 끝까지 돌렸다.
- 앱을 정지하고 **DB 파일을 지우지 않은 채** 다시 기동한 뒤, 스킬 2개와 알림 끄기가 그대로이고 상태 API가 3.0.0-alpha.1, 설치 점검 「데이터베이스」가 정상·`sqlite 3.54.1`임을 확인했다. 정지 뒤 `-wal` 파일이 남지 않았다.
- `@core` 12 통과/1 실패(TC-024 390px, OI-58)와 TC-039 세션 시드(1440px 2 실패)는 같은 jar로 T-050 qa가 이미 돌렸고 그 뒤 앱 코드·jar 변경이 없어(jar 17:03, T-050 qa 17:13) 다시 돌리지 않았다.

## 화면 흐름
### TC-049-A 묶음 가져오기·스킬 등록·알림 끄기 → 내보내기 → 지우고 다시 가져오기 — 통과
1. [묶음 가져오기](./T-049-qa/artifacts/tasks-T-049-TC-049-A-묶음-가져-e7deb--끄기-→-내보내기-반영-→-지우고-다시-가져오기-chromium/01-bundle-imported.png) — 스킬 1개 + `messengerNotifyOff=[research]` 묶음을 확인 창으로 가져와 스킬 목록에 나타남
2. [화면 스킬 저장](./T-049-qa/artifacts/tasks-T-049-TC-049-A-묶음-가져-e7deb--끄기-→-내보내기-반영-→-지우고-다시-가져오기-chromium/02-ui-skill-saved.png) — 「+ 스킬 추가」 폼으로 둘째 스킬 저장
3. 내보내기(다운로드 파일) — 스킬 둘 모두와 `messengerNotifyOff=[research]` 포함을 단언
4. 묶음 스킬 삭제 + 알림 켜기 후 내보낸 묶음을 다시 가져오기 → [다시 나타남](./T-049-qa/artifacts/tasks-T-049-TC-049-A-묶음-가져-e7deb--끄기-→-내보내기-반영-→-지우고-다시-가져오기-chromium/03-reimported.png)
5. [메신저 카드](./T-049-qa/artifacts/tasks-T-049-TC-049-A-묶음-가져-e7deb--끄기-→-내보내기-반영-→-지우고-다시-가져오기-chromium/04-final-card-off.png) — research 꺼짐, 「2/3 켜짐」
- 기대 결과: 가져온 값이 SQLite에 저장돼 화면·API·내보내기에 반영 / 실제: 같음(콘솔 오류 0)

### TC-049-B 재기동 뒤 데이터 유지 — 통과 (DB 파일을 지우지 않고 다시 기동)
1. [메신저 카드](./T-049-qa-restart/artifacts/tasks-T-049-TC-049-B-재기동-뒤에도-스킬-둘과-알림-끄기가-그대로-설치-점검이-SQLite-chromium/01-card-off-after-restart.png) — research 꺼짐 유지, 「2/3 켜짐」
2. [플랫폼 화면](./T-049-qa-restart/artifacts/tasks-T-049-TC-049-B-재기동-뒤에도-스킬-둘과-알림-끄기가-그대로-설치-점검이-SQLite-chromium/02-skills-after-restart.png) — 스킬 둘 유지(설명 문구 포함), 버전 `v3.0.0-alpha.1`, 설치 점검 「데이터베이스 — sqlite 3.54.1 · 파일 forgestead.db」 정상
3. 내보내기에 스킬 둘·`messengerNotifyOff=[research]` 포함 단언, `/api/system/status` 200·version `3.0.0-alpha.1`
4. [정리 뒤](./T-049-qa-restart/artifacts/tasks-T-049-TC-049-B-재기동-뒤에도-스킬-둘과-알림-끄기가-그대로-설치-점검이-SQLite-chromium/03-cleaned.png) — 스킬 삭제·알림 켜기, 새로고침 뒤에도 서버 상태가 비어 있음
- 기대 결과: 재기동 뒤 데이터 유지 / 실제: 유지. 스크린샷의 로컬 경로는 `/api/system/**` 응답을 가로채 `<repo>`로 바꿨다(04 §8).

## 실패
없음

## 핵심 TC 묶음 결과
이번 실행에서 `@core` 전체는 돌리지 않았다. 판단 근거: 같은 jar로 T-050 qa가 직전에 돌렸고(12 통과, TC-024 390px 1 실패 = 기존 결함 OI-58, [T-050 qa 보고서](./T-050-e2e-sqlite-전환-qa.md)), 그 뒤 앱·jar 변경이 없다. 앱 메모리 여유가 적다는 요청도 고려했다. 핵심 묶음이 전부 통과하지 못했으므로 기준 기록은 갱신하지 않는다. 07 목록과 `@core` 일치 여부는 이번에 대조하지 않았다(T-050 qa 시점과 `e2e/core/` 변경 없음).

## 데이터
- 규모 가정: 이번 TC는 데이터 양이 아닌 저장 왕복·재기동 유지 확인이라 대량 seed를 쓰지 않았다(스킬 2개 + 알림 끄기 1개, 합성 이름 `qa-t049-*`). 대량·동시성은 개발 측 TC-042(NORMAL·FULL)이 맡고, qa는 다시 돌리지 않았다.
- 주입 경로: 앱 화면(묶음 가져오기 창·스킬 폼). 정리한 테스트 파일 없음(`e2e/tasks/T-048.spec.ts`는 T-048이 BOARD 완료 여부 미확인이라 그대로 둠).
- 재기동 확인용 보조 스크립트 `e2e/test-results/restart-app.sh`(git 제외): `start-app.sh`와 같은 환경으로 띄우되 DB 파일을 지우지 않는다. 격리 기동의 DB 초기화 줄 때문에 필요했다. 04 §8에 같은 방식이 필요하면 PM이 반영.

## 묶음 제안
없음

## 제안
- 04 §8 갱신은 T-050 qa 보고서의 항목 그대로(내장 DB·54329·pgdata → SQLite 파일, `QA_JAR` 기본 이름 `forgestead.jar`). 여기에 「재기동 유지 확인은 DB 파일을 지우지 않는 기동이 따로 필요하다」를 더할지 PM 판단.
- 이번에 확인하지 않은 것(지시서 완료 조건 중 qa 몫이 아닌 것): `.env`에 `DB_URL`이 있어도 기동하고 WARN 한 줄만 남는 동작(`start-app.sh`가 `DB_URL`을 unset해 이 경로로는 시험 불가), Linux podman TC-042. 앱 로그의 WARN 1건은 옛 설정 키(GITLAB_*) 안내로 T-049와 무관.
- 설치 점검 카드의 「작업 디렉터리」·「설정 파일」 안내가 로컬 경로를 그대로 보인다(공개 저장소 스크린샷 주의, 이미 04 §8의 가림 규칙 대상).

## 검증
- 로그(phase A, `@task:T-049-a`): `/c/Users/Public/Documents/ESTsoft/CreatorTemp/qa-run-20261207-172438-35611.log`
```
Running 1 test using 1 worker

  ✓  1 [chromium] › tasks\T-049.spec.ts:45:1 › TC-049-A 묶음 가져오기·스킬 등록·알림 끄기 → 내보내기 반영 → 지우고 다시 가져오기 @task:T-049-a (6.4s)

  1 passed (10.7s)
== down
QA PASS
```
- 로그(phase B, 재기동, `@task:T-049-b`): `/c/Users/Public/Documents/ESTsoft/CreatorTemp/qa-run-20261207-172530-35653.log`
```
Running 1 test using 1 worker

  ✓  1 [chromium] › tasks\T-049.spec.ts:90:1 › TC-049-B 재기동 뒤에도 스킬 둘과 알림 끄기가 그대로, 설치 점검이 SQLite @task:T-049-b (7.2s)

  1 passed (11.5s)
== down
QA PASS
```
(위 두 블록은 `qa-run.sh` 마지막 줄들이다. 각 실행은 출력이 짧아 20줄 전체가 아니라 `Running` 이후부터 붙였다. 앞부분은 `== up`·`== health`·`== test` 줄뿐이다.)
- 정리 확인: 8778 준비 확인 URL 닫힘(curl), `forgestead.db-wal` 0개(정지 뒤 체크포인트 정리), 컨테이너 사용 안 함, 8777 접촉 없음. 증거 폴더 `.gitignore`에 `trace.zip`·`app.log`·`report.json`.
