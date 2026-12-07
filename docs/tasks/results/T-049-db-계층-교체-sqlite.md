# T-049 변경 설명서 — DB 계층 교체 (MyBatis·PostgreSQL → JdbcClient + SQLite)

> 담당: backend-dev (backend-dev) · 2026-12-07 · 지시서: [T-049](../T-049-db-계층-교체-sqlite.md)

## 요약
- 데이터를 SQLite 파일(`forgestead.db`) 하나에 두고, 매퍼 10개를 `JdbcClient` 저장소로 바꿨다(FR-701, 03 §4.2·§7). MyBatis·PostgreSQL 드라이버·내장 PG(zonky)는 걷어 냈다.
- 단일 writer 풀(1) + 읽기 전용 reader 풀(4), ISO UTC 날짜 변환 클래스, `schema/001_init.sql` + `user_version` 단계 적용을 구현했다. 버전 `3.0.0-alpha.1`.
- TC-042(쓰기 직렬화)는 Windows·Linux 모두 NORMAL·FULL × 3회에서 행 손실 0, busy 0이다.

## 그림
### 그림 1. 구성도
```mermaid
flowchart LR
  SVC["서비스<br/>IssueAgentService 등"] --> REPO["저장소 10개<br/>(옛 *Mapper 이름 유지)"]
  REPO -- "INSERT·UPDATE·DELETE·RETURNING<br/>쓰기 직후 읽기" --> W["writer JdbcClient<br/>Hikari 풀 1"]
  REPO -- "SELECT" --> R["reader JdbcClient<br/>Hikari 풀 4 읽기 전용"]
  W --> DB[("forgestead.db<br/>WAL")]
  R --> DB
  CFG["DbConfig · SqliteDatabase<br/>Schema · Dates · Rows"] -.구성.-> W
  CFG -.구성.-> R
```
저장소는 `@Qualifier("writer"|"reader")` 로 `JdbcClient` 둘을 받는다. 쓰기는 항상 writer, 일반 조회는 reader다. 날짜는 `Dates`, 행 매핑은 `Rows`(BeanRowMapper, NULL·불리언 0/1 처리)가 맡는다. 엔티티 타입은 그대로다.

### 그림 2. 기동·종료 순서와 대표 실패
```mermaid
sequenceDiagram
  participant B as Bootstrap
  participant S as SqliteDatabase
  participant W as writer 풀
  participant R as reader 풀
  participant V as 서비스·워커
  B->>B: ".env 틀, DB_PATH → db.path (옛 PG 키는 무시 + WARN 한 줄)"
  B->>S: 스프링 기동
  S->>W: 열기 (WAL, NORMAL, busy_timeout, FK, IMMEDIATE)
  S->>W: "schema/00N 적용 (단계마다 한 트랜잭션, user_version)"
  alt 파일 user_version 이 jar 보다 큼
    W-->>S: IllegalStateException(파일 번호·jar 번호·백업 안내)
    S-->>B: 풀 닫고 기동 중지(테이블·번호 변화 없음)
  else 정상
    S->>R: 열기 (읽기 전용)
    S-->>V: 준비 완료, 서비스가 DB 사용
  end
  alt 정상 종료
    V->>V: "@PreDestroy: 이슈·질의·플랫폼 관리 워커 shutdown + 상한 8 s 대기, 넘으면 shutdownNow + WARN"
    V->>S: "워커가 모두 내려간 뒤 close()"
    S->>R: 닫기
    S->>W: "짧은 상한 8 s 로 커넥션 얻어 wal_checkpoint(TRUNCATE), 실패하면 WARN 한 줄"
    S->>W: 풀 닫기
  else reader 로 쓰기 시도
    V->>R: INSERT
    R-->>V: readonly 오류(시험 TC-042 시나리오 3)
  else SQLITE_BUSY
    W-->>V: 재시도 없이 예외로 올림(호출부는 log.error 로 드러냄)
  end
```
기동은 writer 열기 → 스키마 적용(새 단계 적용, 번호 초과면 중지) → reader 열기다. 종료는 워커 풀 → reader → writer 체크포인트(상한 8 s) → writer 닫기 순으로, 워커가 쓰는 도중 풀이 닫히지 않게 했다. `SQLITE_BUSY` 는 재시도하지 않는다(규칙 6). 저장 실패는 `log.error` 로 드러나되 호출 흐름은 막지 않는다.

## 파일 지도
| 파일 | 추가/수정 | 역할 |
|---|---|---|
| `db/Dates.java`, `Schema.java`, `SqliteDatabase.java`, `Rows.java`, `DbConfig.java`, `DbProperties.java` | 추가 | 날짜 변환, 스키마 적용, writer·reader 풀과 종료, 행 매핑, 빈 구성, `db.path`·`db.synchronous` |
| `resources/schema/001_init.sql` | 추가 | 시험 원본에서 첫 줄 주석만 뺀 DDL(`diff` 동일) |
| 매퍼 10개(`Setting`·`IssueEvent`·`IssueSession`·`ClaudeUsage`·`MaintainTurn`·`McpServer`·`Notification`·`ResearchJob`·`Routine`·`AgentSkill`) | 수정 | 인터페이스 → `@Repository` 클래스(이름·공개 메서드 유지) |
| `IssueAgentService`, `IssueEventBus`, `UsageService`, `MaintainService`, `McpConfigService`, `NotificationService`, `ResearchService`, `RoutineService`, `SkillService` | 수정 | `ensure*`·`renameLegacyKind` 호출 삭제, `IssueAgentService` 는 `findFresh` 4곳 |
| `boot/Bootstrap.java`, `DevAgentApplication.java`, `ops/Doctor.java`, `platform/ChildEnv.java` | 수정 | DB 파일 위치·옛 키 WARN, DataSource 자동 구성 제외, DB 점검 항목, 주석 |
| `boot/EmbeddedDb.java`, 시험 `IssueSchemaMigrationTest`·`IssueEventBusLegacyKindTest` | 삭제 | 내장 PG, 옛 마이그레이션 시험 |
| `build.gradle`, `application.yml`, `.env.example`, `dist/env.template`, `README.md`, `e2e/scripts/start-app.sh` | 수정 | 의존성·버전, 설정, 문서, 격리 기동의 DB 초기화 줄 |
| `tools/sqlite-linux-test.sh` | 추가 | podman 에서 TC-042 실행 |
| `.gitignore` | 수정(재작업 R1) | `*.db`·`*.db-wal`·`*.db-shm` 무시 |
| `platform/WorkerShutdown.java` | 추가(R4) | 워커 풀 `shutdown` + 상한 대기 + `shutdownNow`·WARN |
| `IssueAgentService`·`ResearchService`·`MaintainService` | 수정(R4) | `@PreDestroy` 에서 `WorkerShutdown.stop` (Research·Maintain 은 새로 추가) |
| `db/SqliteDatabase.java`, `db/Schema.java` | 수정(R3·R4) | 체크포인트 대기 상한, `user_version` 초과 시 기동 중지 |
| `UsageService`, `IssueEventBus`, `NotificationService` | 수정(R2) | 저장 실패 로그를 `log.error`(예외 객체 포함) |
| 시험 `db/SqliteDbHardeningTest`, `platform/WorkerShutdownTest` | 추가(R2~R5) | NULL·날짜 왕복, 체크포인트, 초과 중지, 주석 규칙, `record` 무예외, 워커 종료 |
| 시험 `db/SqliteWriteSerializationTest`, `db/SqliteSchemaAndStatementTest`, `BootstrapTest`, `AbortQueuedSessionTest` | 추가·수정 | TC-042·TC-043, 왕복, `findFresh` 스텁 |

루트 `db/schema.sql` 은 `deploy/`·docker-compose 가 참조하므로 손대지 않았다(OI-76). `src/main/resources/db/schema.sql` 은 없다.

## 주요 결정
| 결정 | 이유 | 대안 |
|---|---|---|
| 저장소 클래스 이름을 `*Mapper` 로 유지 | 서비스·시험의 변경 최소화(범위 밖 리팩터링 금지) | `*Repository` 로 개명 → 제안 참조 |
| `ChildEnv.SECRET_KEYS` 에 `DB_PATH` 넣지 않음 | 비밀값이 아니고 자식 프로세스에 줄 이유도 없어 주석만 남김 | 목록에 추가 |
| 한 행도 안 나오는 집계(`threadDoneAt`)는 `list().get(0)` | 집계는 항상 한 행이고 값이 NULL 일 수 있어 `findFirst()` 가 NPE | `Optional` |
| `Rows.read` 의 NULL 처리는 `Object` 캐스트 | 삼항 연산의 자동 언박싱 NPE 방지(시험이 잡음) | — |
| 시험의 인덱스 기대값 4 | 03 §4.2 DDL 과 시험 원본 DDL 이 인덱스 4개(제안 참조) | 3 으로 맞추려 DDL 삭제 |
| 격리 기동 중 `DB_URL` 재현은 8778 의 `.env` 에 임시로 넣고 되돌림 | 8777 무접촉 | — |

## 지시서 밖 추가
없음. (`IssueSessionMapper.findFresh` 는 범위 2의 「쓰기 직후는 writer 로 읽는다」 구현이다.)

## 쓰기 직후 읽기 지점
| 위치 | 이유 |
|---|---|
| `IssueAgentService:934`(analyze) | `claimState` 직후 세션 재조회 |
| `IssueAgentService:980`(preAnalyze) | 같음 |
| `IssueAgentService:1023`(present) | 같음 |
| `IssueAgentService:1183`(abort) | `claimState` 뒤 최신 상태 확인 |

네 곳 모두 `IssueSessionMapper.findFresh`(writer 로 `SELECT`)를 쓴다. 그 밖의 `find` 는 reader 다.

## 문장 대응 (79개 요약)
| 저장소 | 쓰기(writer) | 읽기(reader) | 적용한 규칙 |
|---|---|---|---|
| Setting | upsert 1 | 1 | `ON CONFLICT`, 날짜 `Dates.NOW_SQL` |
| IssueEvent | 2 | 8 | `now()` 대체, `RETURNING id`, `LIMIT/OFFSET` 순서 |
| IssueSession | 6 | 13(+`findFresh` writer) | 낙관적 `claimState`, 날짜 변환 |
| ClaudeUsage | 1 | 2 | 날짜 변환 |
| MaintainTurn | 3 | 8 | `RETURNING id`, 날짜 |
| McpServer | 2 | 2 | 불리언 0/1 |
| Notification | 2 | 2 | 최근 200건 유지 `prune` |
| ResearchJob | 4 | 12 | `bool_or` → `MAX(...) = 1`, 이름 붙은 목록 `IN` |
| Routine | 4 | 2 | 불리언·날짜 |
| AgentSkill | 3 | 1 | `insertIfAbsent` 충돌 무시 = 빈 결과 |

(표는 메서드 수 기준 요약이다. 문장 하나하나는 해당 클래스에서 `writer.sql`/`reader.sql` 로 찾을 수 있다.) 날짜 바인딩 지점(`Dates.format`·`NOW_SQL` 사용): Setting 2, IssueSession 3, ClaudeUsage 1, MaintainTurn 2, McpServer 1, ResearchJob 2, Routine 2, AgentSkill 1. 묶음 `exportedAt`·`UsageService.fetchedAt`·`CallStats` 는 DB 에 넣지 않는다.

## TC-042 결과 (참고: 읽기 지연 p99 모두 14 ms 이하, 잠정 100 ms 미만)
컬럼: 환경 · sync · 회차 · 시나리오 · 기대 · 실제 · busy · 기타 예외 · 시간(ms) · 비고. 시나리오 1 = 8스레드×500행 `issue_event` + 읽기 2, 2 = 혼합 쓰기 8스레드, 3 = reader 쓰기 → `readonly`.

| 환경 | sync | 회차 | 시나리오 | 기대 | 실제 | busy | 예외 | ms | 비고 |
|---|---|---|---|---|---|---|---|---|---|
| Windows | NORMAL | 1/2/3 | 1 | 4000 | 4000/4000/4000 | 0 | 0 | 4708/5095/5641 | readP99 14/4/6 ms, WAL 8~19 MB |
| Windows | FULL | 1/2/3 | 1 | 4000 | 4000/4000/4000 | 0 | 0 | 8438/8872/8476 | readP99 3 ms |
| Windows | NORMAL | 1/2/3 | 2 | 4800 | 4800/4800/4800 | 0 | 0 | 4196/3504/2645 | 키·알림·사용량 각 1600 |
| Windows | FULL | 1/2/3 | 2 | 4800 | 4800/4800/4800 | 0 | 0 | 10652/12453/11765 | 동일 |
| Windows | NORMAL·FULL | 각 3 | 3 | readonly 실패 | 실패 확인 | 0 | 0 | 0~2 | `readonly` |
| Linux(podman, Ubuntu, JDK17) | NORMAL | 1/2/3 | 1 | 4000 | 4000/4000/4000 | 0 | 0 | 9743/9503/11502 | readP99 1~3 ms |
| Linux | FULL | 1/2/3 | 1 | 4000 | 4000/4000/4000 | 0 | 0 | 17345/17883/25109 | readP99 1~2 ms |
| Linux | NORMAL | 1/2/3 | 2 | 4800 | 4800/4800/4800 | 0 | 0 | 2785/1796/1830 | 동일 |
| Linux | FULL | 1/2/3 | 2 | 4800 | 4800/4800/4800 | 0 | 0 | 22601/21095/20781 | 동일 |
| Linux | NORMAL·FULL | 각 3 | 3 | readonly 실패 | 실패 확인 | 0 | 0 | 0~36 | `readonly` |

참고 측정: 1 MB `detail` 한 건 쓰기 Windows 46 ms, Linux 12 ms. 행 손실 0. (Windows 표의 시간은 첫 실행 값. `clean test` 와 `--rerun-tasks` 재실행 두 번 더 같은 기대=실제·busy 0·예외 0이었다.)

## 격리 기동 검증 (8778, 8777 무접촉)
- `start-app.sh` → status 200, version `3.0.0-alpha.1`, 격리 디렉터리에 `forgestead.db` 1개. Doctor `db`: `sqlite 3.54.1 · 파일 forgestead.db` (ok).
- 묶음 왕복: export(스킬 2, `messengerNotifyOff` []) → 스킬 `t049-probe`·`messengerNotifyOff=["research"]` 를 넣어 `POST /api/bundle/import`(Origin 포함) 200 → export 에 반영.
- 정지(`stop-app.sh`, `-wal` 남지 않음) → 같은 디렉터리로 재기동(스크립트는 DB 를 지우므로 `java -jar` 직접) → 200, 스킬 3개·`["research"]` 유지.
- `.env` 에 `DB_URL`·`DB_USERNAME`(가짜 값)을 임시로 넣고 기동 → 200, `[boot] WARN` 1줄(값 없음, 로그에서 값 문자열 0건), Doctor `db` 가 warn(「3.0.0 은 PostgreSQL 을 쓰지 않습니다…」). `.env` 는 원복했다.

## 제안
- **03 문서 불일치 — 반영됨(PM 정정)**: 03 §4.2 DDL·시험 원본은 인덱스 4개(`idx_issue_event_session`·`idx_claude_usage_at`·`idx_research_job_root`·`idx_maintain_turn_thread`)인데 지시서·TC-043 ①은 「3개」. DDL 을 따라 시험 기대값을 4 로 했다.
- 검증 명령 `now()` 0건 — **반영됨(PM 정정, 정규식에서 AlertService 제외)**: `AlertService` 의 Java 메서드 `now()` 가 정규식에 걸린다(SQL 아님, 기존 코드). 정규식에서 제외하거나 메서드명 변경을 PM 이 정한다. `grep` 결과 SQL `now()` 는 0.
- 저장소 이름 `*Mapper` → `*Repository` 개명은 별도 작업으로.
- 루트 `db/schema.sql` 과 `deploy/` 의 PG 경로는 OI-76(④)에서 정리.
- `IssueEventBus` 의 `issue_event` 기록 실패 로그: PM 결정으로 `log.error` 반영(재작업 R2).
- `.gitignore` 의 DB 파일 항목: 재작업 R1 에서 반영.

### CLAUDE.md 에서 바꿀 줄 (메인 세션)
- 「기동 준비」 `Bootstrap.prepare()` 문단: `DB_URL` 없으면 내장 PostgreSQL·`db/schema.sql` 실행 → `DB_PATH`(기본 `forgestead.db`) SQLite 파일, 스키마는 `schema/00N_*.sql` 로 적용.
- 「기동 준비」 내장 DB 강제 종료·포트 54329·첫 기동 1분 문단 삭제(종료 훅은 `wal_checkpoint(TRUNCATE)`).
- 「한눈에」 기동·배포 행의 `내장 DB(Bootstrap/EmbeddedDb)` 표기.
- 「코드 작업 규칙」 `DB 스키마 변경은 ensureTable() 과 db/schema.sql 둘 다` → `schema/00N_*.sql` 한 곳(번호 다음 파일).
- 「코드 작업 규칙」 `MyBatis 어노테이션 매퍼` 와 「질의 워크플로우」 `MyBatis <script> 안에서는 <> 대신 !=` 함정 삭제, 대신 「쓰기 직후 읽기는 writer(`findFresh`)」·「날짜는 `Dates` 만」·「`DB_URL` 등은 무시」 추가.
- 「함정」 `SettingService` 캐시 문장의 `DB 를 직접 고치면 재시작` 은 유지, 경량 운용의 `Hikari 5` 는 writer 1 + reader 4 로.
- 「버전」에 `3.0.0-alpha.1` 항목.
- 「코드 작업 규칙」에 추가: `schema/00N_*.sql` 단계 파일에는 줄 단위 주석(`--` 로 시작하는 줄)만 쓰고 **줄 끝 주석은 금지**(적용기가 `;` 로 문장을 나눈다).
- 「기동 준비」에 추가: 파일의 `PRAGMA user_version` 이 jar 가 아는 마지막 단계보다 크면 **기동을 중지**한다(옛 jar 로 새 DB 를 열어 기록이 사라지는 것 방지 — 새 판으로 실행하거나 백업에서 되돌린다).

## 재작업
2026-12-07 1차 반려(R1~R6) 반영. 문장 이관·TC-042·격리 기동 등 기존 결과는 그대로다.

### R1 DB 파일 커밋 방지
`.gitignore` 에 `*.db`·`*.db-wal`·`*.db-shm` 추가. `git check-ignore`(4개 경로) = 4줄, `git ls-files '*.db'` = 0줄.

### R2 저장 실패 삼킴 제거 (03 §7.5 규칙 6)
`src/main` 의 catch 중 저장소(매퍼·`SettingService`) 호출을 감싼 것을 전수 확인했다. debug·무시·빈 블록은 아래가 전부이고, 모두 `log.error`(예외 객체 포함)로 바꿨다. 호출 흐름은 여전히 막지 않는다.

| 파일:줄(후) | 전 | 후 |
|---|---|---|
| `UsageService:328` `record` | `log.debug` "사용량 기록 실패(무시)" | `log.error("사용량 기록 실패(호출 흐름은 막지 않음)", e)` |
| `UsageService:304` 5시간 합계 조회 | `log.debug` 무시 | `log.error`, 0으로 계산 |
| `UsageService:319` 용량 학습 저장 | `log.debug` 무시 | `log.error` |
| `UsageService:211` 구독 사용률 스냅샷 저장 | `log.debug` 무시 | `log.error` |
| `UsageService:281` `capacity` 설정 조회 | 빈 `catch (RuntimeException ignore)` | 숫자 형식 오류는 기본값(무시), 그 밖의 `RuntimeException` 은 `log.error` |
| `IssueEventBus:59` `issue_event` 기록 | `log.warn`(예외 문자열) | `log.error`(예외 객체) — PM 결정 |
| `IssueEventBus:86` `issue_event` 정리 | `log.warn` | `log.error` |
| `NotificationService:66` 알림 기록 | `log.warn` "(무시)" | `log.error` — 쓰기 실패라 같은 규칙 적용(지시서 표 밖, 아래 판단) |

판단: 마지막 줄은 지시서가 명시한 곳 밖이지만 「저장소 호출을 감싼 삼킴」이라 같은 규칙으로 올렸다(`warn` 이라 debug 삼킴은 아니었음). 남긴 곳: `SkillService.init`·`McpConfigService.rebuild`·`NotificationService.recent` 의 `warn` 은 읽기이고 로그가 이미 있어 그대로 뒀다. 그 밖의 `ignore` catch(`ClaudeCliAgent`·`GitRunner`·`ClaudeCliLocator` 등)는 저장소 호출이 아니다. 시험: `r2_usageRecordDoesNotThrowWhenRepositoryFails`.

### R3 옛 jar 로 새 DB 열기 차단 (03 §7.6)
`Schema.apply` 가 `user_version > STEPS.size()` 면 `IllegalStateException`(「파일 번호 N·jar 번호 M … 새 판으로 실행하거나 백업에서 되돌리세요」). `SqliteDatabase.open` 은 이 예외를 래핑하지 않고 그대로 올려 메시지가 보이게 했다(풀은 닫음). 시험 `r5e_*`: `user_version=99` → 예외, 번호 99 그대로.

### R4 종료 순서 (03 §7.5 규칙 4)
- `WorkerShutdown.stop`: `shutdown` → 공통 마감 시각까지 `awaitTermination` → 남으면 `shutdownNow` + WARN. 상수 `AWAIT_LIMIT_MS = 8000`(10 s 이하).
- `IssueAgentService`(worker·prefetchWorker, 전엔 `shutdownNow` 만), `ResearchService`·`MaintainService`(전엔 `@PreDestroy` 없음)가 `@PreDestroy` 에서 호출.
- 체크포인트: Hikari `connectionTimeout`(120 s)은 풀을 연 뒤 `setConnectionTimeout` 으로 바꿔도 풀이 쓰지 않는다(첫 시도는 시험에서 close 가 30 s 걸려 실패 — 실측). 그래서 `SqliteDatabase.checkpoint` 가 별도 데몬 스레드에서 `getConnection` + `PRAGMA wal_checkpoint(TRUNCATE)` 를 돌리고 `Future.get(8 s)` 로 상한을 건다. 시간 초과·실패는 WARN 한 줄 뒤 풀을 닫는다(남은 스레드는 풀을 닫을 때 끝남). 상수 `CHECKPOINT_BORROW_MS = 8000`.
- **워커 빈이 DB 빈보다 먼저 내려가는 근거**: 세 서비스는 생성자로 저장소(`*Mapper`)를 받고, 저장소는 `@Qualifier("writer"|"reader") JdbcClient` 를, 그 빈은 `DbConfig.writerClient(SqliteDatabase)` 로 `SqliteDatabase` 에 의존한다. Spring 은 빈을 만든 역순으로 소멸시키므로(의존하는 쪽이 먼저) 서비스의 `@PreDestroy` 가 `SqliteDatabase.close()`(`AutoCloseable` 의 추정 destroy) 보다 앞선다. 그래서 `@DependsOn` 은 넣지 않았다. 8778 정지 시험에서 `-wal` 이 남지 않음을 확인.

### R5 빠진 시험
`SqliteDbHardeningTest` 8개(ⓐ~ⓕ + R2), `WorkerShutdownTest` 2개. ⓐ `r5a_nullColumnsBecomeNullFields`(날짜·Long·Integer·Boolean·String null) ⓑ `r5b_datesRoundTripNonUtcOffsetAndZeroMillis`(+09:00·-05:00, 0 밀리초) ⓒ `r5c_closeCheckpointsWalToZero`, `r5c_closeFinishesWithinLimitEvenWhenWriterIsHeld`(writer 를 다른 스레드가 잡은 채 close 가 상한+5 s 안) ⓓ `r5d_readerSeesWriterCommitImmediately` ⓔ `r5e_*` ⓕ `r5f_schemaFilesHaveNoTrailingLineComments`. ⓒ 둘째 시험이 처음에 실패해(위 Hikari 문제) 구현을 고쳤고 시험은 그대로다. 그 시험만 Windows 에서 늦게 닫히는 연결 때문에 `@TempDir` 삭제가 실패해 자체 임시 폴더를 쓰고 삭제는 최선으로 했다.

### R6 문서·검증
위 `제안` 항목 표시, `파일 지도`·그림 2·CLAUDE.md 줄 갱신. 검증 출력은 아래 `## 검증`. Linux podman 시험은 재작업 검증 명령에 없어 다시 돌리지 않았다(1차 결과 유지; 이번 변경은 DB 종료 경로뿐이고 TC-042 시나리오 코드는 그대로).

## 검증
- `./gradlew.bat clean test bootJar` → 성공, 시험 471개 실패 0, `build/libs/forgestead.jar`. 수정한 기존 시험: `AbortQueuedSessionTest`(`findFresh` 스텁 추가, 테스트가 옛 `find` 만 스텁해 생긴 실패), `BootstrapTest`(schema.sql 시험 삭제).
- 검증 명령 grep: mybatis/postgresql/zonky 0, `sqlite-jdbc:3.54.1.0`·`spring-boot-starter-jdbc`·`version = '3.0.0-alpha.1'`, ibatis/EmbeddedDb/ensureTable 0, `db/schema.sql` 0, `DDL-SAME`.
- `./gradlew.bat test --tests "*SqliteWriteSerializationTest" --rerun-tasks` → 성공(rc 0).
- Linux: `tools/sqlite-linux-test.sh`(이미지 `eclipse-temurin:17-jdk`)로 통과.
- 커버리지 수치는 측정하지 않았다(jacoco 설정 없음).
- security-scan(skill 호출): Critical 0, Major 0. SQL 은 모두 파라미터 바인딩이고 문자열 연결은 상수(`COLS`·`SET_ALL`·`NOW_SQL`)뿐. 비밀값 하드코딩 없음, `DB_URL` 값은 로그에 쓰지 않음, 스크립트·설정에 서버 주소·계정 없음.
- `git status`: `deploy/`·`spike/`·CLAUDE.md·표준 문서 변경 없음, 커밋 없음.

### 재작업 검증 (R1~R6, 경로 제거)
```
check-ignore(4개 경로) | wc -l                   -> 4
git ls-files '*.db' | wc -l                      -> 0
UsageService log.debug '기록 실패' 개수           -> 0
mybatis|postgresql|zonky in build.gradle         -> 0
sqlite-jdbc / starter-jdbc / version             -> 28:sqlite-jdbc:3.54.1.0 / 27:spring-boot-starter-jdbc / 8:version = '3.0.0-alpha.1'
ibatis|EmbeddedDb|ensureTable|ensureColumns      -> 0
SQL now() (정정 정규식)                           -> 0
resources/db/schema.sql                          -> 0
DDL diff                                         -> DDL-SAME
./gradlew.bat clean test bootJar                 -> rc=0, 시험 481개 실패 0 (471 + 재작업 10), build/libs/forgestead.jar
./gradlew.bat test --tests "*SqliteWriteSerializationTest" --rerun-tasks -> rc=0
8778 start -> status 200, "version":"3.0.0-alpha.1", forgestead.db 1개,
              doctor db: "sqlite 3.54.1 · 파일 forgestead.db" (status ok)
bash e2e/scripts/stop-app.sh                     -> stop=0
-wal                                             -> WAL-GONE-OR-EMPTY
git status --porcelain                           -> deploy/·spike/·CLAUDE.md·표준 문서 변경 없음
```
정지 로그에 워커 WARN·체크포인트 실패 없음. 재작업 security-scan(skill 호출): 새 SQL·비밀값·외부 입력 경로 없음, 저장 실패 로그는 예외 객체만(비밀값 없음). 8777 무접촉.
