# T-043 변경 설명서 — 공개 전 검사·Apache-2.0 전환

> 담당: backend-dev (backend-dev) · 2026-12-04 · 지시서: [T-043](../T-043-공개-전-검사-apache-전환.md)

## 요약
공개 전 검사 스크립트 `tools/public-check.sh` 를 만들고 작업 트리·docs·이력을 검사했다(NFR-602, P-001 §3.4 ①-a).
라이선스를 Apache-2.0 으로 바꾸고 `NOTICE`·`THIRD-PARTY-NOTICES.md` 를 추가해 jar 의 `META-INF/` 에 넣었다.
작업 트리 검사는 PASS(0건). 이력 검사는 gitleaks 가 없어 SKIP(아래 `사용자가 할 일`).

## 그림
### 그림 1. public-check.sh 흐름
```mermaid
sequenceDiagram
  participant U as 실행자
  participant S as public-check.sh
  participant G as git 로그·설정·환경
  participant T as 작업 트리(git grep)
  participant L as gitleaks
  U->>S: 기본 / --docs / --history
  alt --history
    S->>L: gitleaks git --redact (보고서는 mktemp 폴더)
    alt gitleaks 없음
      S-->>U: HISTORY-CHECK SKIP (종료 코드 2)
    else 있음
      L-->>S: 보고서
      S-->>U: 커밋 · 파일 · 규칙 이름, PASS 또는 FAIL n건
    end
  else 기본 / --docs
    S->>G: 작성자·메일·remote 소유자·홈 경로 수집(메모리·임시 파일만)
    S->>T: 검색어와 IPv4·ts.net·홈 경로 정규식으로 검색(기본은 docs 제외, --docs 는 docs 만)
    T-->>S: 파일:줄 목록
    S-->>U: 파일:줄 [종류], PASS/FAIL (--docs 는 목록만)
  end
```
검색어는 실행 때 얻어 임시 폴더에만 두고 종료 때 지운다. 출력에는 위치와 종류만 나온다.
`group` 값이 든 줄(옛 패키지)은 판정에서 빼고 개수만 센다. `spike/` 줄은 따로 표시하고 판정에서 뺀다.
한 검색어의 일치가 20줄을 넘으면 단어 경계로 바꾸고, 그래도 넘으면 제외하고 개수만 출력한다.

## 파일 지도
| 파일 | 추가/수정 | 역할 (한 줄) |
|---|---|---|
| `tools/public-check.sh` | 추가 | 공개 전 검사(기본·--docs·--history). 주의: `.gitignore:26` 의 `tools/` 규칙에 걸려 git 에 잡히지 않음 |
| `LICENSE` | 수정 | MIT → Apache-2.0 공식 원문(diff 0줄) |
| `NOTICE` | 추가 | Forgestead, Copyright 2026 The Forgestead Authors |
| `THIRD-PARTY-NOTICES.md` | 추가 | runtimeClasspath 25개 group 표, highlight.js BSD-3 전문, PostgreSQL License |
| `build.gradle` | 수정 | bootJar 가 세 고지 파일을 `META-INF/` 에 포함(그 외 변경 없음) |
| `README.md` | 수정 | 라이선스 절을 Apache-2.0 과 세 파일 링크로 |
| `CLAUDE.md` | 수정 | OI-59 두 줄(Draft MR(→develop), develop 기준→develop MR)을 기본 브랜치·Draft PR 로 |
| `src/test/java/.../config/AccessControlFilterTest.java` | 수정 | 시험용 도메인 `*.ts.net` 자리표시자 → `host.example.com`(2줄, 동작 무관: src/main 에 ts.net 참조 없음) |

## 주요 결정
| 결정 | 이유 | 검토한 대안 |
|---|---|---|
| 검색어를 임시 폴더에 두고 git grep 로 검색 | 값을 파일·출력에 남기지 않음 | 스크립트에 하드코딩(금지) |
| 시험의 ts.net 자리표시자를 example.com 으로 | 규칙이 `*.ts.net` 형태를 막음, 값은 이미 중립 | 스크립트에서 example.ts.net 예외(규칙 약화) |
| OI-59: README 와 코드가 일치 확인 후 수정 | `application.yml` convention 주석, `GitRunner` 주석, `IssueAgentService:1581`(`prBase = p.defaultBranch()`) 모두 기본 브랜치 기준 | — |
| `.gitignore` 는 건드리지 않음 | 지시서 범위 밖 | `!tools/public-check.sh` 추가 → 제안 |
| gitleaks 설치 시도는 중단 | 바이너리 내려받기가 실행 환경 권한에서 거부됨, 우회하지 않음 | — |

## 지시서 밖 추가
없음.

## 제안
- `.gitignore` 26행 `tools/` 때문에 `tools/public-check.sh` 가 추적되지 않는다. 커밋하려면 `.gitignore` 에 예외(`!tools/` 후 필요한 것만 무시하거나 `git add -f`)가 필요하다. PM 판단.
- `THIRD-PARTY-NOTICES.md` 의 "확인 필요" 항목 확정은 Gradle 라이선스 플러그인 없이는 수작업이다(범위 밖, 추가하지 않음).
- 명세(01·02·P-001)와 실제의 불일치: 없음. 단, 지시서는 "MR" 외 남는 `MR`·`develop` 줄을 보고하라 했으나 CLAUDE.md 에 남은 줄은 없다(grep 0건).

## 검증
- 검증 명령 결과
  - `./gradlew.bat test bootJar` 통과(exit 0, 실패 테스트 0). 이후 시험 파일 2줄 수정 뒤 `AccessControlFilterTest` 재실행 통과(11건, 실패 0)
  - jar `META-INF/` 에 LICENSE·NOTICE·THIRD-PARTY-NOTICES.md 3개 있음
  - LICENSE: `diff --strip-trailing-cr` 공식 원문과 0줄 → LICENSE-SAME
  - NOTICE 2행에 저작권 문구, `NO-MR`, `NO-MIT`(README·CLAUDE.md·package.json 대상)
- `bash tools/public-check.sh`: 처음 FAIL 2건(AccessControlFilterTest.java:16, :67 [주소]) → 고친 뒤 `PUBLIC-CHECK PASS (0건)`. 부가 출력: `[옛 패키지 — T-044] 448줄`, 일반 낱말 제외 검색어 2개, spike/ 별도 1건(`spike/native/build.gradle:23` [주소], 판정 제외, T-045 영역이라 건드리지 않음)
- `--docs` 위치 목록(3건, 고치지 않음, PM ①-c 용):
  - `docs/00-INDEX.md:161` [주소]
  - `docs/proposals/P-001-linux-오픈소스-배포.md:77` [주소]
  - `docs/tasks/T-043-공개-전-검사-apache-전환.md:42` [계정]
  - `[옛 패키지 — T-044] 5줄`
- `--history`: `HISTORY-CHECK SKIP (gitleaks 없음)` 종료 코드 2. 비밀값 검사는 아직 안 됐다.
  - **(PM 검수 기록, 2026-12-07)** gitleaks 8.30.1 설치 뒤 메인 세션 실행과 PM 재실행 모두 `HISTORY-CHECK PASS (0건)` 종료 코드 0 — 건별 목록 없음(91개 커밋 검사, 발견 0). 키 교체 대상 없음.
- 이력 작성자 표기: 전체 89커밋 중 noreply 가 아닌 작성자 메일 16개 커밋, 커미터 메일 13개 커밋(수정 불가).
- THIRD-PARTY 대조: `dependencies --configuration runtimeClasspath` 의 group 25개를 표 25행과 대조해 누락 0(jackson 3개 group 은 한 행). "(확인 필요)"(POM 에 라이선스 표기 없음): logback, jackson datatype·module, commons-codec, commons-io, commons-compress·lang3, mybatis 3종, slf4j.
- 테스트: 신규 테스트 없음(스크립트·문서·고지). 커버리지 변화 없음.
- security-scan: 변경 범위에서 하드코딩 비밀값·인젝션 패턴 0건. 스크립트는 값 출력을 하지 않는다.

## 사용자가 할 일
- 이력 검사(`--history`)를 아직 못 했다. gitleaks 를 저장소 밖(사용자 홈의 도구 폴더)에 설치한 뒤 `bash tools/public-check.sh --history` 를 실행해 결과를 확인한다. 비밀값이 나오면 키 교체 대상은 그 출력의 규칙 이름·위치이고, 이력 재작성 여부는 사용자가 판단한다. → **(2026-12-07 처리됨)** PASS(0건), 할 일 없음.
- 이력 작성자 표기(16개 커밋)는 그대로 공개된다. 허용 여부 판단.
