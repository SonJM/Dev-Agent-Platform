# T-051 QA 보고서 — 메인 앱 Spring Boot 4.2.x 올림
> 담당: qa (qa) · 2026-12-09 · 지시서: [T-051](../T-051-boot42-올림.md) · 설명서: [T-051-boot42-올림.md](./T-051-boot42-올림.md)

## 판정
**QA PASS.** 실패 0(변경 오류 0, 회귀 0, 기존 결함 0). 기준 기록: qa-baseline.md 2026-12-09 09:12(T-054) → 이번 실행으로 한 행 추가. 앱: `build/libs/forgestead.jar`(미커밋 작업 트리, 11:11 빌드), `/api/system/status`의 `version` = `3.0.0-alpha.4` 확인. 8778만 사용, 8777 미접촉.

## 요약
- 실행 4회(각각 앱 1개, 포트 8778): ① `@core` 13개 + TC-044 ①④·리다이렉트 + TC-041 ⑦ = 17 통과, ② TC-044 ③(.env)·⑤ 재기동 데이터 유지 = 3 통과, ③ 세션 시드 TC-039 = 9 통과.
- `/index.html`·`/admin.html`은 302 + 상대 `Location: …/messenger.html`로 가고, 브라우저에서 메신저 화면(「메신저 알림」 카드)에 도착한다.
- 모든 실행에서 skipped 0, 콘솔 오류 0. 정지 뒤 `-wal` 없음, 8778 닫힘.

## 화면 흐름
### TC-044 ①④ 앱 기동·API·다섯 화면 — 통과
1. [플랫폼 확인](./T-051-qa/artifacts/tasks-T-051-TC-044-1-statu-0ca96-sion-and-a-healthy-database-chromium/01-platform-after-api-checks.png) — status/doctor/platform 200 뒤 플랫폼 화면
2. [홈](./T-051-qa/artifacts/tasks-T-051-TC-044-4-five--aa01f-open-without-console-errors-chromium/01-screen-homehtml.png) → … → [플랫폼](./T-051-qa/artifacts/tasks-T-051-TC-044-4-five--aa01f-open-without-console-errors-chromium/05-screen-platformhtml.png) 다섯 화면 순서대로
- 기대: 셋 다 200·version alpha.4·doctor 「데이터베이스」 sqlite 정상 / 화면 다섯 콘솔 오류 0. 실제: 같음.

### TC-044 WebConfig 예전 경로 리다이렉트 — 통과
1. [/index.html 도착](./T-051-qa/artifacts/tasks-T-051-TC-044-WebConf-e23c6-ect-to-the-messenger-screen-chromium/01-arrived-indexhtml.png)
2. [/admin.html 도착](./T-051-qa/artifacts/tasks-T-051-TC-044-WebConf-e23c6-ect-to-the-messenger-screen-chromium/02-arrived-adminhtml.png) — 메신저 탭 활성, 연결 상태·메신저 알림 카드, 버전 v3.0.0-alpha.4
- 기대: 메신저로 리다이렉트 / 실제: 둘 다 302 → `/messenger.html`(상대 Location, PM 메모 ⑧과 일치), 도착 URL·화면 단언 통과.

### TC-044 ③ .env 읽기 — 통과
- 실행 전 격리 작업 디렉터리 `.env`에 `ISSUE_ENABLED=true`(start-app.sh가 내보내지 않는 키)를 넣고 기동 → `/api/issues-projects`의 `enabled`=true. [화면](./T-051-qa-restart-a/artifacts/tasks-T-051-TC-044-3-a-value-in-env-is-read-by-dotenv-chromium/01-agent-with-env-enabled.png). 실행 뒤 `.env`는 `false`로 원복.

### TC-044 ⑤ / TC-049 재기동 뒤 데이터 유지 — 통과
1. A: 묶음 가져오기·스킬 둘·알림 끄기 → [최종](./T-051-qa-restart-a/artifacts/tasks-T-049-TC-049-A-묶음-가져-e7deb--끄기-→-내보내기-반영-→-지우고-다시-가져오기-chromium/04-final-card-off.png)
2. 정지 → DB 삭제 없이 재기동(04 §8 보조 스크립트) → B: [카드 꺼짐 유지](./T-051-qa-restart-b/artifacts/tasks-T-049-TC-049-B-재기동-뒤에도-스킬-둘과-알림-끄기가-그대로-설치-점검이-SQLite-chromium/01-card-off-after-restart.png), [스킬 유지](./T-051-qa-restart-b/artifacts/tasks-T-049-TC-049-B-재기동-뒤에도-스킬-둘과-알림-끄기가-그대로-설치-점검이-SQLite-chromium/02-skills-after-restart.png), version alpha.4, doctor sqlite 정상
- 기대: 데이터 유지, 정지 뒤 `-wal` 없음 / 실제: 같음(정지 뒤 `forgestead.db`만 남음).

### TC-041 ⑦ 알림 끄기 → 내보내기 → 켜기 → 가져오기 — 통과
- [스크린샷 폴더](./T-051-qa/artifacts/tasks-T-048-TC-041-알림-끄기-→-내보내기-→-켜기-→-가져오기-→-다시-꺼짐-chromium/)

### TC-039 세션 시드(Diff 문법 강조) — 통과 9/9
- `ISSUE_ENABLED=true` + `GITHUB_API_URL=http://127.0.0.1:9`, `IssueSessions.java` 시드(sqlite-jdbc 3.54.1.0, jar에서 꺼냄). ⑨ 1440 라이트·다크 1440/1440, 390 390/390, 넘침 요소 0. [스크린샷](./T-051-qa-session/artifacts/)

## 실패
없음

## 핵심 TC 묶음 결과
| TC | 결과 | 비고 |
|---|---|---|
| TC-006 | 통과 | |
| TC-007 | 통과 | |
| TC-008 | 통과 | |
| TC-009 | 통과 | |
| TC-010 | 통과 | |
| TC-013(+014) | 통과 | |
| TC-023 | 통과 | |
| TC-024 | 통과(390·768·1440) | |
| TC-025 | 통과(3개) | |

전체 실행 시간: 실행 ① 1분 06초(상한 10분). 07 §8 묶음(TC-006·007·008·009·010·023·013·025·024)과 `@core` 테스트 13개가 TC 단위로 일치. 지시서 근거 TC 모두 실행, skipped 0(report.json 4개).

## 데이터
- 규모 가정: 이번 실행은 세션 시드(TC-039)만 합성 데이터(`e2e/seed/IssueSessions.java`, 04 §8), 나머지는 주입 없음(빈 SQLite). 주입 경로: 시드는 SQLite 파일에 SQL 직접, 그 외 앱 API.
- 시험 코드(e2e/): `e2e/tasks/T-051.spec.ts` 신규(`@task:T-051`, `@task:T-051-env`), `e2e/tasks/T-049.spec.ts`의 `EXPECTED_VERSION`을 `3.0.0-alpha.1` → `3.0.0-alpha.4`로 갱신(버전 기대값, 단언 약화 아님). 지운 테스트 파일 없음. 재기동용 보조 스크립트 `e2e/test-results/restart-app.sh`(git 제외).
- 증거 폴더: `T-051-qa`, `T-051-qa-restart-a`, `T-051-qa-restart-b`, `T-051-qa-session`(각 `.gitignore`로 `trace.zip`·`app.log`·`report.json` 제외 — 이 파일들에는 홈 경로가 있다).

## 묶음 제안
없음

## 제안
- 04 §8 / 07 TC-044: ③(`.env` 읽기)은 `.env`에 `ISSUE_ENABLED=true`를 넣고 `/api/issues-projects`의 `enabled`로 확인한다(start-app.sh가 내보내지 않는 키). 이 방법의 시험 코드가 `e2e/tasks/T-051.spec.ts`에 있다.
- 재기동 보조 스크립트를 저장소에 둘지(`QA_KEEP_DB=1`)는 04 §8에 이미 열린 질문 — T-049 qa 때와 같다.

## 검증
- 로그(실행 ①): `/c/Users/Public/Documents/ESTsoft/CreatorTemp/qa-run-20261209-112101-43921.log`
```
  ✓   2 [chromium] › core\bundle-import.spec.ts:23:1 › TC-025 stdio MCP 묶음: 확인 창·체크 전 비활성·취소 시 저장 없음·체크 후 저장 @core (3.8s)
  ✓   3 [chromium] › core\bundle-import.spec.ts:72:1 › TC-025 stdio 없는 묶음(스킬 1개): 경고 없이 항목 수만, 가져오면 스킬 반영 @core (2.4s)
  ✓   4 [chromium] › core\bundle-import.spec.ts:107:1 › TC-025 390px: 확인 창 가로 넘침 0, 버튼이 보인다 @core (1.7s)
  ✓   5 [chromium] › core\empty-states.spec.ts:5:1 › TC-010 세션·스레드가 없을 때 에이전트·리서치 탭이 빈 상태 안내를 보인다 @core (1.4s)
  ✓   6 [chromium] › core\narrow-topbar.spec.ts:22:1 › TC-024 390px: 다섯 화면 가로 넘침 없음, 탭 아이콘 이동, 종 버튼 알림함 @core (7.8s)
  ✓   7 [chromium] › core\narrow-topbar.spec.ts:81:3 › TC-024 768px: 상단바 기존 모양 유지(탭 이름 보임, 한 줄) @core (1.3s)
  ✓   8 [chromium] › core\narrow-topbar.spec.ts:81:3 › TC-024 1440px: 상단바 기존 모양 유지(탭 이름 보임, 한 줄) @core (1.5s)
  ✓   9 [chromium] › core\notifications.spec.ts:5:1 › TC-009 알림함을 열면 시작 알림이 보이고 읽음 뒤 배지가 사라진다 @core (2.0s)
  ✓  10 [chromium] › core\removed-features.spec.ts:72:1 › TC-013 제거 대상 요소·API가 되살아나지 않고 남은 화면이 정상 동작한다 (+ TC-014 제거 API 404) @core (4.1s)
  ✓  11 [chromium] › core\routine-crud.spec.ts:5:1 › TC-008 리서치에서 루틴을 등록하고 삭제한다(예약 전이라 실행되지 않음) @core (2.2s)
  ✓  12 [chromium] › core\shell-tabs.spec.ts:17:1 › TC-006 홈에서 다섯 탭을 차례로 이동한다 @core (3.8s)
  ✓  13 [chromium] › core\skill-crud.spec.ts:5:1 › TC-007 플랫폼에서 스킬을 등록하고 삭제한다 @core (3.2s)
  ✓  14 [chromium] › tasks\T-048.spec.ts:26:1 › TC-041 알림 끄기 → 내보내기 → 켜기 → 가져오기 → 다시 꺼짐 @task:T-048 (5.0s)
  ✓  15 [chromium] › tasks\T-051.spec.ts:9:1 › TC-044 (1) status, doctor, platform answer 200 with the expected version and a healthy database @task:T-051 (4.5s)
  ✓  16 [chromium] › tasks\T-051.spec.ts:29:1 › TC-044 (4) five screens open without console errors @task:T-051 (5.2s)
  ✓  17 [chromium] › tasks\T-051.spec.ts:41:1 › TC-044 WebConfig legacy paths redirect to the messenger screen @task:T-051 (1.3s)

  17 passed (1.1m)
== down
QA PASS
```
- 실행 ②(a: 2 passed, b: 1 passed)·③(세션 시드: 9 passed)의 마지막 줄도 모두 `QA PASS`.
- 정리 확인: 8778 `curl` 응답 없음(닫힘), `forgestead.jar` 프로세스 0, 정지 뒤 `-wal` 없음. 컨테이너 기반 아님.
