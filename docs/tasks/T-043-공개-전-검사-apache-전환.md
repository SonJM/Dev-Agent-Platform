# T-043. 공개 전 검사·Apache-2.0 전환

```
id: T-043
담당: backend-dev (backend-dev)
상태: 완료            # 2026-12-07 PM 검수: --history HISTORY-CHECK PASS (0건) 재실행 확인
depends: []
병렬: 가능            # T-045(spike/native/ 만)와 동시 가능. T-044와는 불가
충돌: [T-044]         # build.gradle·README.md·CLAUDE.md
관련 제안: P-001
Redmine 일감: 없음
Figma 반영: 아니오
유형: 구현
QA 확인: 아니오       # 동작 변경 없음(라이선스 파일·문구·검사 스크립트·jar 안 고지 파일)
DB 접속: 없음
대상: -
대상 저장소: -
클러스터 접속: 없음
수집 자료: -
작성: 2026-12-04
```

## 목적
저장소를 공개해도 비밀값·개인 정보가 드러나지 않음을 확인하고(위치만 기록), 라이선스를 Apache-2.0으로 바꿔 저장소와 jar에 법적 고지를 갖춘다(P-001 §3.4 ①-a).

## 근거
이 위치만 읽으면 착수할 수 있어야 한다.
- 결정: [P-001 §3.3](../proposals/P-001-linux-오픈소스-배포.md) D-11(검사 먼저, 발견 시 키 교체 우선)·「라이선스」 행, §3.4 순서 1 ①-a, §3.5 규칙 3(`LICENSE`는 공식 원문 그대로), §3.6 T-043 행
- 정리 목록·제3자 고지 표: [P-001 §1.7](../proposals/P-001-linux-오픈소스-배포.md) — 이 작업은 #4(CLAUDE.md 두 줄)·#7·#8과 「제3자 고지」 표만. #1~#3·#5·#6·#9~#11은 범위 밖
- 요구사항: `NFR-602` 법적 고지 ([01 §5](../01-requirements.md)), `FR-703`(배포 이름 `forgestead`, [01 §4.7](../01-requirements.md))
- 아키텍처: [02 §4.2 D-17](../02-architecture.md) 이름·라이선스·저장소
- 미결: `OI-59`(CLAUDE.md MR·develop 두 줄 — 결정 ①, 이 작업 범위), `OI-64`(저작권 문구 — 가정 「Copyright 2026 The Forgestead Authors」), `OI-60`·`OI-62`·`OI-63`은 참고만 ([00 미결 사항](../00-INDEX.md))
- 구조·도구: [04 §1](../04-project-structure.md)(`LICENSE · NOTICE · THIRD-PARTY-NOTICES.md` 위치), [04 §7](../04-project-structure.md)(비밀값 검사 도구는 저장소에 넣지 않음, 도구 설치 위치는 저장소 밖)

## 관련 코드 경로
- 신규: `LICENSE`(교체), `NOTICE`, `THIRD-PARTY-NOTICES.md`, `tools/public-check.sh`
- 수정: `build.gradle`(jar `META-INF`에 고지 파일 3개 포함만), `README.md`(라이선스 절), `CLAUDE.md`(OI-59 두 줄), 검사에서 개인 정보가 나온 코드·설정·시험 파일
- 참고: `static/vendor/highlight/LICENSE`, `issue.convention` 설정과 `GitHubClient`(CLAUDE.md 컨벤션 문장 확인용)

## 범위
1. **검사 스크립트 `tools/public-check.sh`**(bash, Git Bash·Linux 공통). 같은 스크립트를 최종 합치기 때 조직 저장소에서도 돌린다(P-001 §3.5).
   - **검색어는 실행 때 얻고 어디에도 쓰지 않는다**(파일·출력·로그 모두). 출처: `git log` 전체의 작성자·커미터 이름과 메일(메일 도메인 포함, `users.noreply.github.com` 제외), `git config user.name`·`user.email`, `git remote -v` 주소의 소유자 이름, `$HOME`(Windows는 `USERPROFILE`도)의 마지막 경로 이름. 4자 미만 검색어는 버린다. 일반 낱말이라 오탐이 많은 검색어는 단어 경계 일치로 바꾸고, 그래도 일반 낱말이면 빼고 개수만 출력한다.
   - 정규식 검사(값이 아니라 형태): IPv4 주소(`127.0.0.1`·`0.0.0.0`·버전 문자열 오탐 제외), `*.ts.net` 같은 사설 도메인, 사설 IP 대역.
   - 기본 실행: 작업 트리의 추적 파일 + 추적 안 된 비무시 파일(`docs/` 제외, 이진 파일 제외). 출력은 **`파일:줄  [종류]`**(종류 = 계정 / 메일 / 주소 / 홈 경로)만 — 일치한 값·줄 내용은 출력하지 않는다. `build.gradle`의 현재 `group`(옛 패키지 이름)이 든 줄은 T-044가 바꾸므로 판정에서 빼고 `[옛 패키지 — T-044] n줄` 한 줄로만 센다. 마지막 줄 `PUBLIC-CHECK PASS (0건)` 또는 `PUBLIC-CHECK FAIL (n건)`, 종료 코드 0/1.
   - `--docs`: `docs/`만 같은 방식으로 위치 목록 출력(판정 없음, 종료 코드 0). ①-c 문서 정리(PM)용.
   - `--history`: gitleaks로 **전체 git 이력** 검사(`gitleaks git --redact`). 보고서 파일은 저장소 밖 임시 폴더(`mktemp -d`)에 쓰고 끝나면 지운다. 출력은 **`커밋(짧은 해시) · 파일 · 규칙 이름`**만. 마지막 줄 `HISTORY-CHECK PASS (0건)` / `HISTORY-CHECK FAIL (n건)` / gitleaks가 없으면 `HISTORY-CHECK SKIP (gitleaks 없음)`(종료 코드 2). gitleaks는 저장소 밖(사용자 홈의 도구 폴더)에 설치하고 저장소에 넣지 않는다.
2. **검사 실행과 조치**
   - `--history` 결과에 비밀값이 있어도 **멈추지 않고 나머지 범위를 끝낸다.** 이력은 고치지 않는다(재작성·강제 푸시 금지). 위치만 설명서에 적는다 — 키 교체는 사용자(D-11).
   - 기본 실행 결과의 코드·설정·시험·스크립트(`docs/` 밖)에 나온 것은 고친다: 개인 계정이 든 저장소 주소는 `<owner>/<repo>` 자리표시자, 시험 데이터의 계정·저장소 이름은 `group/repo` 같은 중립 이름, 서버 주소는 예시 주소(`example.com`·`192.0.2.x` 문서용 대역)나 자리표시자. **동작이 바뀌는 값이면 고치지 말고 위치만 보고**한다. 조직 주소로 바꾸지 않는다(합칠 때 정함).
   - `--docs` 결과는 고치지 않고 위치만 설명서에 적는다(PM이 ①-c에서 가림).
   - git 이력의 작성자 이름·메일(커밋 메타데이터)은 고칠 수 없으므로 "이력 작성자 표기 n개 커밋"으로만 적는다.
3. **`LICENSE`**: Apache License 2.0 공식 원문(`https://www.apache.org/licenses/LICENSE-2.0.txt`)을 **한 글자도 고치지 않고** 그대로 쓴다(MIT 원문 교체).
4. **`NOTICE`**(신규): 첫 줄 `Forgestead`(배포 이름 D-2 — 화면 표시 이름은 OI-63이라 바꾸지 않는다), 둘째 줄 **`Copyright 2026 The Forgestead Authors`**(OI-64 가정 문구 그대로), 빈 줄 뒤 제3자 구성 요소는 `THIRD-PARTY-NOTICES.md`를 보라는 한 줄. 개인 이름·메일은 쓰지 않는다. 소스 파일 머리 라이선스 주석은 넣지 않는다(OI-64).
5. **`THIRD-PARTY-NOTICES.md`**(신규): 현재 배포물(2.7.4 jar)에 들어가는 제3자 구성 요소와 라이선스.
   - `./gradlew.bat dependencies --configuration runtimeClasspath`의 모든 group을 표에 넣는다(같은 group·같은 라이선스는 한 행으로 묶어도 된다). 라이선스는 각 artifact의 POM 또는 배포본 LICENSE로 확인하고, 확인 못 한 것은 "(확인 필요)"로 두고 설명서에 적는다 — 추측으로 채우지 않는다.
   - highlight.js 11.12.0(`static/vendor/highlight/`): BSD-3-Clause **저작권 고지·조건·면책 문구 전문**.
   - 내장 DB(zonky)가 풀어 쓰는 PostgreSQL 바이너리처럼 jar 안에 묶여 배포되는 것은 그 라이선스도.
   - 화면의 Pretendard는 CDN에서 받으므로 "배포물에 포함하지 않음(CDN)"으로 표시만(들이는 것은 ⑤, 범위 밖).
   - 라이선스 보고 Gradle 플러그인은 추가하지 않는다(빌드 의존 추가 — 필요하면 설명서 `제안`).
6. **jar에 고지 포함**: `bootJar` 결과 jar의 `META-INF/`에 `LICENSE`·`NOTICE`·`THIRD-PARTY-NOTICES.md`가 들어가게 `build.gradle`을 고친다(NFR-602 "배포물"). 그 외 `build.gradle` 변경 없음.
7. **README 라이선스 절**: MIT 표기를 Apache-2.0으로 바꾸고 `LICENSE`·`NOTICE`·`THIRD-PARTY-NOTICES.md`를 가리킨다. 저장소 안 이 프로젝트 자신의 다른 라이선스 표기(`package.json`의 `license` 등)도 Apache-2.0으로 맞춘다. 제3자 배포본(`static/vendor/` 등)의 LICENSE는 건드리지 않는다.
8. **CLAUDE.md 두 줄(OI-59)**: 「Draft MR(→develop)」 줄과 「일반은 develop 기준→develop MR, hotfix 는 main 기준」 줄을 README 「브랜치·커밋 컨벤션」 기준으로 고친다. 고치기 전에 코드(`issue.convention` 설정·`GitHubClient`의 PR 기준 브랜치)를 확인하고, README와 코드가 다르면 고치지 말고 보고한다.

## 범위 밖
- Java 패키지·`group`·jar 이름 변경(T-044). 환경변수 접두어·로그·unit·화면 표시 이름(OI-63)
- `docs/` 수정(결과 설명서와 이 지시서의 검증 증거·상태 제외) — 문서의 개인 정보는 위치만 보고
- git 이력 재작성, 강제 푸시, 키 교체(사용자)
- 조직 저장소(`Forgestead/Dev-Agent-Platform`): remote 추가·fetch·push 모두 하지 않는다
- P-001 §1.7 #1~#3(deploy 절차·docker-compose·build.gradle 주석/zonky 정리), #10(Pretendard), #11(README 재작성)
- 버전 변경(그대로 2.7.4), `spike/`

## 완료 조건
측정 가능하게 쓴다. PM 검수 기준이다.
- [ ] `bash tools/public-check.sh`가 `PUBLIC-CHECK PASS (0건)`으로 끝난다. 남는 건이 있으면 FAIL 그대로 두고 건마다 고치지 않은 이유(동작이 바뀜 등)를 설명서에 위치·종류로 적었다
- [ ] `tools/public-check.sh` 본문에 계정 이름·메일·주소·홈 경로 값이 없다(검색어를 실행 때 얻음). 출력 어디에도 일치한 값·줄 내용이 없다
- [ ] `bash tools/public-check.sh --history` 결과(`PASS`/`FAIL n건`/`SKIP`)와 FAIL이면 건별 `커밋 · 파일 · 규칙 이름`이 설명서에 있다. 값·값 일부는 없다
- [ ] `bash tools/public-check.sh --docs`의 위치 목록(파일:줄·종류)이 설명서에 있다
- [ ] `LICENSE`가 Apache-2.0 공식 원문과 같다(줄 끝 차이 외 diff 0줄)
- [ ] `NOTICE`에 `Copyright 2026 The Forgestead Authors` 줄이 있고 개인 이름·메일이 없다
- [ ] `THIRD-PARTY-NOTICES.md`에 highlight.js BSD-3 전문이 있고, runtimeClasspath의 group이 빠짐없이 표에 있다(설명서에 대조 방법과 결과, "(확인 필요)" 목록)
- [ ] `./gradlew.bat test bootJar` 통과, jar 안 `META-INF/`에 고지 파일 3개가 있다
- [ ] README·`CLAUDE.md`·이 프로젝트의 `package.json` 등에 MIT 표기가 없고 Apache-2.0을 가리킨다. `CLAUDE.md`에 `Draft MR`·`develop MR`이 없다(그 외 `MR`·`develop`이 남으면 줄 번호와 남긴 이유를 보고)
- [ ] 패키지 이름·버전·`docs/`(설명서·이 지시서 제외)·`spike/`에 변경이 없다(`git status --porcelain`이 설명서 `파일 지도`와 일치)
- [ ] 명세(01·02·P-001)와 실제가 다르면 응답에 보고했다
- [ ] 변경 설명서(`docs/tasks/results/T-043-공개-전-검사-apache-전환.md`)가 그림(검색어 수집 → 작업 트리·문서·이력 검사 → 위치 출력 흐름)·설명과 함께 있고, `사용자가 할 일`(비밀값이 나왔으면 키 교체 대상 규칙·위치, 이력 재작성 판단은 사용자)을 적었다

## 변경 설명서
개발 에이전트가 작성: [results/T-043-공개-전-검사-apache-전환.md](./results/T-043-공개-전-검사-apache-전환.md)

## 검증 명령
```bash
# 저장소 루트에서 (Git Bash)
./gradlew.bat test bootJar
jar tf build/libs/dev-agent.jar | grep -E '^META-INF/(LICENSE|NOTICE|THIRD-PARTY-NOTICES\.md)$'
diff --strip-trailing-cr <(curl -s https://www.apache.org/licenses/LICENSE-2.0.txt) LICENSE && echo LICENSE-SAME
grep -n 'Copyright 2026 The Forgestead Authors' NOTICE
grep -n -i 'highlight.js' THIRD-PARTY-NOTICES.md | head -3
grep -n -E 'Draft MR|develop MR' CLAUDE.md || echo NO-MR
git grep -n -I -w 'MIT' -- README.md CLAUDE.md ':(glob)**/package.json' || echo NO-MIT
bash tools/public-check.sh | tail -3
bash tools/public-check.sh --history | tail -3
git status --porcelain
```

## 검증 증거
개발 에이전트가 작성: 실행한 명령, 결과 요약(통과/실패 수), 일시. 검사 결과는 위치·종류·개수만 적는다(값 금지).

- 일시: 2026-12-04
- 명령: 검증 명령 전부(`--history` 포함)
- 결과: gradlew test bootJar 통과, jar META-INF 3파일, LICENSE-SAME, NO-MR, NO-MIT, public-check PASS(0건, 시험 2줄 수정 뒤), `--history` SKIP(gitleaks 없음, 설치 거부) — 완료 조건 중 이력 결과 항목은 미충족
- 변경 설명서: [results/T-043-공개-전-검사-apache-전환.md](./results/T-043-공개-전-검사-apache-전환.md)

## 이력
| 일자 | 상태 | 내용 |
|---|---|---|
| 2026-12-04 | 대기 | PM 작성(P-001 §3.6). 공개 저장소 — 검색어는 실행 때 git 설정·로그에서 얻고 파일에 쓰지 않으며 결과는 위치만. 비밀값이 나와도 나머지 범위는 끝내고 보고(키 교체는 사용자). 리뷰 없음(PM 검수) |
| 2026-12-04 | 검수 요청 | backend-dev 완료 보고. `--history` SKIP(gitleaks 설치가 실행 권한에서 거부됨) |
| 2026-12-04 | 보류 | **PM 검수 — 이력 검사 하나만 남은 보류(재작업 없음).** 지시서 본문(검증 명령·완료 조건·범위·근거)은 HEAD와 같음(검증 증거·상태만 바뀜). PM 재실행: `test bootJar` 통과, jar `META-INF/` 3파일, `LICENSE-SAME`, NOTICE 2행, highlight.js 전문, `NO-MR`, `NO-MIT`, `public-check.sh` `PUBLIC-CHECK PASS (0건)`(종료 0), `--history` `HISTORY-CHECK SKIP (gitleaks 없음)`(종료 2). `git status --porcelain`이 설명서 파일 지도와 맞음(T-045의 `spike/`·설명서 제외). 스크립트 본문에 계정·메일·홈 경로 값 없음, 출력은 위치·종류만. CLAUDE.md 두 줄은 `IssueAgentService`의 `prBase = defaultBranch()`와 README에 맞음(OI-59 해소). **보류 이유**: D-11(검사 먼저)과 T-044 착수 조건(비밀값이 나오면 키 교체 뒤)이 이력 검사 결과를 필요로 한다 — 환경 문제라 완료로 두지 않는다. **푸는 조건**: 메인 세션이 gitleaks 설치 뒤 `bash tools/public-check.sh --history | tail -3`을 돌려 결과(PASS / FAIL n건 — 커밋·파일·규칙 이름만)를 PM에 넘긴다 → PASS면 완료, FAIL이면 위치를 설명서에 옮기고 완료(키 교체·이력 재작성 판단은 사용자, 키 교체 끝날 때까지 T-044 보류). **후속(OI)**: THIRD-PARTY 「(확인 필요)」 9개 group(OI-68), 4자리 버전 문자열 오탐·`spike/` 판정 제외 표시(OI-69), 이력 작성자 메일(OI-71). **`.gitignore` 결정**: 26행 `tools/`를 `tools/*` + `!tools/*.sh` 두 줄로 바꾼다(디렉터리 째 무시하면 `!` 예외가 먹지 않는다 — git 규칙). 메인 세션이 이 작업 커밋 때 반영 |
| 2026-12-07 | 완료 | **PM 검수 — 이력 검사 결과로 보류 해제.** 사용자가 gitleaks 8.30.1을 저장소 밖에 설치, 메인 세션 실행 `--history` → `HISTORY-CHECK PASS (0건)`(종료 0, 91 commits scanned·no leaks found — `git rev-list --all --count` 97과의 차이는 diff 없는 병합 커밋 등으로 봄). **PM 재실행**(HEAD c8397f0, 작업 트리 깨끗): `bash tools/public-check.sh --history` → `HISTORY-CHECK PASS (0건)` 종료 0, `bash tools/public-check.sh` → `PUBLIC-CHECK PASS (0건)` 종료 0. `tools/public-check.sh`는 추적 중(`.gitignore` 26·27행 `tools/*`·`!tools/*.sh` 반영 확인). 비밀값 없음 → 키 교체·이력 재작성 판단 불필요(D-11). 나머지 완료 조건은 2026-12-04 재실행 그대로. 설명서에 PM 검수 기록 추가 |
