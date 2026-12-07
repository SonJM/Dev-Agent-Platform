# P-001. Linux 오픈소스 배포 — 경량화(SQLite·native image)와 패키지 배포

> 상태: **결정됨** — 수정 채택(사용자 결정 2026-12-04, 전문 리뷰 생략) · 결정 변경 4건(2026-12-07 D-10 조건부 → 확정, ②-0/② 순서, ②-a 설계 담당, §3.7)
> 작성 2026-12-04 · 요청: Dev Agent(2.7.4)를 패키지 매니저로 받아 쓰는 Linux 오픈소스로 배포하기 위한 기획. 이번에는 기획만 하고, 사용자가 결정한 뒤 지시서를 낸다.
> 근거 문서: [00-INDEX 기술 스택·핵심 전제](../00-INDEX.md#기술-스택--확정--미정), [01 §2.1·§4.5·§5·§6](../01-requirements.md), [03](../03-data-model.md), [04 §5·§9](../04-project-structure.md)
> **읽는 법**: §1·§2는 제안 원문이다(ADR 기록으로 남김). 결정으로 바뀐 내용은 **§3.3 결정 기록 · §3.4 확정 단계 계획 · §3.5 저장소와 합치기**가 우선한다. 결정 뒤 바뀐 항목은 **§3.7 결정 변경 기록**이 §3.3·§3.4보다 우선한다(§3.3 원문은 ADR 기록으로 고치지 않고 남긴다).

---

## 1. 제안

### 무엇을, 왜

개인 서버 한 대용으로 만든 2.x를, 누구나 패키지 매니저로 설치해 자기 PC나 서버에서 돌리는 **Linux 오픈소스**로 바꾼다. 가장 큰 걸림돌은 크기와 설치 단계다.

- jar 125MB 중 **약 98MB(78%)가 내장 PostgreSQL 바이너리**(zonky — darwin-arm64 30MB, darwin-amd64 30MB, windows 22.5MB, linux 14.7MB)다. Linux 패키지에는 다른 OS 바이너리가 필요 없고, 사용자 한 명·로컬 전용 앱에 DB 서버 프로세스도 필요 없다.
- 지금 설치는 JDK 17+ 설치 → jar 내려받기 → `.env` 작성 → (선택) PostgreSQL 준비 → systemd unit 작성 → Claude Code CLI 설치·로그인 순서다. JDK와 DB 준비를 없애고 unit을 패키지가 깔면 사용자 몫은 "패키지 설치 + CLI 로그인 + 토큰 한 줄"로 준다.

그래서 다음 다섯 가지를 한 묶음(3.0.0)으로 제안한다.

1. **공개용 정리와 이름 변경** — 개인 서버 전제(Tailscale, 공유 PostgreSQL, 서버 사양)를 저장소에서 걷어내고 Java 패키지·배포 이름을 정한다.
2. **DB 계층 교체 + SQLite** — PostgreSQL·zonky 제거, 매퍼 10개를 `JdbcClient` 저장소로 옮긴다(§1.3 비교).
3. **GraalVM native image** — JDK 없이 실행 파일 하나.
4. **패키징** — `.deb`·`.rpm`·`tar.gz` + systemd **사용자** unit, GitHub Releases 다음 AUR·Homebrew.
5. **설치 점검·안내** — `dev-agent doctor` 명령, 홈 「시작하기」 카드, 패키지 설치 후 메시지.

화면은 React로 옮기지 않는다(빌드 없는 바닐라 유지). 이것은 기존 요구사항 FR-501(React SPA, 사용자 결정 6)을 바꾸는 일이라 §5 결정 항목에 넣는다.

### 1.1 현재 → 목표 비교

목표 수치는 **가정**이다. ③단계 시작 때 하는 시험 빌드(스파이크)에서 실측해 확정한다(OI-62).

| 항목 | 현재(2.7.4, 실측) | 중간(②단계 뒤, JVM + SQLite) | 목표(3.0.0, native) | 근거 |
|---|---|---|---|---|
| 배포물 크기 | jar 125MB | jar 약 27MB(가정: 125 − 98 + sqlite-jdbc 약 13MB 중 일부) | 실행 파일 **≤ 100MB**, 압축 패키지(.deb) **≤ 35MB** | Spring Boot Web native 실행 파일은 보통 60~90MB대(가정) |
| 메모리(private, 대기) | 약 149MB(경량 설정 뒤) | 약 130MB(가정 — DB 프로세스가 앱 밖이었으므로 앱 몫은 크게 안 준다) | **≤ 80MB** | native는 JIT·클래스 메타데이터가 없어 JVM 대비 1/2 안팎(가정) |
| 기동 시간 | 약 8초(내장 DB 기동 포함) | 약 5초(가정, 내장 DB 기동 제거) | **≤ 1초**(`/api/system/status` 200까지) | Spring 공식 자료의 native 기동은 수백 ms대(가정) |
| 설치 단계 수(사용자 몫) | 6단계(JDK · jar · `.env` · DB · unit 작성 · CLI 설치·로그인) | 5단계(DB 제외) | **3단계**: ① 패키지 설치 ② Claude Code CLI 설치·로그인 ③ `dev-agent init`(토큰 입력) → `systemctl --user enable --now dev-agent` | §1.5 |
| 런타임 의존 | JDK 17+, (선택) PostgreSQL | JDK 17+ | **없음**(glibc만). Claude Code CLI·git은 사용자 설치 | |
| 지원 OS(배포물) | 사실상 Linux x86_64 + 개발 PC Windows | 동일 | **Linux x86_64·aarch64** 패키지. Windows·macOS는 소스 실행(JVM) 경로만 — §1.6 | |

### 1.2 단계 계획

각 단계는 끝에서 테스트가 전부 통과하고(NFR-402) 앱이 뜨는 상태로 끝낸다. ②~④는 기능 브랜치에서 진행하고 사용자 서버에는 `3.0.0-alpha.N`으로 먼저 올려 실사용 확인 뒤 3.0.0을 낸다(§1.4 버전).

| 단계 | 내용 | 담당 | 위험 | 되돌리기 |
|---|---|---|---|---|
| ① 공개용 정리·이름 변경 | §1.7 정리 목록 처리, Java 패키지 이름 변경(IDE 일괄 이동), `group`·jar 이름·`LICENSE` 저작권 표기, 제3자 고지(`THIRD-PARTY-NOTICES.md`), 비밀값 이력 검사(gitleaks 등 — 이미 공개된 원격이므로 이력 전체), CLAUDE.md OI-59 반영 | backend-dev(코드·설정) + PM(docs/ 정리) + 메인 세션(CLAUDE.md) | 낮음. 패키지 이동으로 diff가 크다 → 다른 작업과 겹치지 않게 단독 커밋 | 쉬움(커밋 되돌리기). 단 이력 검사에서 비밀값이 나오면 키 교체가 먼저 |
| ② DB 계층 교체 + SQLite | dba 설계(타입 대응·DDL·동시성 설정) → backend-dev 이관(매퍼 10개·79개 문장 → `JdbcClient` 저장소, `ensureTable()` 정리, `Bootstrap`의 내장 DB 경로 삭제, `Doctor` DB 항목 교체), zonky·postgresql 드라이버 제거 | dba(`유형: 설계`) → backend-dev → qa | **중간~높음**. ① `now()` 70곳·`timestamptz` 37곳·`bigserial` 14곳·`ON CONFLICT` 5곳의 대응 ② SQLite는 쓰기 1개만 동시 허용 — 이슈 워커 2개·리서치 워커·스케줄러 3개가 동시에 쓴다 → WAL·`busy_timeout`·쓰기 직렬화 설계가 필요 ③ 날짜 타입이 문자열/숫자로 바뀌어 정렬·비교 SQL이 깨질 수 있다 | 중간. 브랜치가 따로라 main 은 영향 없음. 서버 데이터는 PostgreSQL을 그대로 보관하므로(§1.4) 2.7.x로 돌아갈 수 있다 |
| ③ native image | 스파이크(1~2일 분량): Native Build Tools 플러그인으로 빌드 → 기동·주요 화면·Claude CLI 자식 프로세스·SSE·Telegram 확인, 수치 실측(OI-62). 그 뒤 **`@ConditionalOnProperty` 4곳 교체**(아래 주의), 리플렉션 힌트(Jackson record, 자체 리플렉션 사용처), 리소스 힌트(`static/`, `db/schema.sql`, `dist/env.template`) | backend-dev(스파이크·힌트) + devops(빌드 파이프라인) | **높음**. 주의: native(AOT)에서는 조건부 빈이 **빌드할 때** 결정된다 — 지금 `platform.messenger`·`coding-agent` 값으로 어댑터를 고르는 `@ConditionalOnProperty`(4곳)가 실행 때 `.env`로 바뀌지 않는다(가정 — Spring Boot 공식 문서 "GraalVM Native Image Support"의 제약 절, OI-60). → 어댑터를 모두 등록하고 실행 때 고르는 선택 빈으로 바꿔야 한다. 그 밖에 spring-dotenv 동작, Windows 전용 코드 경로(`platform/Os`) 확인 | 쉬움. native 빌드는 추가 산출물일 뿐이고 JVM jar는 계속 만들 수 있다. 스파이크에서 목표 수치나 호환이 안 나오면 **JVM jar + 런타임 동봉(jlink)** 으로 바꾼다(§5 D-3 대안) |
| ④ 패키징 | nfpm(또는 jpackage 대신 단순 도구)으로 `.deb`·`.rpm`·`tar.gz` 생성, `/usr/bin/dev-agent`, `/usr/lib/systemd/user/dev-agent.service`, 설치 후 메시지. GitHub Actions에서 x86_64·aarch64 빌드 → GitHub Releases(체크섬·서명). 이어서 AUR(`dev-agent-bin`), Homebrew tap(Linux). Debian/Ubuntu 공식 저장소·Fedora 공식은 범위 밖(검토 기준이 높고 오래 걸림) | devops(`유형: 구축`, 대상: GitHub Actions·Releases) | 중간. ① glibc 버전 — 새 배포판에서 빌드하면 오래된 배포판에서 안 돈다 → 지원 하한 배포판(예: Ubuntu 22.04)에서 빌드 ② aarch64 빌드 러너 ③ 서명 키 관리(비밀값은 CI 보호 변수) | 쉬움. 배포 채널은 하나씩 추가하고 내릴 수 있다 |
| ⑤ 설치 점검·안내 | `dev-agent` 하위 명령(`doctor`·`init`·`--version`), `Doctor` 항목 보강, 홈 「시작하기」 카드, `ops/Doctor`와 같은 검사 코드 공유(§1.5) | backend-dev → frontend-dev → qa | 낮음 | 쉬움 |
| ⑥ README | 공개용(설치 중심)으로 새로 쓴다: 설치(채널별 한 줄) → CLI 로그인 → init → 첫 이슈. 현재 README의 내부 설명은 `docs/`로 | PM(초안) → 메인 세션 | 낮음 | 쉬움 |

순서 근거: ①을 먼저 해야 ②~⑤의 diff가 새 패키지 이름 위에서 한 번만 생긴다. ②를 ③보다 먼저 하는 이유는 native에서 가장 큰 불확실성(zonky 바이너리 풀기·PostgreSQL 드라이버·MyBatis 프록시)을 먼저 없애 ③의 문제 공간을 줄이기 위해서다. ⑤는 ③ 뒤에 해야 native 실행 파일의 하위 명령 구조가 정해진다. ③ 스파이크만은 ② 착수 전에 30분~1시간짜리로 미리 돌려 "native에서 Spring Web + Claude CLI 자식 프로세스가 도는지"를 먼저 보는 것을 권한다(§5 D-9).

### 1.3 DB 접근 방식 비교 (추천: `JdbcClient`)

| 기준 | ① MyBatis 유지 + native 힌트 | ② Spring Data JDBC | ③ `JdbcClient`(Spring Framework 6.1+) | ④ JPA(Hibernate) |
|---|---|---|---|---|
| native 호환 | **불확실**. 어노테이션 매퍼는 동적 프록시·리플렉션으로 결과를 매핑한다. mybatis-spring-boot-starter가 native를 공식 지원한다는 문서를 확인하지 못했다(가정, OI-60). 실험 저장소(mybatis spring-native 예제)는 직접 힌트 등록을 요구한다 | Spring 공식 AOT 지원 대상(저장소 프록시를 AOT가 처리) | **가장 좋음**. 프록시·리플렉션이 없는 평범한 호출이고 `RowMapper`를 직접 쓴다 | Spring 공식 지원. 단 바이트코드 강화·엔티티 힌트로 빌드가 가장 무겁다 |
| SQLite 지원 | SQL을 그대로 쓰므로 문제없음(문법만 고침) | **내장 Dialect 없음** — `Dialect`를 직접 구현해야 한다(공식 지원 DB: H2·HSQLDB·MySQL·MariaDB·PostgreSQL·SQL Server·Oracle·DB2, 가정·OI-60) | SQL을 그대로 씀. 문제없음 | 커뮤니티 Dialect(`hibernate-community-dialects`의 `SQLiteDialect`) 필요 — 공식 지원 밖 |
| 이미지 크기·메모리 | MyBatis + mybatis-spring 약 2~3MB, 매핑 메타데이터 상주 | Spring Data Commons + JDBC 약 3~4MB | **추가 없음**(spring-jdbc는 이미 있음) | Hibernate 약 10~15MB, 메모리 사용 가장 큼 |
| 이관 작업량 | 가장 적음(SQL 문법만): 매퍼 10개·79문장 유지. 단 native 힌트 작성·검증이 별도로 든다(양을 예측하기 어려움) | 큼: 엔티티·집계 모델링 + 커스텀 쿼리, 단순 KV 테이블(`bot_setting`)과 `ON CONFLICT` upsert가 맞지 않음 | **중간**: 매퍼 인터페이스 10개(768줄)를 같은 이름의 저장소 클래스로 바꾸고 SQL 문자열은 거의 그대로 옮긴다. 동적 SQL(`<script>`) 2곳만 자바 코드로 | 가장 큼: 엔티티 10개, 쿼리 재작성, 지연 로딩·트랜잭션 의미 변화 |
| 테스트 영향 | 매퍼를 참조하는 테스트 18개 그대로 | 18개 수정 + 저장소 테스트 신규 | 18개는 **타입 이름만** 바뀌게 설계 가능(같은 메서드 시그니처 유지). SQLite 파일(임시 디렉터리)로 저장소 통합 테스트를 새로 쓸 수 있다 — 지금은 DB 테스트가 없다 | 18개 수정 + 엔티티 매핑 테스트 |

**추천: ③ `JdbcClient`.** native에서 불확실성이 가장 적고, 의존성이 늘지 않으며(오히려 MyBatis가 빠진다), SQLite 전용 Dialect가 필요 없다. 이관량은 MyBatis 유지보다 크지만 SQL 문자열을 그대로 옮기는 기계적인 작업이고, 어차피 ②단계에서 SQL 79개를 SQLite 문법으로 다 고쳐야 하므로 그 김에 함께 옮기는 것이 이중 작업을 줄인다. 매퍼와 같은 메서드 시그니처를 유지하면 서비스 계층은 주입 타입만 바뀐다.
- 기각 이유: ① MyBatis 유지는 "native에서 돈다"를 확인하기 전까지 ③단계의 위험을 키운다(스파이크에서 MyBatis가 문제없이 돌면 차선으로 남길 수 있음). ② Spring Data JDBC는 SQLite Dialect를 직접 써야 하고 이 앱의 KV·upsert 패턴과 맞지 않는다. ④ JPA는 가장 무겁고 SQLite가 공식 지원 밖이며 경량화 목표와 반대다.

**공식 문서로 확인할 버전(가정 — 이번 실행에서 웹 문서를 열 수 없어 확인하지 못함, OI-60)**

| 대상 | 현재 알고 있는 내용(가정) | 확인할 곳 |
|---|---|---|
| Spring Boot native 지원 | 3.0부터 GraalVM native image 정식 지원. 3.x는 GraalVM 22.3 이상, Native Build Tools Gradle 플러그인(`org.graalvm.buildtools.native`) 사용. AOT에서 클래스패스·빈 정의가 빌드 때 고정되고 `@Profile`·`@ConditionalOnProperty`는 빌드 때 평가된다 | docs.spring.io/spring-boot — "GraalVM Native Image Support" 절(3.3·3.5·4.0 각 버전) |
| Spring Boot 3.3 지원 기간 | 3.3.x 오픈소스 지원은 2025년에 끝났다(가정). 공개 배포 전 3.5.x 또는 4.0.x로 올려야 할 수 있다 | spring.io/projects/spring-boot#support |
| `JdbcClient` | Spring Framework 6.1(Boot 3.2)부터. 현재 Boot 3.3.5에서 쓸 수 있다 | docs.spring.io/spring-framework — "JdbcClient" |
| sqlite-jdbc(xerial) native | 3.40.1.0부터 GraalVM native image 지원(내장 메타데이터와 Feature가 대상 플랫폼의 네이티브 라이브러리만 실행 파일에 넣는다) | github.com/xerial/sqlite-jdbc README "GraalVM native-image support" |
| SQLite `ON CONFLICT … DO UPDATE` | SQLite 3.24.0부터. sqlite-jdbc 최신판 동봉 SQLite는 3.4x 이상 | sqlite.org/lang_upsert.html |
| Claude Code CLI 설치 | npm 전역 설치(Node.js 필요) 외에 Node가 필요 없는 네이티브 설치 방법이 있을 수 있다 | docs.anthropic.com — Claude Code 설치 |

### 1.4 기존 사용자 데이터 이관과 버전

**버전: 3.0.0(major)이 맞다.** 버전 규칙(CLAUDE.md 「버전」)의 major 기준 "설정 키·DB 스키마 비호환, 실행 방식 변경"에 세 가지가 모두 해당한다 — `DB_URL`(PostgreSQL JDBC) 의미가 바뀌고, 스키마가 다른 DB로 가며, jar + JDK 실행이 native 실행 파일 + 사용자 unit으로 바뀐다. ②와 ③을 따로 내면 major를 두 번(3.0.0, 4.0.0) 올리게 되므로 한 번에 묶어 3.0.0으로 내고, 중간 확인은 `3.0.0-alpha.N` 사전 배포로 한다. ①(정리·이름 변경)은 사용자에게 보이는 동작이 없으므로 2.7.x 패치로 먼저 낼 수 있다.

**데이터 이관 선택지**

| 안 | 내용 | 옮기는 것 | 비용 | 위험 |
|---|---|---|---|---|
| A. 구성만 옮김(추천) | 2.7.x 화면의 「구성 묶음 내보내기」(`admin/BundleController` — 스킬·사용자 MCP·루틴·에이전트 설정·대상 프로젝트) → 3.0.0에서 가져오기. 이력은 옮기지 않고 PostgreSQL DB를 보관(되돌리기용) | 설정 전부 | 거의 없음(기존 기능). 3.0.0에서 가져오기 형식만 유지 | 이슈 세션·이벤트·리서치 기록·사용량·알림 기록이 새 설치에서 안 보인다 |
| B. 이력까지 옮김 | 2.7.x 마지막 패치에 일회성 "SQLite로 내보내기" 명령을 넣는다(PostgreSQL 드라이버가 아직 있는 JVM 판에서 3.0.0 스키마의 SQLite 파일을 만든다) | 전부 | dba 설계 + backend-dev 작업 1건. 3.0.0 스키마가 확정된 뒤에만 만들 수 있다 | 날짜·자동 증가 키 변환 오류. 사용자 한 명만 쓰는 기능에 코드가 든다 |
| C. 옮기지 않음 | 새로 설치 | 없음 | 없음 | 설정을 손으로 다시 입력 |

**추천 A.** 사용자가 한 명이고(핵심 전제 1) 이력 데이터는 조회용이라 새 설치에서 꼭 필요하지 않다. 공개 사용자에게는 이관할 데이터가 없다. 이관 절차의 필수 조건: 진행 중인 이슈 세션이 모두 DONE/ABORTED이거나 대기 상태일 것(worktree가 작업 디렉터리에 남는다), `.env`의 `ISSUE_WORK_DIR`을 새 설치에서도 같은 경로로 두거나 비울 것. 이력이 꼭 필요하면 B를 ② 끝에 추가 작업으로 낸다.

### 1.5 설치 점검·안내 방안

원칙: **자격증명은 화면에서 입력받지 않는다**(현행 규칙 — `.env` + 재시작). 점검 로직은 `ops/Doctor` 하나만 두고 세 입구가 같은 결과를 보여 준다.

| 입구 | 시점 | 내용 |
|---|---|---|
| 패키지 설치 후 메시지(postinst) | `apt install` 직후 | 서비스는 **자동으로 켜지 않는다**(CLI 로그인 전이라 실패한다). 다음 세 줄만 출력: ① Claude Code CLI 설치·로그인 방법 링크 ② `dev-agent init` ③ `systemctl --user enable --now dev-agent` + `loginctl enable-linger $USER`(로그아웃 뒤에도 돌게) |
| `dev-agent init` | 사용자가 한 번 | `~/.config/dev-agent/.env`를 틀(`dist/env.template`)로 만들고, `GITHUB_TOKEN` 등 필수 값을 터미널에서 묻는다(입력 숨김, 비우면 건너뜀). 마지막에 `doctor`를 실행 |
| `dev-agent doctor` | 언제든 | 웹 서버를 띄우지 않고 검사만 돌려 표로 출력, FAIL이 있으면 종료 코드 1. 항목은 현재 `Doctor`(실행 환경·DB·코딩 에이전트·Claude 로그인·작업 디렉터리·메신저) + 신규: git 버전, SQLite 파일 쓰기 가능·남은 디스크, 8777 포트 사용 여부, systemd linger 켜짐(Linux), `GITHUB_TOKEN` 설정 **여부만**(값 출력 금지). 각 항목에 "고치는 방법" 한 줄(현행 `hint`). Windows 전용 「Git Bash」 항목은 Windows에서만 |
| 홈 「시작하기」 카드 | 화면 첫 방문, doctor에 FAIL/WARN이 있을 때 | 단계 마법사가 아니라 체크리스트 카드 하나: CLI 설치 → 로그인 → 토큰(.env 경로와 `dev-agent init` 안내) → 대상 프로젝트 고르기(기존 「GitHub에서 고르기」로 이동). 모두 통과하면 사라짐. 기존 `/api/system/doctor` 재사용(60초 캐시) |

데이터 위치는 XDG를 따른다: 설정 `~/.config/dev-agent/.env`, 데이터(SQLite 파일·작업 디렉터리·리서치 첨부) `~/.local/share/dev-agent/`. 지금의 "실행 디렉터리 기준" 경로는 소스 실행(JVM)에서만 기본값으로 남긴다.

**왜 시스템 unit이 아니라 사용자 unit인가**: Claude Code CLI의 구독 로그인 정보는 로그인한 사용자 홈(`~/.claude/`)에 있다. 전용 시스템 계정(`User=dev-agent`)으로 돌리면 그 계정으로 다시 로그인해야 하고 CLI도 그 계정 PATH에 있어야 한다. 사용자 unit은 root가 아니므로 NFR-303(root 금지)의 취지를 지킨다. NFR-303 문구("전용 계정")는 "root가 아닌 계정, 기본은 로그인한 사용자"로 바꾼다.

### 1.6 크로스플랫폼 범위

| 대상 | 제안 | 근거 |
|---|---|---|
| Linux x86_64·aarch64 | **정식 지원**(native 패키지) | 목표 |
| macOS | 3.0.0 범위 밖. Homebrew tap을 낼 때 macOS native 빌드를 추가 검토(OI) | 빌드 러너·서명(공증) 비용 |
| Windows(개발 PC) | **소스 실행 경로만 유지**: `gradlew bootRun` 또는 JVM jar + SQLite. 배포물·설치 점검의 Windows 항목은 유지하되 패키지는 내지 않는다 | sqlite-jdbc가 Windows 네이티브 라이브러리를 포함하므로 추가 비용이 거의 없다. 이 저장소를 고치는 개발 PC가 Windows이고 플랫폼 관리(FR-606)도 개발 PC에서 쓴다. `platform/Os`·`ClaudeCliLocator`의 OS 분기는 그대로 |

### 1.7 공개용 정리 목록과 제3자 고지

**정리 목록(①단계)** — 공개 저장소에 남으면 안 되거나 오해를 부르는 것

| # | 대상 | 조치 |
|---|---|---|
| 1 | `deploy/README.md`·`deploy/env.server.example`의 Tailscale·공유 PostgreSQL 절차, `deploy/bin/resolve-db.sh`, `deploy/sql/create-db.sql`, `deploy/smoke/` | 패키지가 unit을 깔게 되면 삭제. 원격 접속은 README의 "선택: 원격에서 열기(리버스 프록시·Tailscale 예시)" 한 절로 |
| 2 | `docker-compose.yml`(PostgreSQL 컨테이너, M6 주석) | 삭제(SQLite 전환 뒤 쓸 일 없음) |
| 3 | `build.gradle`의 `M2`·`M3` 주석, "Enterprise 구독" 문구, zonky 의존성 | 정리·삭제(②와 함께) |
| 4 | CLAUDE.md 「Draft MR(→develop)」·develop 컨벤션(OI-59), 사내·서버 전제 문장 | README 기준으로 고침(메인 세션) |
| 5 | `docs/`의 개인 서버 사양(01 CON-01·02·06의 포트 목록·사양·공유 DB 연결 수, 04 §9 서버 배포), 00-INDEX 「배포 대상」·「접근 경로」 | 공개용으로 일반화하거나 삭제(PM, 모드 C/E) |
| 6 | `docs/tasks/`·`results/`의 과거 지시서·설명서(서버 경로·로그 조각 가능성) | 비밀값·주소 검색 후 문제 있는 줄만 가림. 지시서 이력은 남김(ID 유지) |
| 7 | `LICENSE` 저작권 표기 | 배포 이름·저작권자 표기 확인(사용자) |
| 8 | git 이력 전체 비밀값 검사 | gitleaks 등으로 검사, 발견 시 키 교체 후 판단(이력 재작성은 공개 원격에 영향 — 사용자 결정) |
| 9 | 패키지 `io.github.lib0823.devagent`(153개 파일), `group = 'io.github.lib0823'` | §5 D-1 결정대로 이동 |
| 10 | 화면의 Pretendard CDN(`cdn.jsdelivr.net`) | `static/vendor/`로 들이고 고지 추가(OI-56 — 외부망 없이 동작). 폰트 라이선스(SIL OFL 1.1, 가정) 확인 |
| 11 | `README.md`의 서버·개인 환경 설명 | ⑥에서 새로 씀 |

**제3자 고지(`THIRD-PARTY-NOTICES.md`, 신규)** — 배포물에 함께 넣는다

| 구성 요소 | 라이선스(가정 — 각 배포본의 LICENSE로 확인) | 형태 |
|---|---|---|
| highlight.js 11.12.0 (`static/vendor/highlight/`) | BSD-3-Clause — 저작권 고지·조건·면책 문구를 배포물에 포함해야 한다 | 소스에 동봉(현재 LICENSE 있음) |
| Pretendard(들일 경우) | SIL OFL 1.1 | 동봉 |
| Spring Boot·Spring Framework·Tomcat·Jackson·HikariCP | Apache-2.0 | 실행 파일에 정적 포함 |
| sqlite-jdbc(xerial) | Apache-2.0, 동봉 SQLite는 퍼블릭 도메인 | 정적 포함 |
| spring-dotenv | MIT(가정) | 정적 포함 |
| GraalVM native image로 만든 실행 파일의 런타임 부분(Substrate VM) | GPLv2 + Classpath Exception(가정) — 생성 실행 파일 배포에 제약 없음 | 확인만 |

Gradle 라이선스 보고 플러그인으로 의존성 목록을 자동 생성해 빠짐을 막는 것을 권한다(devops/backend-dev ①단계).

### 1.8 화면 범위

- **유지**: 빌드 없는 정적 HTML·`ui.js`·`admin.js`. React·Vite·Node 빌드는 들이지 않는다(배포 패키지 빌드에 Node가 끼면 CI·재현 빌드가 어려워진다. 화면 전체 0.5MB).
- **3.0.0 범위에 넣는 것**: ① Pretendard vendoring(외부망 없이 동작) ② 홈 「시작하기」 카드 ③ 화면에 보이는 서버 전제 문구(Tailscale 등) 정리.
- **3.0.0 범위 밖(별도 제안 권고)**: ES 모듈 정리, vendored Preact+htm. 배포와 무관하고 화면 전체를 건드려 회귀 위험이 커서 한 묶음에 넣으면 3.0.0이 늦어진다. OI-35·40·56·58(좁은 화면 넘침)과 함께 "화면 정리" 제안으로 따로 기획한다.
- 이에 따라 FR-501(React SPA)·T-014(보류)는 폐기 또는 "바닐라 정리"로 바뀐다 — §5 D-6.

### 영향

| 문서 | 절 | ID | 변경 |
|---|---|---|---|
| 00 | 기술 스택 확정 | — | DB: PostgreSQL 16 → **SQLite**(sqlite-jdbc), 백엔드: MyBatis → `JdbcClient`, 실행 형태: GraalVM native + systemd 사용자 unit, 배포 대상: Linux x86_64·aarch64 패키지, 화면(최종): React SPA → 바닐라 유지. 「접근 경로(Tailscale)」·「서버 DB」 행 일반화 |
| 00 | 핵심 전제 2·5 | — | 2: 루프백 바인드는 유지, "외부로 여는 일은 Tailscale" → "사용자가 고른 리버스 프록시·Tailscale 등(선택)". 5의 SPA 문장 삭제 |
| 01 | §1·§2.1 | — | 목적에 "공개 배포" 추가, Phase 6(배포) 추가 |
| 01 | §4.7 (신규 영역) | FR-701~FR-707 (신규) | FR-701 SQLite 단일 파일 저장, FR-702 native 실행 파일, FR-703 `.deb`·`.rpm`·`tar.gz` 배포, FR-704 systemd 사용자 unit, FR-705 `dev-agent doctor`·`init`, FR-706 홈 시작하기 카드, FR-707 구성 묶음으로 2.x 설정 이관 |
| 01 | §4.5 | ~~FR-501~~ (폐기 또는 변경) | React SPA 폐기(D-6) |
| 01 | §5 | NFR-101~NFR-103 (신규), NFR-601 (신규), NFR-303 (변경) | 101 배포물 크기, 102 대기 메모리, 103 기동 시간, 601 외부망 없이 동작(CDN 의존 0), 303 문구 |
| 01 | §6 | CON-01·02·06 | 개인 서버 사양 삭제·일반화 |
| 02 | §4.2 D-1·D-3 | D-13~ (신규) | 접근 제어·DB 결정 갱신, DB 접근 방식(`JdbcClient`)·native·데이터 위치(XDG) 결정 기록, 어댑터 실행 때 선택 구조 |
| 03 | 전체 | — | PostgreSQL DDL → SQLite DDL, 타입 대응표, 동시성 설정(WAL·busy_timeout) — dba 설계 결과로 |
| 04 | §5·§8·§9 | — | 빌드(native·패키징·CI), 로컬 실행(JVM 경로), 배포(패키지 설치 절차), 패키지 이름 |
| 05 | — | — | 변경 없음(가정 — API 형식은 그대로. doctor 응답에 항목만 추가) |
| 06 | 홈 | — | 「시작하기」 카드 + 모바일 동작(390px: 카드 한 열, 항목 세로 나열) |
| 07 | — | TC-040~ (신규) | 패키지 설치·doctor·SQLite 동시 쓰기·native 기동 시험 |
| 신규 | `THIRD-PARTY-NOTICES.md`(저장소 루트, 코드 영역) | — | 제3자 고지 |

### 변경 전 → 후 요약

- 전: 개인 서버 한 대 전용. jar 125MB + JDK + PostgreSQL(공유 또는 내장 zonky) + 손으로 쓴 systemd unit + Tailscale. MyBatis 어노테이션 매퍼. 화면은 장차 React SPA.
- 후: Linux용 공개 패키지. 실행 파일 하나(native, 목표 ≤ 100MB·대기 ≤ 80MB·기동 ≤ 1초) + SQLite 파일 하나 + 패키지가 까는 사용자 unit. `JdbcClient`. 화면은 빌드 없는 바닐라 유지. 3.0.0.

### 리뷰어

| 칸 이름 | 관점 |
|---|---|
| backend-dev (java-reviewer) | §1.3 `JdbcClient` 추천의 이관량 추정(매퍼 10개·79문장·테스트 18개), `@ConditionalOnProperty` → 실행 때 선택 구조, native 힌트가 필요한 곳(자체 리플렉션 사용처, record·Jackson), `dev-agent doctor`를 Spring 없이 돌리는 구조 |
| dba (dba) | SQLite 전환 위험: `now()`·`timestamptz`·`bigserial`·`ON CONFLICT` 대응, 날짜 저장 형식(TEXT ISO-8601 vs INTEGER epoch), 동시 쓰기(워커 2 + 리서치 1 + 스케줄러 3, Hikari 5) 설계, §1.4 이관안 A/B |
| devops (devops) | §1.2 ③·④: native 빌드 CI(x86_64·aarch64, glibc 하한), nfpm 패키징, 사용자 unit·linger, Releases 서명, AUR·Homebrew 순서, §1.1 목표 수치의 현실성 |
| frontend-dev (typescript-reviewer) | §1.8 화면 범위(ES 모듈·Preact 제외 판단), Pretendard vendoring, 「시작하기」 카드 |
| 보안 (security-reviewer) | 공개 전 비밀값 이력 검사, §1.7 정리 목록의 빠짐, `dev-agent init`의 토큰 입력·파일 권한(0600), 사용자 unit의 노출면, 릴리스 서명 |

---

## 2. 리뷰

리뷰어는 이 파일을 수정하지 않고 응답으로 리뷰를 반환한다. PM이 **원문 그대로** 아래 칸에 옮긴다. 형식(찬성/우려/대안)을 벗어난 리뷰도 버리지 않고 원문을 남기며, 판단할 수 없는 부분은 우려로 분류한다.

**전문 리뷰(1a~1e)는 돌리지 않았다** — 사용자 결정(2026-12-04): 리뷰 없이 사용자가 §3.1 항목을 직접 정했다. 위 리뷰어 표의 관점은 각 단계 지시서의 검토 에이전트(지시서당 1회)와 PM 검수가 대신 본다(§3.3 결정 근거).

---

## 3. 결정

> 범위·기술 스택이 바뀌고 요구사항(FR-501)을 폐기하므로 PM이 단독으로 결정하지 않는다. 리뷰를 반영한 뒤 상태를 `사용자 판단 대기`로 두고 아래 항목을 사용자가 정한다.
> → **2026-12-04 사용자가 결정했다**(§3.3). §3.1·§3.2는 결정 전 선택지 기록으로 남긴다.

### 3.1 사용자가 정할 항목

| # | 항목 | 선택지 | PM 추천 | 근거 |
|---|---|---|---|---|
| D-1 | Java 패키지 이름 | a. `io.github.<GitHub 계정>.devagent`(공개 원격 계정 기준) / b. `dev.devagent`(도메인 `devagent.dev` 보유 필요) / c. `org.devagent`(도메인 보유 필요) | **a** | Maven Central 관례상 `io.github.<계정>`은 도메인 없이 소유를 증명할 수 있다. b·c는 도메인을 사지 않으면 남의 이름을 쓰는 셈이다 |
| D-2 | 배포 패키지·명령 이름 | a. `dev-agent`(현행 jar 이름) / b. `devagent` / c. `dev-agent-platform`(저장소 이름) | **확인 후 결정. 충돌이 없으면 a** | 제품 이름 "Dev Agent"·jar 이름과 같아 혼동이 없다. 다만 일반적인 낱말이라 기존 패키지와 겹칠 가능성이 높다(가정, OI-61). 충돌 확인 방법은 §3.2 |
| D-3 | 런타임 형태 | a. GraalVM native(③단계 스파이크 통과 조건) / b. JVM jar + jlink 최소 런타임 동봉(약 50~60MB, 가정) / c. JVM jar + 시스템 JDK 의존 | **a, 스파이크 실패 시 b** | 메모리·기동 목표는 a만 맞출 수 있다. b는 호환 위험이 없어 대안으로 둔다 |
| D-4 | DB 접근 방식 | MyBatis 유지 / Spring Data JDBC / `JdbcClient` / JPA | **`JdbcClient`** | §1.3 |
| D-5 | 기존 데이터 이관 | A. 구성만 / B. 이력까지 / C. 없음 | **A** | §1.4 |
| D-6 | FR-501(React SPA)·T-014 처리 | a. 폐기하고 "바닐라 유지"를 요구사항으로 / b. "바닐라 + ES 모듈 정리"로 변경해 별도 제안 / c. 보류 유지 | **a + 화면 정리는 별도 제안** | 사용자 방향(React 전환 안 함). 3.0.0 범위를 줄인다(§1.8) |
| D-7 | 지원 범위 | a. Linux 정식 + Windows 소스 실행 유지 / b. Linux 전용(Windows 분기 삭제) / c. Linux + macOS | **a** | §1.6. 개발 PC가 Windows라 b는 개발 흐름을 바꾼다 |
| D-8 | 배포 채널 순서 | GitHub Releases(.deb·.rpm·tar.gz) → AUR → Homebrew tap → (선택) 자체 APT/RPM 저장소 | **이 순서. 공식 배포판 저장소는 범위 밖** | 앞의 것일수록 우리가 통제할 수 있고 심사가 없다 |
| D-9 | native 스파이크를 ② 전에 먼저 할지 | a. ① 직후 짧은 스파이크 → ② → ③ / b. 계획 순서대로 | **a** | 스파이크 결과가 D-3·D-4를 뒤집을 수 있으므로 큰 이관(②) 전에 확인하는 것이 싸다 |
| D-10 | Spring Boot 버전 올림 | a. ① 또는 ② 전에 지원 중인 3.5.x(또는 4.0.x)로 / b. 3.3.5 유지 | **a(공식 지원 기간 확인 후)** | 공개 배포물이 지원 끝난 프레임워크 위에 있으면 보안 패치를 못 받는다(가정, OI-60). native 지원도 새 버전일수록 낫다 |
| D-11 | git 이력 비밀값 처리 | 검사 결과에 따라: 키 교체만 / 이력 재작성 | **검사 먼저, 발견 시 키 교체를 우선** | 이미 공개 원격이 있어 이력 재작성의 효과가 제한적이다 |
| D-12 | 원격 접속 안내 | a. README에 Tailscale·리버스 프록시 예시만 / b. 앱이 `0.0.0.0` 바인드 설정 제공 | **a** | 핵심 전제 2(루프백 바인드) 유지. 인증이 없는 앱을 네트워크에 직접 열 수 없다 |

### 3.2 이름 충돌 확인 방법 (D-1·D-2)

결정 전에 메인 세션 또는 사용자가 아래를 확인하고 결과를 OI-61에 적는다(PM은 외부 사이트에 접속하지 않았다).

1. **여러 배포판 한 번에**: repology.org에서 후보 이름 검색 — Debian·Ubuntu·Fedora·Arch·AUR·Homebrew·nixpkgs 등의 같은 이름 패키지를 한 화면에 보여 준다.
2. **배포판별**: `apt-cache policy <이름>`·packages.ubuntu.com·packages.debian.org / `dnf info <이름>`·Fedora 패키지 검색 / aur.archlinux.org 검색 / `brew info <이름>`·formulae.brew.sh.
3. **명령 이름 충돌**: 대표 배포판 컨테이너에서 `command -v <이름>`, Debian의 "Contents" 검색으로 `/usr/bin/<이름>`을 가진 패키지가 있는지.
4. **Java 패키지**: Maven Central(search.maven.org)에서 groupId 검색. b·c안이면 도메인 등록 여부(whois).
5. **프로젝트 이름**: GitHub에서 같은 이름의 저장소·조직, 상표 여부(간단 검색).
6. **systemd unit 이름**: 후보 이름의 `.service`가 다른 패키지에 있는지(2번 Contents 검색과 함께).

### 3.3 결정 기록

- **결정**: **수정 채택** — 사용자 결정(2026-12-04). 전문 리뷰 없이 사용자가 아래를 직접 정했다.

| # | 결정 | 제안 대비 |
|---|---|---|
| D-1 | Java 패키지 **`io.github.forgestead`**. 하위 패키지는 **바로 아래**에 둔다(예: `io.github.forgestead.issue`, 진입 클래스 `io.github.forgestead.<진입 클래스>`). Maven 좌표는 groupId `io.github.forgestead`·artifactId `forgestead`. GitHub 조직 `Forgestead`는 사용자 소유. 개인 계정 이름은 넣지 않는다 | 바뀜(제안 a는 계정 기준 `.devagent`) |
| D-2 | 배포 패키지·명령 이름 **`forgestead`**. 충돌 없음 — 메인 세션 확인: npm·PyPI·crates·Maven Central·Homebrew·AUR·repology·GitHub 저장소에 없고, 웹 검색에 같은 이름의 제품이 없으며, `.com`·`.dev`·`.io`·`.org`가 DNS에서 주소를 돌려주지 않는다. **OI-61 해소**. 화면 표시 이름·환경변수 접두어(`DEV_AGENT_*`)·로그·unit·데이터 경로 이름은 OI-63 | 바뀜(제안 a `dev-agent`) |
| D-3 | 런타임 **GraalVM native image**. 시험 빌드(D-9)가 실패하면 **jlink 런타임 동봉**(JVM jar + 최소 런타임) | 제안대로(a, 실패 시 b) |
| D-4 | DB 접근 **`JdbcClient` + SQLite** | 제안대로 |
| D-5 | 데이터 이관 **A. 구성만 옮김** + 추가 요구 둘. ⓐ **연동 설정 화면**: GitHub·Telegram 등의 자격증명을 화면에서 입력·변경한다 — 현행 원칙("구현체 전환·자격증명은 화면에 두지 않는다(.env + 재시작)", `CLAUDE.md`)을 바꾼다. 토큰은 DB가 아니라 **권한 600 설정 파일**에 두고 화면에는 **가려서** 보여 준다(메인 세션 의견 채택 — 세부는 OI-66). ⓑ 사용자의 **현재 연동 값은 새 설정에 채워진 상태로** 옮긴다. 서버에 반영할 때 **서버 안에서** 옮기고 대화·저장소·로그로 값이 지나가지 않게 한다 | 추가(제안 §1.5 "자격증명은 화면에서 입력받지 않는다"를 바꿈) |
| D-6 | 화면은 **빌드 없는 바닐라 유지**. **FR-501(React SPA)·T-014 폐기**(02 D-9·D-12, OI-13도 함께 정리). Hono도 검토했으나 TS 서버 프레임워크이고 화면용 `hono/jsx/dom`은 빌드 단계가 필요해 채택하지 않음. 나중에 전용 데스크톱 앱(Tauri/Electron으로 웹 화면 감싸기)을 만들 계획이 있어 화면은 웹으로 둔다 | 제안대로(a) + 근거 추가 |
| D-7 | **Linux(x86_64·aarch64)와 Windows(x86_64) 정식 지원**, **macOS는 Homebrew로 함께 지원(arm64 우선)**. Windows 상시 실행 방식과 설치 점검의 Windows 항목을 단계 계획에 넣는다(OI-65) | 바뀜(제안 a는 "Windows 소스 실행만", macOS 범위 밖) |
| D-8 | **GitHub Releases가 주 채널**. Linux `.deb`·`.rpm`·`tar.gz`, Windows `zip`(winget·scoop은 나중), macOS는 `Forgestead/homebrew-tap` 저장소의 formula가 Releases 파일을 가리킨다. 배포판 공식 저장소는 범위 밖, AUR는 나중 | 바뀜(제안은 Releases → AUR → Homebrew tap, Windows·macOS 배포물 없음) |
| D-9 | native **시험 빌드를 DB 교체(②)보다 먼저** 한다 | 제안대로(a) |
| D-10 | **Spring Boot 4.1.x**. 메인 세션이 확인한 OSS 지원 기간(2차 자료): 3.3 2025-06 종료, 3.5 2026-06 종료, 4.0 2026-12쯤, 4.1 2027-07까지 — spring.io 공식 표로 한 번 더 확인한다(T-045 범위). 메인 앱 올림은 시험 빌드 뒤 ②-0(§3.4) — **2026-12-07 변경: 4.2.x(조건부), §3.7** | 바뀜(제안은 3.5.x 또는 4.0.x) |
| D-11 | 공개 전 **git 이력 비밀값 검사를 먼저** 한다. 발견되면 **키 교체를 우선**한다(이력 재작성은 그 뒤 판단) | 제안대로 |
| D-12 | 앱은 당분간 **루프백 바인드만**. README에 리버스 프록시·Tailscale 예시를 둔다 | 제안대로(a) |
| 라이선스 | **MIT → Apache License 2.0**. 조직 저장소가 2026-12-04 Apache-2.0으로 바꾼 것에 맞춘다. `LICENSE`·`NOTICE`·제3자 고지(highlight.js BSD-3 등) 정리를 ①단계에 넣는다. 저작권 표기 문구는 OI-64 | 추가 |
| 저장소 | 작업은 **개인 저장소**(remote `personal`, 브랜치 `feature/personal-server`)에서 계속한다. 조직 저장소 `Forgestead/Dev-Agent-Platform`은 건드리지 않는다. **따로 진행하고 마지막에 한 번 합친다**(§3.5) | 추가 |

- **결정 근거**: 리뷰를 돌리지 않아 처리할 리뷰 우려는 없다. §1 리뷰어 표의 관점은 단계별로 이렇게 대신 본다 — 보안(비밀값 이력·정리 목록 빠짐)은 T-043 검사와 PM 검수, 패키지 이름 변경의 배선 오류는 T-044 기동 확인, native·`@ConditionalOnProperty`·sqlite-jdbc 호환은 T-045 실측, SQLite 동시 쓰기·타입 대응은 ② dba 설계(`유형: 설계`), 빌드 파이프라인·서명·glibc 하한은 ④ devops, 연동 설정 화면(D-5 ⓐ)의 토큰 입력·파일 권한·응답 노출은 ⑤ 지시서의 security-reviewer 1회. PM이 정한 것: D-1 하위 패키지 위치(아래), ① 지시서 분할(T-043·T-044), Spring Boot 4.1 올림을 시험 빌드와 분리(§3.4 ②-0), 시험 빌드 방식(§3.6).
- **D-1 하위 패키지 — PM 판단과 근거**: `io.github.forgestead` 바로 아래(`.forgestead`를 한 번 더 두지 않음). ① 제품(배포) 이름이 조직 이름과 같아서 `io.github.forgestead.forgestead`는 같은 낱말 반복일 뿐 구분 정보가 없다. ② 조직에 계획된 다른 산출물(Homebrew tap, 데스크톱 앱 Tauri/Electron)은 Java 패키지를 만들지 않는다. ③ 이름 변경이 접두어 한 번 치환(`io.github.lib0823.devagent` → `io.github.forgestead`)으로 끝나 조직 저장소에서 같은 스크립트를 다시 돌리기 쉽다(§3.5). 조직에 두 번째 Java 산출물이 생기면 지금 최상위 하위 패키지(`admin`·`agent`·`boot`·`command`·`config`·`issue`·`llm`·`maintain`·`mcp`·`messenger`·`notify`·`ops`·`platform`·`research`·`routine`·`skill`)와 겹치지 않는 이름(`io.github.forgestead.<산출물>`)을 쓴다.
- **수정 사항**(제안 대비): D-1 계정 이름 대신 조직 이름 / D-2 `forgestead` / D-5 연동 설정 화면·현재 값 서버 안 이관 추가 / D-7 Windows 정식·macOS 함께 / D-8 Windows zip·macOS tap, AUR는 나중 / D-10 4.1.x / 라이선스 Apache-2.0 / 저장소 분리 진행·마지막 합치기(이름 변경은 스크립트 단독 커밋) / 단계 순서는 §3.4로 다시 씀.
- **결과**: 00-INDEX 2.36(기술 스택·핵심 전제·OI-13·59·60·61·62 정리, OI-63~66 등록), 01 0.5(목적·Phase 6·~~FR-501~~ 폐기·FR-701~FR-709·NFR-101~103·NFR-303·NFR-601·CON-04·07), 02 0.18(원칙·§4.1·~~D-9~~·~~D-12~~ 폐기·D-13~D-17), 04 0.25(§1·§4·§5·§6·§7). 작업 T-043·T-044·T-045는 **다음 PM 호출에서 발행**(토큰 규칙 — 이번 호출에 고친 문서가 3개를 넘음).
- **결정일**: 2026-12-04

### 3.4 확정 단계 계획 (§1.2를 대신함)

각 단계는 끝에서 `gradlew test`가 전부 통과하고(NFR-402) 앱이 뜨는 상태로 끝낸다. **지시서는 ①과 ③-0만 낸다.** ②-0 이후는 앞 단계 결과를 보고 PM이 단계마다 낸다.

| 순서 | 단계 | 내용 | 담당 | 지시서 | 버전 |
|---|---|---|---|---|---|
| 1 | ①-a 공개 전 검사·라이선스 | git 이력 전체 비밀값 검사(결과에는 **위치만**, 값 없음) + 작업 트리의 개인 정보(서버 주소·계정 이름·로컬 홈 경로·회사 메일) 검사 → 코드·설정의 것은 고치고 `docs/`의 것은 위치만 보고. `LICENSE` Apache-2.0 원문 교체, `NOTICE` 신설, `THIRD-PARTY-NOTICES.md` 신설, README 라이선스 절, CLAUDE.md MR·develop 두 줄(OI-59) | backend-dev | **T-043** | 그대로 |
| 1 | ③-0 native 시험 빌드 | §3.6. ①과 병렬 가능(별도 디렉터리) | backend-dev | **T-045** | 그대로 |
| 2 | ①-b 이름 변경 | 저장소에 둔 스크립트로 Java 패키지·`group`·jar 이름(`forgestead.jar`)과 그 참조를 바꾼 **단독 커밋**. 커밋 순서: 스크립트 추가 → 스크립트 실행 결과만 → 버전 2.7.5. T-043에서 비밀값이 나오면 키 교체(사용자) 뒤 착수 | backend-dev | **T-044**(T-043 뒤) | 2.7.5 |
| 2 | ①-c 문서 공개용 정리 | §1.7 #5·#6: 01 CON-01·02·06, 02 §5, 04 §9, 00 「배포 대상」·「접근 경로」 일반화, `docs/tasks/`·`results/`의 주소·경로는 T-043 보고 위치만 가림(ID·이력 유지) | PM(모드 C) | 없음 | — |
| 3 | ②-0 Spring Boot 4.1.x 올림 | 메인 앱을 JVM 판 그대로 4.1.x로(T-045가 찾은 비호환 목록 기준, MyBatis 매퍼는 그대로). JDK 기준(17/21/25)도 이때 정한다 | backend-dev → qa | T-045 판정 뒤 | 2.7.x patch |
| 4 | ② DB 계층 교체 + SQLite | §1.2 ② 그대로(dba 설계 → backend-dev 이관 → qa) | dba → backend-dev → qa | 미발행 | 3.0.0-alpha.N |
| 5 | ③ native 본 작업 | `@ConditionalOnProperty` 4곳 → 실행 때 선택하는 구조(02 D-16), 리플렉션·리소스 힌트, Linux·Windows·macOS 빌드 확인. D-3이 jlink로 바뀌면 런타임 동봉 구성 | backend-dev | 미발행 | 3.0.0-alpha.N |
| 6 | ④ 패키징·배포 | GitHub Actions: Linux x86_64·aarch64, Windows x86_64, macOS arm64 빌드 → Releases(`.deb`·`.rpm`·`tar.gz`·`zip`, 체크섬·서명). `Forgestead/homebrew-tap` formula. 명령·unit 이름 `forgestead`. 상시 실행: Linux systemd 사용자 unit, Windows 방식(OI-65), macOS `brew services`(가정). glibc 하한 배포판에서 빌드 | devops | 미발행 | 3.0.0-alpha.N |
| 7 | ⑤ 설치 점검·연동 설정 | `forgestead doctor`·`init`·`--version`, `Doctor`의 Windows·macOS 항목, 홈 「시작하기」 카드, **연동 설정 화면**(D-5 ⓐ, FR-708), **현재 연동 값 서버 안 이관**(D-5 ⓑ, FR-709), Pretendard vendoring(§1.7 #10, NFR-601). `CLAUDE.md` 자격증명 원칙 문장 교체(메인 세션) | backend-dev → frontend-dev → qa, security-reviewer 1회 | 미발행 | 3.0.0-alpha.N |
| 8 | ⑥ README·3.0.0 | 공개용 README(설치 채널별 한 줄, 리버스 프록시·Tailscale 예시 — D-12). 서버에 3.0.0 반영 + D-5 ⓑ 이관 실행(메인 세션, 서버 안) | PM 초안 → 메인 세션 | 미발행 | 3.0.0 |
| 9 | 최종 합치기 | §3.5 | 사용자·메인 세션 | 그때 기획 | 그때 정함 |

순서 근거: ①-a를 가장 먼저 하는 것은 D-11(검사 먼저). ③-0은 별도 디렉터리에서 돌아 ①과 겹치지 않으므로 병렬로 둬 D-3 판정을 앞당긴다. ①-b는 비밀값 결과를 본 뒤(키 교체가 먼저일 수 있다) 다른 진행 작업이 없을 때 단독으로 한다. ②-0(Boot 4.1)을 ② 앞에 따로 두는 것은 프레임워크 올림의 회귀와 DB 교체의 회귀를 한 diff에 섞지 않기 위해서다 — T-045에서 올림을 함께 하지 않은 이유도 같다(시험 빌드는 버릴 수 있는 실험이고, 메인 앱 올림은 남는 변경이다).

### 3.5 저장소와 합치기

- **공통 이력**: 조직 저장소 `Forgestead/Dev-Agent-Platform`은 이 저장소의 이력을 `e6003c1`(2.7.4)까지 이어받았다. 그 뒤 조직 쪽은 2.8.0(「legacy 작업 공간 병합」)·CI·Git 규칙·Apache-2.0을, 개인 쪽(remote `personal`, `feature/personal-server`)은 이 제안의 단계를 따로 진행한다. 공통 조상은 `e6003c1`이다.
- **방식**: 사용자 결정 — **따로 진행하고 마지막에 한 번 합친다.** 그 전까지 조직 저장소는 건드리지 않는다(읽기용 remote 추가·fetch도 하지 않는다).
- **합치기 쉽게 하는 규칙**(지시서에 반영):
  1. 패키지·jar 이름 변경은 **스크립트로 만든 단독 커밋**이다. 스크립트는 저장소에 둔다(T-044). 합칠 때는 조직 저장소 쪽에서 **같은 스크립트를 먼저 돌려 커밋한 뒤** 두 쪽을 합친다 — 이름 차이로 생기는 충돌이 사라지고 실제 내용 충돌만 남는다. 그래서 스크립트는 바꿀 파일 목록을 고정하지 않고 실행 때 찾으며(조직 쪽에만 있는 파일도 바뀌게), 두 번 돌려도 결과가 같다(멱등).
  2. 이름 변경 커밋에 **다른 수정을 섞지 않는다**(버전 올림도 다음 커밋으로).
  3. `LICENSE`는 Apache-2.0 공식 원문을 고치지 않고 쓴다(조직 쪽과 같은 내용 기대). `NOTICE`의 저작권 문구는 합칠 때 조직 쪽에 맞춘다(OI-64).
  4. 버전 번호: 조직 쪽이 2.8.0을 썼으므로 개인 쪽은 3.0.0 전까지 **2.7.x 패치만** 쓴다(같은 번호에 다른 내용이 생기지 않게). 합친 뒤의 번호는 그때 정한다.
  5. 큰 변경(Boot 올림, DB 계층 교체)은 기능 단위 커밋으로 나눠 충돌을 풀기 쉽게 한다.
- **합칠 때 할 일**(그때 PM이 기획): 공통 조상 확인 → 조직 쪽에 이름 변경 스크립트 적용 → 합치기 → 충돌 목록과 처리 → 전체 시험·기동.

### 3.6 첫 작업 지시서 개요 (다음 PM 호출에서 발행)

| 지시서 | 담당 | 핵심 | depends | QA 확인 |
|---|---|---|---|---|
| T-043 공개 전 검사·Apache-2.0 전환 | backend-dev | §3.4 ①-a. 비밀값 검사는 `--redact` 같은 가림 옵션으로 돌리고 결과에는 파일·커밋·규칙 이름만. 계정 이름·주소 검색어는 실행 때 git 설정·로그에서 얻고 파일에 쓰지 않는다. 비밀값이 나와도 나머지 범위는 끝내고 보고(키 교체는 사용자). 패키지 이름은 바꾸지 않는다 | - | 아니오 |
| T-044 패키지·jar 이름 변경(스크립트 단독 커밋) | backend-dev | §3.4 ①-b, §3.5 규칙 1·2. 대상: `io.github.lib0823.devagent` → `io.github.forgestead`(소스·시험·`e2e/seed`·리소스·설정), `group`, jar 이름과 그 참조(코드·`deploy/`·README·CLAUDE.md). `docs/`와 `spike/`는 제외. 환경변수 접두어·로그·unit·화면 표시 이름은 바꾸지 않는다(OI-63). 기동 후 `/api/system/status` 200(패키지 스캔 배선 확인) | T-043 | 아니오 |
| T-045 native 시험 빌드 | backend-dev | `spike/native/`(루트 빌드에 포함하지 않는 독립 Gradle 프로젝트, 패키지 `io.github.forgestead.spike`)에 Spring Boot 4.1.x + GraalVM으로 앱의 native 위험 요소를 재현: 웹·정적 자원, SSE, 자식 프로세스(`git --version` 등, 환경 정리), `JdbcClient` + sqlite-jdbc(WAL·`busy_timeout`·여러 스레드 동시 쓰기), `@ConditionalOnProperty` 어댑터 둘(빌드 때 고정 확인 + 실행 때 선택 구조 시연), spring-dotenv `.env`, Jackson record, 스케줄러. **Linux x86_64는 이 PC의 podman 컨테이너**에서 빌드·실행, **Windows x86_64는 이 PC**에서(GraalVM·MSVC 빌드 도구 필요 — 없으면 그 부분 보류). 실행 파일 크기·압축 크기·대기 메모리·기동 시간(`/status` 200까지) 측정 + 같은 앱의 jlink 판 비교. aarch64·macOS는 ④ CI로 미룸. spring.io 지원 기간·Boot 4.1이 요구하는 GraalVM 버전 확인(OI-60). 결과로 PM이 D-3과 NFR-101~103(OI-62)을 정한다 | - | 아니오 |

### 3.7 결정 변경 기록

> 결정 뒤 바뀐 항목만 적는다(ADR 대체 기록). §3.3·§3.4의 원문은 고치지 않고, 여기 적힌 항목이 우선한다.

| 일자 | 항목 | 변경 전 | 변경 후 | 근거 | 결정 |
|---|---|---|---|---|---|
| 2026-12-07 | D-10 Spring Boot 버전 | 4.1.x | **4.2.x(조건부)** — 시험 앱(`spike/native/`)을 4.2.x로 올려 `linux-native.sh`·`jlink.sh` 재실행 PASS가 조건. 4.2.1 이상이 나와 있으면 그것을 쓴다. **실패하면 4.1.x로 돌아간다** | T-045 확인(api.spring.io generations): OSS 지원 4.1 2027-07-31, 4.2 2027-12-31 — 4.2가 5개월 더 길다. 4.2.0이 이미 출시됨. 결정 당시(2026-12-04)는 2차 자료 기준이었다. 메인 앱 올림(②-0)은 아직 하지 않아 지금 바꾸면 추가 비용이 시험 앱 재실행뿐이다 | 사용자(2026-12-07, OI-70) |
| 2026-12-07 | D-10 조건 충족 → **확정** | 4.2.x(조건부) | **Spring Boot 4.2.x 확정**. 메인 앱을 올릴 때(아래 ②-b) Maven Central의 4.2.x 최신 patch를 쓴다 — **4.2.1 이상이 있으면 그것**, 없으면 4.2.0(2026-11-30 출시 .0판) | T-046 PASS(PM 재실행): 시험 앱 4.2.0에서 `linux-native.sh` CHECK 11개 PASS·`SPIKE LINUX PASS`, `jlink.sh linux` PASS, Windows jlink PASS(참고). 코드·스크립트·다른 의존성 변경 없이 Boot 한 줄. Jackson 3.1.8·dependency-management 1.1.7·native plugin 1.1.20·Gradle 9.2.1·springboot4-dotenv 5.1.0·sqlite-jdbc 3.54.1.0이 4.1.3과 같다. 수치는 4.1.3과 같은 수준(NFR-101~103 잠정 목표 안). 4.2 요구: JDK 17~27, GraalVM 25 이상, Gradle 8.14 이상 또는 9.x. 지원 종료 OSS 2027-12-31·상용 2028-12-31 | 사용자 조건(2026-12-07) 충족 — PM 검수(T-046) |
| 2026-12-07 | §3.4 순서 3·4 | ②-0 Boot 올림 → ② DB 계층 교체 | **②-a DB 계층 교체 + SQLite(Boot 3.3.5 위에서) → ②-b Spring Boot 4.2.x 올림**(구 ②-0). 두 단계는 지시서·커밋을 따로 둔다(한 diff에 섞지 않는 원칙 유지) | ① `JdbcClient`는 Spring Framework 6.1(Boot 3.2)부터 있어 3.3.5에서 쓸 수 있고 sqlite-jdbc는 Boot와 무관하다. ② 원래 순서는 곧 없앨 MyBatis(매퍼 10개·79개 문장)와 zonky 내장 PG·PostgreSQL 드라이버를 Boot 4.2 위에서 한 번 살려야 한다 — MyBatis starter의 Boot 4.2 호환은 확인되지 않았고(T-045·T-046 미확인), 살리는 작업과 그 시험은 ② 직후 버려진다. ③ ②-a 뒤 ②-b의 대상이 줄어든다: Jackson 2→3(9개 파일·89곳), `starter-web`→`starter-webmvc`, dotenv 교체, Gradle 9.x만 남고 DB 쪽 의존성 호환 문제가 사라진다. OI-68의 mybatis 3종 고지 확인도 필요 없어진다. ④ 묶기(한 지시서)는 프레임워크 회귀와 DB 회귀를 한 diff에 섞어 원인을 가를 수 없고 §3.5 규칙 5에 어긋나 택하지 않았다. 대가: 서버의 2.7.x는 3.0.0까지 Boot 3.3.5(OSS 지원 종료)에 머문다 — 원래 계획의 「②-0을 2.7.x patch로 서버에 먼저 반영」이 없어진다(서버는 tailnet 안 루프백 전용) | PM(2026-12-07, 메인 세션 요청 — 사용자 이의가 있으면 원래 순서로 되돌린다, OI-72) |

| 2026-12-07 | §1.2 ②·§3.4 순서 3(②-a) 설계 담당 | dba(`유형: 설계`) → backend-dev → qa | **backend-dev 설계안(T-047) → PM 03 반영 → backend-dev 이관(②-a) → qa**. 설계안 항목: 타입 대응·DDL·WAL·`busy_timeout`·쓰기 직렬화(OI-67 — 단일 writer 커넥션·앱 잠금·풀 크기 1 비교)·날짜 저장 형식·`ON CONFLICT`·`now()`·`bigserial` 대응·이관 대상 테이블 구분(D-5 A). 검증은 sqlite-jdbc 단위 시험(`spike/sqlite/`). 순서 변경(위 행)도 승인 — 서버 2.7.x가 3.0.0까지 Boot 3.3.5에 머무는 것 수용 | dba 에이전트는 PostgreSQL 전용(검증 `verify-migration.sh`가 PG 컨테이너)이라 SQLite DDL·동시성 설계에 맞지 않는다 | 사용자(2026-12-07, OI-72 (a)) |

- **영향**: §3.4 순서 3의 「②-0 Spring Boot 4.1.x 올림」은 **T-046(시험 앱 4.2.x 재시험) 검수 뒤** 결과 버전(4.2.x 또는 4.1.x)으로 낸다. 02 §4.1·04 §4의 4.1.x 표기는 T-046 검수 때 갱신한다(조건부라 지금은 두 문서를 고치지 않음 — 00-INDEX 기술 스택에 조건부 표기).
- **영향(2026-12-07 T-046 검수)**: §3.4 표의 순서 3·4는 위 행대로 읽는다 — 3 = ②-a DB 계층 교체 + SQLite(Boot 3.3.5, dba → backend-dev → qa, 3.0.0-alpha.N), 4 = ②-b Boot 4.2.x 올림(backend-dev → qa, 3.0.0-alpha.N, JDK 기준 17/21/25도 이때). ②-b 지시서에는 4.2 Release Notes 확인, 메인 앱 전체 기동(`/api/system/status` 200), 4.2.1 이상 사용 조건을 넣는다. ②-a 착수 조건: T-044(이름 변경 단독 커밋) 완료, SQLite 설계 담당 결정(OI-72 — dba 에이전트는 PostgreSQL 전용).
- **결과**: 00-INDEX 2.38(OI-70 결정·기술 스택 비고), 지시서 T-046. 2.39(OI-70 확정, OI-72 신규), 02 0.19 §4.1, 04 0.26 §4·§5. 2.40(OI-72 해소), 02 0.20 D-14, 지시서 T-047. ②-a 이관 지시서는 T-044 완료와 T-047 설계의 03 반영 뒤.
