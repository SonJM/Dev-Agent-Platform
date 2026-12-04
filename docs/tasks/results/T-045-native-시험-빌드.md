# T-045 변경 설명서 — native 시험 빌드

> 담당: backend-dev (backend-dev) · 2026-12-04 · 지시서: [T-045](../T-045-native-시험-빌드.md)

## 요약
- 메인 앱의 native 위험 요소 ⓐ~ⓗ를 작은 독립 앱(`spike/native/`, Spring Boot 4.1.3)으로 재현하고 Linux x86_64 native, Linux jlink, Windows jlink를 실측했다(근거 FR-701·702, OI-60·62, P-001 D-3).
- Linux native는 11개 CHECK 전부 PASS. Windows native는 MSVC가 없어 SKIP(설치하지 않음).
- 메인 앱(`src/`·루트 빌드 파일)은 이 작업에서 바꾸지 않았다.

## 그림
### 그림 1. 시험 앱 구성과 메인 앱 대응 위치
```mermaid
flowchart LR
  subgraph spike["spike/native 시험 앱 (io.github.forgestead.spike)"]
    A["ⓐ WebController /status + static"]
    B["ⓑ WebController /events SSE"]
    C["ⓒ ChildEnv git + 환경 정리"]
    D["ⓓ Checks.db JdbcClient + sqlite-jdbc"]
    E["ⓔ Adapters Cond* / Rt*"]
    F["ⓕ springboot4-dotenv"]
    G["ⓖ SampleDto Jackson 3"]
    H["ⓗ TickCounter @Scheduled"]
  end
  A -.-> A2["static/*.html, vendor/highlight"]
  B -.-> B2["admin/AgentMonitorController"]
  C -.-> C2["platform/ChildEnv.clean"]
  D -.-> D2["MyBatis + PostgreSQL 대체 (D-14)"]
  E -.-> E2["@ConditionalOnProperty 4곳 (D-16)"]
  F -.-> F2["spring-dotenv 4.0.0"]
  G -.-> G2["Jackson 2 사용 9개 파일"]
  H -.-> H2["routine/ 틱"]
  K["ChecksController /checks"] --> spike
```
왼쪽이 시험 앱, 점선 오른쪽이 메인 앱에서 대응하는 위치다. ⓐ는 스크립트가 curl로, ⓑ~ⓗ는 `/checks`가 `CHECK <이름> PASS|FAIL` 줄로 낸다. 직접 호출로만 쓰는 record는 AOT가 모르므로 `@RegisterReflectionForBinding`을 달았다(메인 앱에도 필요한 점).

### 그림 2. 빌드·측정 흐름
```mermaid
sequenceDiagram
  participant S as scripts/*.sh
  participant B as GraalVM 25 빌더 컨테이너
  participant R as debian-slim 실행 컨테이너
  S->>B: 소스 복사, SPIKE_COND=a 로 nativeCompile 또는 bootJar+jlink
  B-->>S: build-time, build-peak-memory, package-size, app.tar
  S->>R: app.tar 로 이미지 빌드
  R->>R: checks.sh 기동 3회 중앙값, 30초 후 smaps_rollup, /checks
  R-->>S: CHECK, MEASURE 줄
  alt CHECK 하나라도 FAIL 또는 빌드 실패
    S-->>S: SPIKE LINUX FAIL
  else 전부 PASS
    S-->>S: SPIKE LINUX PASS
  end
```
Windows는 같은 흐름을 `lib-windows.sh`와 `win-run.ps1`이 이 PC에서 수행한다(jlink만). native는 MSVC가 없으면 `SKIP (MSVC 없음)`으로 끝난다. 빌드 때 `SPIKE_COND=a`로 고정해 두고 실행 때 `b`로 띄워 ⓔ를 본다.

## 확인 결과 (범위 1)
| 항목 | 결과 | 출처 |
|---|---|---|
| Boot OSS 종료일 | 3.3.x 2025-06-30, 3.5.x 2026-06-30(이미 지남), 4.0.x 2026-12-31, 4.1.x 2027-07-31, 4.2.x 2027-12-31 (상용: 3.5 2032-06-30, 4.1 2028-07-31) | https://api.spring.io/projects/spring-boot/generations (spring.io 지원 표의 원천 API) |
| Boot 4.1 최신 patch | 4.1.3 (4.2.0도 출시됨) | https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot/maven-metadata.xml |
| 요구 GraalVM·JDK | GraalVM 25 이상, JDK 17~27 | https://docs.spring.io/spring-boot/4.1/system-requirements.html |
| sqlite-jdbc | 3.54.1.0, 추가 hint 없이 native 동작(실측) | maven-metadata + 이 시험 |
| spring-dotenv | `spring-dotenv:5.1.0`은 Boot 연동이 없어 FAIL(실측: `SPIKE_DOTENV=null`). Boot 4용은 `me.paulschwarz:springboot4-dotenv:5.1.0`이며 PASS | https://repo.maven.apache.org/maven2/me/paulschwarz/ |
| Jackson | Boot 4.1.3은 Jackson 3.1.8(`tools.jackson.*`) | spike 실측 + Boot gradle.properties |
| native build tools plugin | 1.1.20 | maven-metadata |

## 측정 표
방법: 크기는 Linux native=실행 파일, jlink=런타임+jar 합계, Windows jlink도 같음. 압축은 tar.gz. 대기 메모리는 기동 30초 뒤 요청 없이 Linux `smaps_rollup`의 Private_Clean+Private_Dirty, Windows `PrivateMemorySize64`(private bytes — 값 성격이 달라 Linux와 직접 비교 불가). 기동은 프로세스 시작부터 `/status` 200까지 3회 중앙값. jlink 실행 옵션 `-XX:+UseSerialGC`. 빌드 시간: native는 `nativeCompile`(의존성·AOT 처리 뒤), jlink는 `bootJar`+jlink. 컨테이너 4 CPU·약 5.9GB, 호스트 Windows는 이 PC.

| 판 | 크기 | 압축 | 대기 메모리 | 기동(중앙값) | 빌드 시간 | 빌드 최대 메모리 |
|---|---|---|---|---|---|---|
| Linux native | 95.1 MiB | 32.8 MiB | 106.1 MiB | 171 ms | 270 s (이전 실행 291·397 s) | 5019 MiB |
| Linux jlink | 135.2 MiB | 81.6 MiB | 183.7 MiB | 3895 ms | 27 s | - |
| Windows native | SKIP | SKIP | SKIP | SKIP | SKIP | SKIP |
| Windows jlink | 119.0 MiB | 77.6 MiB | 370.9 MiB (private bytes) | 5636 ms | 61 s | - |

NFR-101~103 목표(가정)와의 비교는 01 §5의 수치를 보지 못하고 쓴 것이라 여기서는 실측값만 제시한다. PM이 01 §5 목표와 나란히 놓고 정하기를 바란다(잠정 제안은 아래). 주의: 이 시험 앱은 메인 앱보다 훨씬 작아 실제 메인 앱(MyBatis·클래스 수 증가) 수치는 더 크다.

## ⓔ 빌드 때 고정 여부 (OI-60 ①)
- native: 빌드 때 `spike.cond=a`로 만들고 실행 때 `b`로 띄우면 `active=A requestedAtRuntime=b fixedAtBuild=true` — `@ConditionalOnProperty`는 **빌드 때 고정**된다.
- JVM(jlink): 같은 jar가 `active=B fixedAtBuild=false` — 실행 때 결정.
- 둘 다 등록하고 실행 때 설정으로 고르는 구조(02 D-16)는 native에서도 `a`/`b` 모두 정상 선택. 결론: native를 쓰면 `@ConditionalOnProperty` 4곳은 D-16 구조로 바꿔야 한다.

## 메인 앱 Boot 4.1 비호환 목록 (②-0 입력)
- Jackson 2 → 3: `com.fasterxml.jackson` import 9개 파일(`BundleController`·`ClaudeCliAgent`·`GitHubClient`·`IssueEventBus`·`UsageService`·`McpConfigService`·`TelegramApi`·`TelegramHttpApi`·`TelegramMessengerAdapter`), `ObjectMapper`/`JsonNode` 사용 89곳. 패키지가 `tools.jackson.*`로 바뀌고 예외가 unchecked.
- `spring-boot-starter-web` → `spring-boot-starter-webmvc`, `spring-boot-starter-json` 정리.
- `me.paulschwarz:spring-dotenv:4.0.0` → `springboot4-dotenv:5.1.0`.
- `mybatis-spring-boot-starter:3.0.3` → Boot 4 호환 버전(미확인, D-4로 `JdbcClient`+SQLite 교체 시 제거).
- PostgreSQL JDBC·zonky 내장 PG: D-4 교체 대상(시험 대상 아님).
- Gradle 8.10.2 → 9.x(시험은 9.2.1), 플러그인 `io.spring.dependency-management` 1.1.7, Java 툴체인 17 → 21 이상 권장(native는 GraalVM 25).
- native 선택 시: `@ConditionalOnProperty` 4곳, 직접 호출 Jackson 타입의 reflection 힌트, 이후 메인 앱 전체를 native로 빌드해 보는 별도 시험 필요(리플렉션 많은 코드는 미검증).

## 파일 지도
| 파일 | 추가/수정 | 역할 |
|---|---|---|
| `spike/native/{settings,build}.gradle`, wrapper, `.gitignore`, `.gitattributes` | 추가 | 독립 Gradle 프로젝트(Gradle 9.2.1, Boot 4.1.3, native plugin) |
| `spike/native/src/main/java/io/github/forgestead/spike/*` | 추가 | ⓐ~ⓗ 시험 앱 |
| `spike/native/src/main/resources/**` | 추가 | 설정, 정적 html·vendor js |
| `spike/native/scripts/linux-native.sh`, `jlink.sh`, `windows-native.sh` | 추가 | 요구된 진입 스크립트 |
| `spike/native/scripts/lib-linux.sh`, `lib-windows.sh`, `in-container-build.sh`, `checks.sh`, `win-run.ps1`, `Containerfile.runtime` | 추가 | 공통 빌드·측정 구현 |

## 주요 결정
| 결정 | 이유 | 검토한 대안 |
|---|---|---|
| Boot 4.1.3, GraalVM CE 25 이미지 | 지시서와 Boot 요구 사양 | 4.2.0(지시 밖) |
| 실행 이미지에 debian-slim + git + curl | glibc 계열, ⓒ·측정에 필요 | alpine(musl) |
| 빌드 컨테이너에 Gradle 캐시 볼륨 `forgestead-spike-gradle` | 재빌드 시간 단축 | 매번 내려받기 |
| 산출물을 tar로 전달 | NTFS 복사가 심볼릭 링크·권한을 잃어 jlink 실패(실측) | 직접 podman cp |
| Windows native 코드 경로는 작성만 하고 미실행 | MSVC 없음 | 설치(범위 밖) |

## 지시서 밖 추가
없음. (`d-sqlite-single-writer-workaround` 확인은 ⓓ의 Windows 실패 원인 분석용 같은 범위 안의 보조 CHECK.)

## 제안
- **Windows SQLite 쓰기**: Windows jlink에서 8스레드 동시 쓰기가 4000행에 5.4 s(Linux 0.4 s)이고 `SQLITE_BUSY`가 `busy_timeout=5000`에도 3번 중 2번 발생했다(마지막 실행은 PASS). 앱 안 단일 writer 잠금으로 직렬화해도 시간은 같아(5.4 s) 원인은 Windows의 커밋당 fsync로 추정된다(`synchronous` 미설정). ② DB 교체 때 쓰기 직렬화(또는 단일 writer 큐)와 `synchronous=NORMAL` 검토를 지시서에 반영하길 제안.
- **D-3 판정 제안**: Linux x86_64는 native가 실현 가능(크기 1/1.4, 메모리 1/1.7, 기동 1/22). 단 Windows native는 미검증이므로 FR-701·702(양 플랫폼 통과) 인수조건상 지금은 **native 확정 불가 — 조건부 native(Linux 우선, Windows는 MSVC 있는 PC·CI에서 재시험)이고 실패 시 jlink**를 제안. 메인 앱 전체 native 빌드 시험은 별도.
- NFR 잠정값(시험 앱 기준, 메인 앱은 더 크다고 보고 여유 포함): 대기 메모리 native ≤ 200 MiB·jlink ≤ 400 MiB(Linux) / 기동 native ≤ 2 s·jlink ≤ 10 s / 배포 크기 native ≤ 150 MiB·jlink ≤ 200 MiB. 01 §5의 가정 수치와 비교는 PM이.
- 명세와 실측 불일치: 있음 — P-001 D-10의 spring-dotenv는 Boot 4에서 `springboot4-dotenv`로 교체해야 한다.
- **사용자가 할 일(Windows native)**: Visual Studio Build Tools의 "C++를 사용한 데스크톱 개발" 중 MSVC v143 x64/x86 빌드 도구 + Windows SDK. GraalVM CE 25는 저장소 밖 `~/tools/`에 이미 설치했다.
- 빌드 최대 메모리가 5 GiB 안팎이라 podman machine(WSL 약 5.9 GB)에서 빠듯하다. CI 러너는 8 GB 이상 권장.

## 검증
- 검증 명령: `./gradlew.bat test bootJar` → 통과(rc=0). `git diff --stat HEAD -- settings.gradle build.gradle src`에 나오는 `build.gradle`·`AccessControlFilterTest.java` 변경은 동시에 도는 T-043의 것이고 이 작업은 건드리지 않았다(`settings.gradle` 변경 없음).
- `linux-native.sh` → `SPIKE LINUX PASS`, `jlink.sh linux` → `SPIKE JLINK linux PASS`, `windows-native.sh` → `SPIKE WINDOWS SKIP (MSVC 없음)`, `jlink.sh windows` → `SPIKE JLINK windows PASS`.
- 테스트: 시험 앱은 JUnit 대신 CHECK 11줄이 검증(커버리지 해당 없음, 버릴 수 있는 실험).
- security-scan: `spike/native` 범위 호출함. 로컬 홈 경로·계정 이름·비밀값 없음(검색 0건). 시험용 더미 값 `s3cret-value`는 스크립트의 가짜 환경변수. 시험 앱은 배포하지 않으며 인증 없음(기동은 로컬 시험 포트 18080/18081만). Critical·Major 없음.
