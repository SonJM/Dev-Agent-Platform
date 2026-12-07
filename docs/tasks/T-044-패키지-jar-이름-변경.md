# T-044. 패키지·jar 이름 변경 — 스크립트 단독 커밋

```
id: T-044
담당: backend-dev (backend-dev)
상태: 완료
depends: [T-043]
병렬: 불가            # 저장소 전체를 치환한다. T-043 완료 뒤, 다른 진행 작업이 없을 때 단독으로(T-045가 진행 중이면 끝나거나 보류된 뒤)
충돌: [T-043]         # build.gradle·README.md·CLAUDE.md
관련 제안: P-001
Redmine 일감: 없음
Figma 반영: 아니오
유형: 구현
QA 확인: 아니오       # 이름만 바뀌고 동작은 같다. 배선은 기동 확인(/api/system/status 200)으로 본다
DB 접속: 없음
대상: -
대상 저장소: -
클러스터 접속: 없음
수집 자료: -
작성: 2026-12-04
```

## 목적
Java 패키지를 `io.github.forgestead`로, `group`과 jar 이름을 `forgestead`로 바꾸는 일을 **저장소에 둔 멱등 스크립트**로 하고, 그 결과만 담은 단독 커밋을 만들 수 있게 한다 — 최종 합치기 때 조직 저장소에서 같은 스크립트를 먼저 돌려 이름 차이 충돌을 없앤다(P-001 §3.5).

## 근거
이 위치만 읽으면 착수할 수 있어야 한다.
- 결정: [P-001 §3.3](../proposals/P-001-linux-오픈소스-배포.md) D-1(패키지 `io.github.forgestead`, 하위 패키지는 바로 아래 — 「D-1 하위 패키지」 근거 ③ 접두어 한 번 치환)·D-2(배포 이름 `forgestead`), §3.4 순서 2 ①-b(커밋 순서·버전 2.7.5·비밀값이 나왔으면 키 교체 뒤 착수), §3.5 규칙 1·2(실행 때 파일을 찾음·멱등·다른 수정 섞지 않음), §3.6 T-044 행
- 요구사항: `FR-703`(배포·명령 이름 `forgestead`, [01 §4.7](../01-requirements.md))
- 아키텍처: [02 §4.2 D-17](../02-architecture.md) 이름·라이선스·저장소
- 미결: `OI-63`(바꾸지 않는 이름 — 환경변수 접두어 `DEV_AGENT_*`·로그 `logs/dev-agent.log`·unit `dev-agent.service`·화면 표시 이름 「Dev Agent」·진입 클래스 이름·데이터 경로) ([00 미결 사항](../00-INDEX.md))
- 구조·규약: [04 §1](../04-project-structure.md)(`tools/`, jar `build/libs/forgestead.jar`), [04 §4](../04-project-structure.md)(이름 변경은 `tools/` 스크립트로만, 그 커밋에 다른 수정 금지), [04 §5](../04-project-structure.md)(버전 2.7.5는 이름 변경 커밋과 따로), [04 §8](../04-project-structure.md)(격리 기동 `e2e/scripts/start-app.sh`)
- 선행 결과: [results/T-043-공개-전-검사-apache-전환.md](./results/T-043-공개-전-검사-apache-전환.md) — `--history`에 비밀값이 있었으면 사용자의 키 교체가 끝났는지 메인 세션이 확인한 뒤 착수

## 관련 코드 경로
- 신규: `tools/rename-package.sh`
- 수정(스크립트가 바꿈): `src/main/java/**`·`src/test/java/**`(디렉터리 이동 포함), `e2e/seed/**`, `src/main/resources/**`(설정·매퍼·로그 설정의 패키지 이름), `build.gradle`·`settings.gradle`(`group`, jar 이름을 정하는 설정), jar 이름을 가리키는 `deploy/**`·`e2e/scripts/**`·README·CLAUDE.md 등
- 참고: `build.gradle`의 `group`과 진입 클래스(`@SpringBootApplication`)의 `package` 선언 — 옛 이름의 출처

## 범위
1. **`tools/rename-package.sh`**(bash, Git Bash·Linux 공통)를 만든다. 조건:
   - **옛 이름을 스크립트에 쓰지 않는다**(공개 저장소 — 옛 패키지에 개인 계정 이름이 들어 있다). 실행 때 저장소에서 읽는다: 옛 패키지 = `src/main/java`에서 `@SpringBootApplication` 클래스의 `package` 선언, 옛 group = `build.gradle`의 `group`. 새 이름 `io.github.forgestead`(패키지·group)와 `forgestead`(jar)는 스크립트에 상수로 둔다.
   - **바꿀 파일은 실행 때 찾는다**: `git ls-files`(+ 추적 안 된 비무시 파일)에서 이진 파일을 빼고, **`docs/`와 `spike/`는 제외**한다. 파일 목록을 고정하지 않는다(조직 저장소에만 있는 파일도 바뀌게).
   - 바꾸는 것: 옛 패키지의 점 표기(`package`·`import`·문자열·설정 키·매퍼 namespace·로그 설정 등)와 경로 표기(`/` 구분) → `io.github.forgestead` / `io/github/forgestead`. 옛 패키지 디렉터리는 `git mv`로 새 경로로 옮긴다(`src/main/java`·`src/test/java`·`e2e/seed` 등 찾은 곳 모두, 이력 보존). `group` → `io.github.forgestead`. jar 이름: jar 이름을 정하는 빌드 설정 한 곳과 `dev-agent.jar` 문자열 → `forgestead`/`forgestead.jar`. 설명 문장 속 jar 이름 표기(예: CLAUDE.md 머리의 "jar 이름 `dev-agent`")도 스크립트 규칙으로 바꾼다 — **손으로 고치지 않는다**(같은 결과를 조직 저장소에서 재현해야 한다).
   - 바꾸지 않는 것(OI-63): `DEV_AGENT_` 환경변수, `dev-agent.log`, `dev-agent.service`(unit 이름), 「Dev Agent」 표시 이름, 진입 클래스 이름, 데이터·설정 경로 이름, 그 밖에 `dev-agent.jar`가 아닌 `dev-agent` 낱말.
   - **멱등**: 이미 바뀐 저장소에서 다시 돌리면 변경 0으로 끝난다(옛 패키지가 이미 `io.github.forgestead`면 패키지 단계는 건너뜀). 끝에 `docs/`·`spike/` 밖에 옛 패키지·옛 group·`dev-agent.jar`가 남아 있으면 위치(`파일:줄`)만 출력하고 종료 코드 1. 깨끗하면 마지막 줄 `RENAME OK`.
   - 출력에 옛 이름 값을 쓰지 않는다(바꾼 파일 수·이동한 디렉터리 수·위치만).
2. 스크립트를 실행하고, 결과가 빌드·시험·기동을 통과하는지 확인한다. 실패하면 **스크립트를 고쳐** 다시 돌린다(작업 트리를 되돌린 뒤 — 결과 파일을 손으로 고치지 않는다).
3. **커밋은 하지 않는다.** 작업 트리를 "스크립트 추가 + 스크립트 실행 결과"만 있는 상태로 두고, 설명서에 메인 세션이 할 커밋 순서를 적는다: ① `tools/rename-package.sh`만 → ② 스크립트 실행 결과(`docs/` 제외, 다른 수정 없음) → ③ `build.gradle` 버전 2.7.5 한 줄(메인 세션). 이 작업에서는 버전을 올리지 않는다.
4. 설명서에 **서버 반영 때 할 일**을 적는다: 새 jar 이름으로 올리기, unit의 jar 경로(unit 이름은 그대로), 옛 jar 정리 — 서버 주소·계정·경로 값은 쓰지 않는다(`<설치 경로>` 같은 자리표시자).

## 범위 밖
- 환경변수 접두어·로그·unit·화면 표시 이름·진입 클래스 이름·데이터 경로(OI-63, ④에서 정함)
- `docs/`(설명서·이 지시서의 검증 증거·상태 제외 — 문서의 패키지·jar 표기는 PM이 고친다), `spike/`
- 이름과 무관한 수정(리팩터링·정리·버전 올림 — 단독 커밋 규칙 §3.5 규칙 2)
- 조직 저장소(remote 추가·fetch·push 모두 하지 않는다), 커밋·푸시

## 완료 조건
측정 가능하게 쓴다. PM 검수 기준이다.
- [ ] `tools/rename-package.sh`에 옛 패키지·옛 group 값(계정 이름)이 없다
- [ ] `bash tools/rename-package.sh`가 `RENAME OK`로 끝나고, **한 번 더 돌려도** `git status --porcelain`과 `git diff` 결과가 같다(멱등)
- [ ] `docs/`·`spike/` 밖에서 옛 group(HEAD의 `build.gradle` 기준)·`dev-agent.jar` 일치가 0줄이다
- [ ] `DEV_AGENT_`·`dev-agent.log`·`dev-agent.service`·`Dev Agent`의 등장 횟수가 HEAD와 작업 트리에서 같다(`docs/`·`spike/` 제외)
- [ ] `./gradlew.bat clean test bootJar` 통과(실패 0), 산출물이 `build/libs/forgestead.jar`이다
- [ ] 새 jar로 8778 격리 기동(04 §8 `e2e/scripts/start-app.sh`) 뒤 **`/api/system/status` 200**, 응답 version 2.7.4 — 패키지 스캔·매퍼 배선 확인. 기동 실패면 `logs/` 끝의 `Caused by`를 보고 스크립트를 고친다
- [ ] 작업 트리 변경이 스크립트 추가 + 스크립트 결과 + `docs/`의 설명서·이 지시서뿐이다(버전 그대로, 손 수정 없음)
- [ ] 명세(04·P-001)와 실제가 다르면 응답에 보고했다
- [ ] 변경 설명서(`docs/tasks/results/T-044-패키지-jar-이름-변경.md`)가 그림(옛 이름 읽기 → 파일 찾기 → 치환·`git mv` → 남은 것 검사 흐름)·설명과 함께 있고, 바꾼 파일 수·이동한 디렉터리, 커밋 순서 ①~③, 서버 반영 때 할 일, 조직 저장소에서 돌리는 방법(합칠 때)을 적었다

## 변경 설명서
개발 에이전트가 작성: [results/T-044-패키지-jar-이름-변경.md](./results/T-044-패키지-jar-이름-변경.md)

## 검증 명령
```bash
# 저장소 루트에서 (Git Bash)
bash tools/rename-package.sh | tail -1
s1=$(git status --porcelain; git diff HEAD | sha1sum); bash tools/rename-package.sh | tail -1; s2=$(git status --porcelain; git diff HEAD | sha1sum); [ "$s1" = "$s2" ] && echo IDEMPOTENT
old=$(git show HEAD:build.gradle | sed -nE "s/^group *= *['\"]([^'\"]+)['\"].*/\1/p")
echo "OLD-NAME-LINES=$(git grep -n -I -F -e "$old" -e 'dev-agent.jar' -- . ':!docs' ':!spike' | wc -l)"
git grep -n -I -F -e "$old" -e 'dev-agent.jar' -- . ':!docs' ':!spike' | cut -d: -f1,2 | head -20
for p in DEV_AGENT_ dev-agent.log dev-agent.service 'Dev Agent'; do a=$(git grep -o -F "$p" HEAD -- . ':!docs' ':!spike' | wc -l); b=$(git grep -o -F "$p" -- . ':!docs' ':!spike' | wc -l); echo "$p HEAD=$a NOW=$b"; done
./gradlew.bat clean test bootJar
ls build/libs/
bash e2e/scripts/start-app.sh && curl -s -o /dev/null -w '%{http_code}\n' http://localhost:8778/api/system/status; bash e2e/scripts/stop-app.sh
git status --porcelain | grep -v '^R ' | head -20
```

## 검증 증거
개발 에이전트가 작성: 실행한 명령, 결과 요약(통과/실패 수), 일시. 옛 이름 값은 적지 않는다(개수·위치만).

- 일시: 2026-12-07 14:25
- 명령: 지시서 검증 명령 전체(rename-package.sh 2회, 옛 이름 grep, 보존 이름 개수 비교, gradlew.bat clean test bootJar, start-app.sh 기동 후 status 확인)
- 결과: RENAME OK·IDEMPOTENT, OLD-NAME-LINES=0, 보존 이름 4종 HEAD=NOW(29/11/7/32), 테스트 441개 실패 0, forgestead.jar 생성, 8778 /api/system/status 200 version 2.7.4
- 변경 설명서: [results/T-044-패키지-jar-이름-변경.md](./results/T-044-패키지-jar-이름-변경.md)

## 이력
| 일자 | 상태 | 내용 |
|---|---|---|
| 2026-12-04 | 대기 | PM 작성(P-001 §3.6). 스크립트는 `tools/`, 멱등, 바꿀 파일을 실행 때 찾음(`docs/`·`spike/` 제외), 옛 이름을 스크립트에 쓰지 않음. OI-63 이름 유지. 커밋은 메인 세션이 ①스크립트 → ②결과 → ③2.7.5 순. 리뷰 없음(PM 검수, 배선은 기동 확인) |
| 2026-12-04 | 대기 | **PM — 착수 조건 정리(T-043·T-045 검수 뒤).** 모두 충족돼야 착수: ① T-043 `--history` 결과를 PM이 받아 T-043이 `완료` — FAIL이면 사용자의 키 교체가 끝났다고 메인 세션이 확인 ② 메인 세션이 T-043·T-045 결과를 커밋해 **작업 트리가 깨끗**(`git status --porcelain` 빈 출력 — 이 작업의 멱등 확인과 「결과만 담은 커밋」에 다른 변경이 섞이지 않게) ③ 그 커밋에 `.gitignore` 26행 `tools/` → `tools/*` + `!tools/*.sh` 반영(그래야 `tools/rename-package.sh`가 `git status`에 보이고 커밋된다) ④ 진행 중 다른 작업 없음(T-045 완료로 충족). OI-71(이력 메일)·OI-70(Boot 버전)은 착수 조건이 아니다 |
| 2026-12-07 | 완료 | **PM 검수 완료**(커밋 3d583eb·4d51fbf·8293d02 뒤 PM 재실행). 지시서 변조 없음(PM 작성본 대비 상태·검증 증거만). ① 스크립트에 옛 패키지·group·계정 이름 0건(`git grep`) ② 커밋 4d51fbf = 162 files 476+/476-, `build.gradle`은 group·`archiveFileName`만, 8293d02는 version 한 줄 ③ `docs/`·`spike/` 밖 옛 group·옛 패키지·`dev-agent.jar` 0줄 ④ 보존 이름(T-043 시점 46fd65d 대비 HEAD) `dev-agent.log` 11/11·`dev-agent.service` 7/7·`Dev Agent` 32/32, `DEV_AGENT_` 29→30은 스크립트 자신의 보존 목록 1건(스크립트 밖 동일) ⑤ `gradlew.bat clean test bootJar` rc=0, 441개 실패·오류·건너뜀 0, `build/libs/`에 `forgestead.jar`만 ⑥ 8778 격리 기동 `/api/system/status` 200, version 2.7.5(③ 커밋 반영 뒤라 2.7.5가 맞음), stop-app.sh 정리, 8777 미접촉 ⑦ CLAUDE.md 패키지·jar 표기 스크립트로 바뀜(머리 「패키지 `io.github.forgestead`, jar 이름 `forgestead`」, `build/libs/forgestead.jar` 3곳), 남은 옛 표기 0. 참고: 검증 명령의 `start-app.sh && curl`은 `start-app.sh`가 `exec java`로 끝나지 않아 다음 명령에 닿지 않는다 — 백그라운드 실행 뒤 조회로 대신했다(T-049부터 고친 형태로 씀). 설명서 제안 ① 스크립트 1분 47초 → 기각(조직 저장소 합칠 때 한 번만 돈다, 기능 영향 없음) ② 진입 클래스·로거 이름 → OI-63 그대로. 서버 반영(jar 경로)은 BOARD 「서버 반영 단계」(T-048 2.7.6과 한 번에) |
