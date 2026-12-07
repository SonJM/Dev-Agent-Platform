# T-044 변경 설명서 — 패키지·jar 이름 변경 (스크립트 단독)

> 담당: backend-dev (backend-dev) · 2026-12-07 · 지시서: [T-044](../T-044-패키지-jar-이름-변경.md)

## 요약
- 패키지·group·jar 이름 변경을 저장소에 둔 멱등 스크립트 `tools/rename-package.sh`로 만들고 한 번 실행했다(P-001 D-1·D-2, FR-703).
- 옛 이름은 스크립트에 없고 실행 때 `@SpringBootApplication` 클래스의 `package`와 `build.gradle`의 `group`에서 읽는다.
- 결과: 패키지 `io.github.forgestead`(하위 패키지는 바로 아래), group 같음, jar `build/libs/forgestead.jar`. 빌드·시험·기동 통과, 버전은 2.7.4 그대로.

## 그림
### 그림 1. 스크립트 흐름
```mermaid
flowchart TD
  A["옛 이름 읽기: 진입 클래스 package, build.gradle group"] --> B{"옛 패키지 = 새 패키지?"}
  B -- 예 --> E
  B -- 아니오 --> C["파일 찾기: git ls-files + 추적 안 된 비무시, 텍스트만, docs/ spike/ 제외"]
  C --> D["옛 패키지 디렉터리 git mv"]
  D --> E["내용 치환: 패키지 점·슬래시, group, jar 파일 이름, 'jar 이름' 표기"]
  E --> F{"docs/ spike/ 밖에 옛 이름 남음?"}
  F -- 예 --> G["파일:줄 출력, 종료 코드 1"]
  F -- 아니오 --> H["RENAME OK"]
```
패키지와 group이 이미 새 이름이면 이동·치환 단계를 건너뛰어 변경 0으로 끝난다(멱등). 출력은 바꾼 파일 수·이동한 디렉터리 수·남은 위치뿐이고 옛 이름 값은 내지 않는다. 스크립트 자신·`docs/`·`spike/`는 대상에서 빠진다. 파일 목록은 고정하지 않고 실행 때 찾는다.

## 파일 지도
| 파일 | 추가/수정 | 역할 (한 줄) |
|---|---|---|
| `tools/rename-package.sh` | 추가 | 이름 변경 스크립트 |
| `src/main/java/io/github/forgestead/**` (99개 중 이동분) | 이동+수정 | 옛 패키지 디렉터리를 git mv, package·import 치환 |
| `src/test/java/io/github/forgestead/**` | 이동+수정 | 시험 소스 동일 |
| `src/main/resources/application.yml` | 수정 | 로그 레벨 등의 패키지 이름 |
| `build.gradle` | 수정 | group, `archiveFileName` → `forgestead.jar` (버전은 그대로) |
| `CLAUDE.md`, `README.md`, `THIRD-PARTY-NOTICES.md`, `deploy/README.md`, `deploy/smoke/server-smoke.sh`, `deploy/systemd/dev-agent.service`, `e2e/scripts/start-app.sh` | 수정 | jar 이름 표기(·CLAUDE.md는 패키지 표기도) |

수치: 바꾼 파일 162개, 이동한 디렉터리 2개(main·test). 두 번째 실행은 `files changed: 0, directories moved: 0`. `settings.gradle`의 `rootProject.name`은 `dev-agent.jar`가 아닌 낱말이라 OI-63대로 그대로다.

## 주요 결정
| 결정 | 이유 | 검토한 대안 |
|---|---|---|
| 새 패키지는 옛 패키지 전체(`…lib계정.devagent`)를 `io.github.forgestead`로 치환, 하위는 바로 아래 | D-1 근거 ③ 접두어 한 번 치환 | `io.github.forgestead.devagent` 유지(미채택) |
| 파일 목록을 한 번에 걸러(`grep -zv`·`xargs grep -Il`) 처리 | 첫 버전은 파일마다 프로세스를 띄워 Windows에서 수 분 넘게 걸려 중단 | 파일별 루프(폐기, 트리 변경 전에 중단해 흔적 없음) |
| 「jar 이름 `…`」 문장 표기도 스크립트 규칙으로 | 조직 저장소에서 같은 결과를 재현해야 해서 손 수정 금지 | 수작업(금지) |
| 스크립트에 옛 jar 문자열을 이어 붙여 표기 | 자기 자신이 남은 이름 검사에 걸리지 않게 | 자기 제외만 사용 |

## 지시서 밖 추가
없음

## 제안
- 스크립트가 Windows Git Bash에서 약 2분 걸린다(파일 1,300여 개). 기능에는 영향 없음, 필요하면 개선 지시서로.
- 진입 클래스 이름 `DevAgentApplication`과 로그 로거 이름 표기(`[dev-agent]`)는 OI-63 대로 남아 있다(④에서 결정).

## 검증
- 검증 명령 결과: `RENAME OK`, 재실행 `IDEMPOTENT`, `OLD-NAME-LINES=0`, `DEV_AGENT_ 29/29`·`dev-agent.log 11/11`·`dev-agent.service 7/7`·`Dev Agent 32/32`(HEAD/작업 트리 동일).
- `gradlew.bat clean test bootJar` 통과: 테스트 441개, 실패 0·오류 0·건너뜀 0, 산출물 `build/libs/forgestead.jar`.
- 8778 격리 기동(`e2e/scripts/start-app.sh`): `/api/system/status` HTTP 200, version 2.7.4(패키지 스캔·매퍼 배선 정상). stop-app.sh로 정리, 8777은 건드리지 않음.
- security-scan(`tools/rename-package.sh` 대상): 비밀값·계정 이름·주소 없음, eval 없음, 외부 입력 없음 → 0 Critical / 0 Major / 0 Minor. 작업 트리(`docs/`·`spike/` 제외)에서 옛 계정 이름 일치 0줄.

## 메인 세션 커밋 순서
1. `tools/rename-package.sh` 만(`git add tools/rename-package.sh`)
2. 스크립트 실행 결과: 나머지 전부(`src/`, `build.gradle`, `CLAUDE.md`, `README.md`, `THIRD-PARTY-NOTICES.md`, `deploy/`, `e2e/scripts/start-app.sh`). 이동분은 `git mv`로 이미 스테이징돼 있다. 수작업 변경은 없다. `docs/`의 이 설명서·지시서는 ①~③과 별개로(또는 ③에 함께).
3. `build.gradle` 버전 `2.7.4` → `2.7.5` 한 줄(메인 세션, 이 작업에서는 올리지 않음)

주의: ②에서 `build.gradle`에는 group·jar 이름만 바뀌어 있다. ③은 그 위에 버전 한 줄만 올린다.

## 서버 반영 때 할 일
- 새 jar(`forgestead.jar`)를 `<설치 경로>`에 올린다.
- unit 파일(`dev-agent.service`, unit 이름은 그대로)의 `ExecStart` jar 경로를 `<설치 경로>/forgestead.jar`로 고치고 `daemon-reload` 후 재시작(이슈 세션이 대기 상태일 때만).
- 확인 후 옛 jar와 `.prev` 보관본을 정리한다.

## 조직 저장소에서 돌리는 방법(합칠 때)
조직 저장소 작업 트리를 깨끗하게 한 뒤 이 저장소의 `tools/rename-package.sh`를 복사해 `bash tools/rename-package.sh`를 먼저 실행하고 `RENAME OK`를 확인한 다음 커밋한다. 옛 이름은 그 저장소에서 읽으므로 이름 차이 충돌이 생기지 않는다. 종료 코드 1이면 출력된 `파일:줄`을 확인한다.
