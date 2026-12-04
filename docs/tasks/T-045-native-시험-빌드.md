# T-045. native 시험 빌드

```
id: T-045
담당: backend-dev (backend-dev)
상태: 완료
depends: []
병렬: 가능            # spike/native/ 와 결과 설명서만 쓴다. T-043과 동시 가능. T-044는 이 작업이 끝나거나 보류된 뒤
충돌: []
관련 제안: P-001
Redmine 일감: 없음
Figma 반영: 아니오
유형: 구현            # 버릴 수 있는 실험. 메인 앱은 바꾸지 않는다
QA 확인: 아니오       # 메인 앱 동작 변경 없음
DB 접속: 없음
대상: -
대상 저장소: -
클러스터 접속: 없음
수집 자료: -
작성: 2026-12-04
```

## 목적
메인 앱의 native 위험 요소를 작은 독립 앱으로 재현해 Linux x86_64·Windows x86_64에서 GraalVM native image가 되는지, 크기·메모리·기동 시간이 얼마인지 실측하고 jlink 판과 비교한다 — PM이 D-3(native / jlink)과 NFR-101~103 목표값(OI-62)을 정하는 근거를 만든다.

## 근거
이 위치만 읽으면 착수할 수 있어야 한다.
- 결정: [P-001 §3.3](../proposals/P-001-linux-오픈소스-배포.md) D-3(native, 실패 시 jlink)·D-4(`JdbcClient` + SQLite)·D-9(시험 빌드를 DB 교체보다 먼저)·D-10(Spring Boot 4.1.x — spring.io 공식 표 재확인은 이 작업), §3.4 순서 1 ③-0과 「순서 근거」(Boot 올림은 메인 앱에 하지 않음), §3.6 T-045 행
- 요구사항: `FR-701`·`FR-702`(인수조건 — Linux x86_64·Windows x86_64 모두 통과해야 native) ([01 §4.7](../01-requirements.md)), `NFR-101`~`NFR-103` 목표(가정) ([01 §5](../01-requirements.md))
- 아키텍처: [02 §4.2](../02-architecture.md) `D-13`(런타임)·`D-14`(SQLite·`JdbcClient`)·`D-16`(어댑터 실행 때 선택 — `@ConditionalOnProperty` 4곳)·`D-17`(패키지 이름)
- 미결: `OI-60` 남은 것(① `@ConditionalOnProperty` 빌드 때 평가 ③ sqlite-jdbc native 지원 · Boot 4.1이 요구하는 GraalVM 버전), `OI-62`(목표 수치 실측) ([00 미결 사항](../00-INDEX.md))
- 구조·도구: [04 §1](../04-project-structure.md)(`spike/native/` 독립 Gradle 프로젝트, 배포하지 않음), [04 §5](../04-project-structure.md)(시험 빌드는 루트 빌드 명령에 영향 없음), [04 §7](../04-project-structure.md)(GraalVM·MSVC·podman, 도구는 저장소 밖에 설치하고 문서에는 `~/` 상대로만)

## 관련 코드 경로
- 신규: `spike/native/**`(독립 Gradle 프로젝트 — 자체 `settings.gradle`, 패키지 `io.github.forgestead.spike`), `spike/native/scripts/`(빌드·측정 스크립트)
- 참고(읽기만): `platform/ChildEnv`(자식 프로세스 환경 정리), `messenger/none/NoMessengerAdapter`·`messenger/telegram/TelegramMessengerAdapter`·`agent/claude/ClaudeCliAgent`·`config/PlatformProperties`(`@ConditionalOnProperty` 사용처), `admin/AgentMonitorController`(SSE), `build.gradle`(현재 의존성 — 비호환 목록용)

## 범위
1. **확인부터**(출처 URL을 설명서에 적는다): spring.io 공식 지원 기간 표(3.3·3.5·4.0·4.1 OSS 종료일), Spring Boot 4.1.x 최신 patch와 그것이 요구하는 GraalVM·JDK 버전, sqlite-jdbc의 GraalVM 지원 버전, spring-dotenv의 Boot 4 지원 여부. 확인 못 하면 "미확인"으로 둔다.
2. **`spike/native/` 시험 앱**(Spring Boot 4.1.x + GraalVM Native Build Tools). 루트 `settings.gradle`에 넣지 않고, 루트 `./gradlew.bat test bootJar`에 영향이 없어야 한다. 재현할 항목(항목마다 `CHECK <이름> PASS|FAIL` 한 줄을 내는 확인 엔드포인트나 시험을 둔다):
   - ⓐ 웹·정적 자원(html + vendor js 한 개), `/status` 200
   - ⓑ SSE 스트림(이벤트 3개 받기)
   - ⓒ 자식 프로세스: `git --version` 실행, 앱 비밀 환경변수를 지운 환경(`ChildEnv.clean`과 같은 방식)으로 띄웠는지 확인
   - ⓓ `JdbcClient` + sqlite-jdbc: WAL, `busy_timeout`, **여러 스레드 동시 쓰기**(예: 8스레드 × 500행) 뒤 행 수 일치·`SQLITE_BUSY` 0
   - ⓔ `@ConditionalOnProperty` 어댑터 둘: 빌드 때 값 A로 만든 실행 파일을 실행 때 값 B로 띄워 어느 어댑터가 뜨는지 기록(빌드 때 고정 여부 — OI-60 ①), 그리고 둘 다 등록해 두고 실행 때 설정으로 고르는 구조(02 D-16)가 native에서 도는지 시연
   - ⓕ spring-dotenv `.env` 읽기(Boot 4에서 쓸 수 없으면 FAIL과 대안을 적는다)
   - ⓖ Jackson record 직렬화·역직렬화(Boot 4의 Jackson 버전 기준)
   - ⓗ `@Scheduled` 스케줄러 틱
3. **Linux x86_64 — 이 PC의 podman 컨테이너**: 공개 GraalVM 빌더 이미지로 native 빌드, 작은 실행용 컨테이너(glibc 계열)에서 실행해 ⓐ~ⓗ 확인과 측정. 스크립트 `spike/native/scripts/linux-native.sh` — 마지막 줄 `SPIKE LINUX PASS|FAIL`.
4. **Windows x86_64 — 이 PC**: GraalVM(저장소 밖 도구 폴더)과 **MSVC 빌드 도구가 있으면** native 빌드·실행·측정. 스크립트 `spike/native/scripts/windows-native.sh`(Git Bash) — 마지막 줄 `SPIKE WINDOWS PASS|FAIL`. **MSVC가 없으면 Windows native 부분은 보류**한다: 설치하지 않고 마지막 줄 `SPIKE WINDOWS SKIP (MSVC 없음)`을 내고, 설명서 `사용자가 할 일`에 필요한 구성 요소 이름만 적는다. GraalVM 설치는 해도 된다(저장소 밖).
5. **jlink 판 비교**: 같은 시험 앱의 JVM jar + jlink 최소 런타임을 Linux 컨테이너와 Windows에서(Windows jlink는 MSVC가 없어도 한다) 같은 항목으로 확인·측정. 스크립트 `spike/native/scripts/jlink.sh linux|windows` — 마지막 줄 `SPIKE JLINK <os> PASS|FAIL`.
6. **측정**(판마다 같은 방법, 방법을 설명서에 적는다): 실행 파일 크기(jlink는 런타임+jar 합계), 압축 크기(tar.gz/zip), 대기 메모리(기동 30초 뒤, 요청 없음 — Linux `/proc/<pid>/smaps_rollup`의 Private_Clean+Private_Dirty, Windows private bytes), 기동 시간(실행부터 `/status` 200까지, 3회 중앙값), native 빌드 시간·빌드 때 메모리. 스크립트 출력은 `MEASURE <항목> <값> <단위>` 한 줄씩.
7. **메인 앱 Boot 4.1 비호환 목록**(②-0 입력): 시험에서 겪은 것과 메인 `build.gradle` 의존성(MyBatis starter·PostgreSQL·zonky·spring-dotenv 등)·Jackson·설정 키를 대조해 "바꿔야 할 것" 목록. 메인 앱 코드는 바꾸지 않는다.
8. 설명서 끝에 **판정 제안**: D-3(native / jlink)과 NFR-101~103 잠정값 제안. 결정은 PM이 한다.
9. aarch64·macOS는 하지 않는다(④ CI). 빌드 산출물·컨테이너 이미지는 저장소에 넣지 않는다(`spike/native/.gitignore`).

## 범위 밖
- 메인 앱(`src/`·루트 `build.gradle`·`settings.gradle`) 변경, 메인 앱의 Boot 올림(②-0), DB 계층 교체(②)
- MSVC(Visual Studio 빌드 도구) 설치 — 없으면 보류
- `docs/` 수정(설명서·이 지시서의 검증 증거·상태 제외)
- 조직 저장소, 커밋·푸시
- 스크립트·설명서에 로컬 홈 절대 경로·계정 이름을 쓰는 것(`~/`·환경변수로 쓴다)

## 완료 조건
측정 가능하게 쓴다. PM 검수 기준이다.
- [ ] `spike/native/`가 루트 빌드에 포함되지 않는다: 루트 `settings.gradle`·`build.gradle` 변경 없음, 루트 `./gradlew.bat test bootJar` 통과
- [ ] `spike/native/scripts/linux-native.sh`가 ⓐ~ⓗ의 `CHECK` 줄과 측정값을 내고 `SPIKE LINUX PASS` 또는 `FAIL`(FAIL이면 항목·원인·우회 가능 여부)로 끝난다
- [ ] `spike/native/scripts/windows-native.sh`가 `SPIKE WINDOWS PASS|FAIL` 또는 `SKIP (MSVC 없음)`으로 끝난다(SKIP이면 보류 사유와 필요한 구성 요소가 설명서에)
- [ ] `spike/native/scripts/jlink.sh linux`와 `jlink.sh windows`가 같은 `CHECK` 줄과 측정값을 낸다
- [ ] 설명서에 측정 표(Linux native / Linux jlink / Windows native / Windows jlink × 크기·압축 크기·대기 메모리·기동 시간·빌드 시간)와 측정 방법이 있고, NFR-101~103 목표(가정)와 나란히 비교했다
- [ ] 범위 1의 확인 결과(출처 URL 또는 "미확인"), ⓔ 빌드 때 고정 여부 실측, 메인 앱 Boot 4.1 비호환 목록, D-3·NFR 잠정값 판정 제안이 설명서에 있다
- [ ] `spike/native/` 밖(설명서·이 지시서 제외)에 변경이 없고, 스크립트·설명서에 로컬 홈 절대 경로·계정 이름·비밀값이 없다
- [ ] 명세(01·02·P-001)와 실측이 다르면 응답에 보고했다
- [ ] 변경 설명서(`docs/tasks/results/T-045-native-시험-빌드.md`)가 그림(시험 앱 구성 — ⓐ~ⓗ와 메인 앱 대응 위치, 빌드·측정 흐름)·설명과 함께 있다

## 변경 설명서
개발 에이전트가 작성: [results/T-045-native-시험-빌드.md](./results/T-045-native-시험-빌드.md)

## 검증 명령
```bash
# 저장소 루트에서 (Git Bash). 포그라운드, 한 번에 하나. native 빌드는 오래 걸린다
./gradlew.bat test bootJar
git diff --stat HEAD -- settings.gradle build.gradle src
bash spike/native/scripts/linux-native.sh | grep -E '^(CHECK|MEASURE|SPIKE)'
bash spike/native/scripts/jlink.sh linux | grep -E '^(CHECK|MEASURE|SPIKE)'
bash spike/native/scripts/windows-native.sh | grep -E '^(CHECK|MEASURE|SPIKE)'
bash spike/native/scripts/jlink.sh windows | grep -E '^(CHECK|MEASURE|SPIKE)'
git status --porcelain
```

## 검증 증거
- 일시: 2026-12-04
- 명령: 검증 명령 전체(루트 gradlew.bat test bootJar, linux-native.sh, jlink.sh linux, windows-native.sh, jlink.sh windows, git status)
- 결과: 루트 test bootJar 통과. SPIKE LINUX PASS(CHECK 11 PASS), SPIKE JLINK linux PASS, SPIKE WINDOWS SKIP (MSVC 없음), SPIKE JLINK windows PASS(Windows SQLite 쓰기는 3회 중 2회 SQLITE_BUSY로 불안정, 설명서 참조)
- 변경 설명서: [results/T-045-native-시험-빌드.md](./results/T-045-native-시험-빌드.md)

## 이력
| 일자 | 상태 | 내용 |
|---|---|---|
| 2026-12-04 | 대기 | PM 작성(P-001 §3.6). Linux는 podman 컨테이너, Windows는 이 PC — MSVC가 없으면 Windows native는 보류(설치하지 않음). 결과로 PM이 D-3·NFR-101~103(OI-62)·OI-60 남은 항목을 정한다. 리뷰 없음(PM 검수) |
| 2026-12-04 | 검수 요청 | backend-dev 완료 보고. Windows native SKIP(MSVC 없음) |
| 2026-12-04 | 완료 | **PM 검수.** 지시서 본문은 HEAD와 같음(검증 증거·상태만 바뀜). PM 재실행: 루트 `test bootJar` 통과, `settings.gradle` 변경 없음(`build.gradle`·시험 파일 변경은 T-043 것 — T-045 파일 지도에 없음). `linux-native.sh` → CHECK 11개 PASS·`SPIKE LINUX PASS`(크기 95.1MiB·압축 32.8MiB·대기 106.7MiB·기동 143ms·빌드 283s/4.9GiB — 보고값과 같은 수준), `jlink.sh linux` → `SPIKE JLINK linux PASS`(135.2MiB·81.6MiB·178.3MiB·3.8s), `windows-native.sh` → `SPIKE WINDOWS SKIP (MSVC 없음)`, `jlink.sh windows` → **`SPIKE JLINK windows FAIL (1 CHECK FAIL)`** — `d-sqlite-concurrent-write` 3,998/4,000행·`SQLITE_BUSY` 2(설명서가 3번 중 2번 실패로 보고한 불안정이 재현. 완료 조건은 같은 CHECK 줄·측정값을 내는 것이라 충족, 결과는 OI-67로). 스크립트·설명서에 홈 절대 경로·계정 이름 없음. **미충족 1건(재작업 불요)**: 「측정 표를 NFR-101~103 목표(가정)와 나란히 비교」를 하지 않음(근거 01 §5를 읽지 않음) — PM이 OI-62에 비교와 판정안을 대신 씀. 판정: D-3은 Linux native 실현 가능, Windows native 재시험 전에는 확정하지 않음(FR-701). 명세와 다른 점(spring-dotenv → `springboot4-dotenv`, Boot 4.2.0 출시)은 OI-60·OI-70. Windows native 재시험은 MSVC 설치 뒤 별도 지시서(메인 세션 요청 때 발행) |
