# T-047 변경 설명서 — SQLite 설계안(②-a 착수 전)

> 담당: backend-dev (backend-dev) · 2026-12-07 · 지시서: [T-047](../T-047-sqlite-설계안.md)
> 이 보고서가 설계안과 변경 설명서를 겸한다. 클래스는 단순 이름과 테이블 이름으로만 가리킨다(패키지 이름 비의존).

## 요약
- PM이 03에 옮길 SQLite 설계안을 만들었다: 10개 테이블 STRICT DDL, 날짜는 **ISO-8601 UTC 문자열(고정 3자리 밀리초)**, 쓰기는 **단일 writer 커넥션 + 읽기 전용 풀**(추천).
- 근거는 `spike/sqlite/`의 단위 시험 22개(전부 통과)와 Windows·Linux 측정 각 24줄이다. 직렬화 3방식은 24/24줄에서 4,000행 전부 보존·`busy=0`, 직렬화 없는 기준선은 두 OS 모두 행을 잃었다.
- ②-a 이관 지시서에 넣을 구현 규칙·완료 조건·결정 사항은 §11에 있다. 메인 앱 파일은 읽기만 했다.

## 그림
### 그림 1. 쓰기 경로(쓰기 주체 → 직렬화 지점 → SQLite)
```mermaid
flowchart LR
  subgraph W["쓰기 주체"]
    IW["이슈 워커 x issue.concurrency + 선분석 워커"]
    RW["리서치 워커 · 루틴 틱 · 유지보수 워커"]
    ST["스케줄러 스레드(풀 3)"]
    HT["HTTP 요청 스레드(Tomcat 16)"]
    SD["종료 훅"]
  end
  subgraph R["Repository 계층(추천: 쓰기 메서드는 writer 만 사용)"]
    WR["write() / writeTx()"]
    RD["read()"]
  end
  IW --> WR
  RW --> WR
  ST --> WR
  HT --> WR
  SD --> WR
  HT --> RD
  ST --> RD
  WR -->|"Hikari 풀 1 = 직렬화 지점"| WC["writer 커넥션 1개 (BEGIN IMMEDIATE)"]
  RD -->|"읽기 전용 풀 4"| RC["reader 커넥션"]
  WC --> DB[("SQLite 파일 WAL")]
  RC --> DB
```
쓰기 주체는 서비스 수가 많지만 SQLite에서 쓰기 잠금은 파일 하나뿐이다. 추천안은 그 병목을 풀 크기 1짜리 writer 풀이 순서대로 통과시키게 해서 `SQLITE_BUSY`가 구조적으로 나올 수 없게 한다. 읽기(화면 폴링·SSE 조회)는 WAL 스냅샷을 읽는 별도 읽기 전용 풀이라 쓰기를 기다리지 않는다. 현재 앱에는 `@Transactional`이 없어 모든 쓰기가 단일 문장 자동 커밋이다.

### 그림 2. 테이블 분류(이관, D-5 A 「구성만」)
```mermaid
flowchart TB
  subgraph C1["① 구성 묶음이 옮김(FR-707)"]
    A1["agent_skill"]
    A2["mcp_server"]
    A3["routine (설정 컬럼만)"]
    A4["bot_setting: projects · agent_* 8키"]
  end
  subgraph C2["② 구성이지만 묶음에 없음"]
    B1["bot_setting: messenger_notify_off"]
  end
  subgraph C3["③ 이력·런타임 상태(옮기지 않음)"]
    D1["issue_session · issue_event"]
    D2["research_job · maintain_turn"]
    D3["claude_usage · notification"]
    D4["bot_setting: messenger_cursor.* · usage_* · skills_seeded"]
  end
  EXP["구성 묶음 export/import"] --> C1
  C2 -.->|"묶음에 추가 필요"| EXP
```
연동 자격증명은 DB에 없다(FR-709·D-15: 연동 설정 파일). 묶음에 빠진 구성은 `messenger_notify_off` 하나다(§9).

### 그림 3. 정상 쓰기와 대표 실패 (직렬화 방식별)
```mermaid
sequenceDiagram
  participant T1 as 워커 스레드 A
  participant T2 as HTTP 스레드 B
  participant WP as writer 풀(크기 1)
  participant DB as SQLite WAL
  T1->>WP: writeTx (커넥션 빌림)
  T2->>WP: write (대기열)
  WP->>DB: BEGIN IMMEDIATE, select, insert, COMMIT
  DB-->>T1: 완료(id 반환)
  WP->>DB: 다음 차례 T2 문장
  DB-->>T2: 완료
  alt 직렬화 없음(CONCURRENT 기준선)
    T1->>DB: BEGIN(DEFERRED), select
    T2->>DB: BEGIN(DEFERRED), select, insert, COMMIT
    T1->>DB: insert (읽기 스냅샷에서 쓰기로 승격)
    DB--xT1: SQLITE_BUSY 즉시(busy_timeout 무시) → 행 유실
  end
```
기준선 실측에서 행이 유실된 경로가 마지막 `alt`다. 읽기 트랜잭션이 쓰기로 승격하려는데 그 사이 다른 연결이 커밋했으면 SQLite는 기다리지 않고 바로 BUSY를 돌려준다. writer 풀과 `BEGIN IMMEDIATE`는 이 경로를 없앤다.

## 1. 현행 목록

### 1.1 테이블·인덱스 (`db/schema.sql` ↔ `ensureTable()`)
| 테이블 | 컬럼 수 | 인덱스·제약 | 비고 |
|---|---|---|---|
| `bot_setting` | 3 | PK(key) | `ensureTable()`이 **없다**. `db/schema.sql`로만 생성 |
| `issue_session` | 21 | PK(id), UNIQUE(project_path, issue_number) | schema.sql과 `ensureTable()` 동일. `ensureColumns()`가 옛 컬럼 이름 변경·삭제·보충 |
| `issue_event` | 6 | PK(id), `idx_issue_event_session`(session_id, id) | 동일. schema.sql은 `IF NOT EXISTS` 없이 생성 |
| `claude_usage` | 11 | PK(id), `idx_claude_usage_at`(at) | 동일 |
| `research_job` | 26 | PK(id), `idx_research_job_root`(root_id, id) | **차이**: `ensureTable()`에는 `verify`·`verify_state`·`verify_md`·`kind`·`attachments` 5개가 없고 `ensureColumns()`가 `ADD COLUMN IF NOT EXISTS`로 보충. schema.sql에는 처음부터 있음 |
| `maintain_turn` | 16 | PK(id), `idx_maintain_turn_thread`(thread_id, id) | 동일 |
| `mcp_server` | 10 | PK(name) | 동일 |
| `agent_skill` | 6 | PK(name) | 동일 |
| `routine` | 15 | PK(id) | 동일 |
| `notification` | 7 | PK(id) | 동일 |

schema.sql 첫머리의 `DROP TABLE IF EXISTS` 3개(`bot_setting`·`issue_event`·`issue_session`)는 `Bootstrap`이 걷어 내고 실행한다. 최종 스키마는 차이 없이 같고, 차이는 **생성 경로**(ensureTable 대 ensureColumns)뿐이다.

### 1.2 매퍼 문장 전수
매퍼 10개의 `@Select`·`@Insert`·`@Update`·`@Delete` 합계는 **79문장**이다(Setting 2 · IssueEvent 10 · IssueSession 18 · ClaudeUsage 4 · MaintainTurn 10 · McpServer 5 · Notification 4 · ResearchJob 14 · Routine 7 · AgentSkill 5). P-001의 79와 같다. 문장마다 훑었고 아래가 PostgreSQL 전용으로 나온 전부다(`::` 형변환·`ILIKE`·`interval`·`date_trunc`·배열 리터럴 조회·`JSONB`는 **쓰인 곳 없음**).

| PG 전용 구문 | 위치 (`매퍼.메서드`) |
|---|---|
| `now()` (매퍼 25줄) | `SettingMapper.upsert`(2) · `IssueSessionMapper.ensureTable`(2)·`update`·`updateIf`·`claimState`·`restartIfFinished` · `IssueEventMapper.ensureTable` · `ClaudeUsageMapper.ensureTable` · `MaintainTurnMapper.ensureTable`(2)·`update` · `McpServerMapper.ensureTable`·`upsert` · `NotificationMapper.ensureTable` · `ResearchJobMapper.ensureTable`(2)·`update` · `RoutineMapper.ensureTable`(2)·`update`·`markRun` · `AgentSkillMapper.ensureTable`·`upsert` |
| `TIMESTAMPTZ` | 각 `ensureTable`의 컬럼 정의(위 테이블 9개) |
| `BIGSERIAL` | `IssueSessionMapper`·`IssueEventMapper`·`ClaudeUsageMapper`·`ResearchJobMapper`·`MaintainTurnMapper`·`RoutineMapper`·`NotificationMapper`의 `ensureTable` |
| `BOOLEAN DEFAULT true/false` | `ClaudeUsageMapper.ensureTable`(limit_hit) · `ResearchJobMapper.ensureTable`/`ensureColumns` · `RoutineMapper.ensureTable` · `McpServerMapper.ensureTable` · `AgentSkillMapper.ensureTable` |
| `ON CONFLICT … DO UPDATE` | `SettingMapper.upsert` · `McpServerMapper.upsert` · `AgentSkillMapper.upsert` |
| `ON CONFLICT … DO NOTHING` | `AgentSkillMapper.insertIfAbsent` · `IssueSessionMapper.insertIgnore` (합계 5곳, P-001과 일치) |
| 생성 키 `useGeneratedKeys` | `IssueEventMapper.insert` · `IssueSessionMapper.insertIgnore` · `MaintainTurnMapper.insert` · `ResearchJobMapper.insert` · `RoutineMapper.insert` (`RETURNING`은 쓰이지 않음) |
| `OFFSET n LIMIT 1` 순서 | `NotificationMapper.prune` (SQLite는 `LIMIT 1 OFFSET n`만 허용) |
| `bool_or(...)` | `ResearchJobMapper.threadDoneAt` |
| `DO $$ … $$`(PL/pgSQL, `FOREACH … SLICE`, `information_schema.columns`, `current_schema()`, `format()`, `RENAME COLUMN`, `DROP COLUMN IF EXISTS`) | `IssueSessionMapper.ensureColumns` |
| `ADD COLUMN IF NOT EXISTS` | `IssueSessionMapper.ensureColumns` · `ResearchJobMapper.ensureColumns` |
| `SHOW server_version` | 매퍼 밖: `Doctor`(JdbcTemplate) |

`now()` 전체: 소스 54줄 + `db/schema.sql` 14줄 = 68, P-001은 70이라 **2 차이**(원인 미확인, 세는 범위 차이로 추정). `TIMESTAMPTZ` 소스 18 + schema.sql 19 = 37(P-001과 일치), `BIGSERIAL` 소스 7 + schema.sql 7 = 14(일치), `ON CONFLICT` 5(일치).

### 1.3 동적 SQL(`<script>`)과 날짜 타입
- 동적 SQL 2곳: `IssueEventMapper.listAfterLightIn`(`<foreach>` IN 목록) · `ResearchJobMapper.summaries`(`<foreach>` IN 목록 + 상관 서브쿼리). `JdbcClient`의 이름 붙은 목록 파라미터(`IN (:ids)`)로 대체되며 시험으로 확인했다.
- 날짜를 Java에서 받는 타입은 전부 `OffsetDateTime`: 엔티티 `IssueEvent`·`IssueSession`·`MaintainTurn`·`ResearchJob`(+ Routine·Notification 등 같은 패턴), 내부 클래스 `ThreadSummary.updatedAt`·`ThreadRow.updatedAt`, 반환형 `ResearchJobMapper.threadDoneAt`, 파라미터 `ClaudeUsageMapper.since(OffsetDateTime)`. `ClaudeUsageMapper.since`는 `Map<String, Object>` 목록을 돌려주고 `UsageService`가 값을 `OffsetDateTime` 또는 문자열로 모두 처리한다(문자열 분기가 이미 있다).
- 매퍼 문장 밖에서 날짜를 쓰는 곳: `RoutineService.isDue`(`OffsetDateTime`을 Java에서 비교), `IssueEventBus`(이벤트 시각을 Java 시계로 찍음), `BundleController`(export 시각).

## 2. 타입 대응
| PostgreSQL | SQLite 선언(STRICT) | 저장 형식 | Java 매핑 |
|---|---|---|---|
| `BIGSERIAL PRIMARY KEY` | `INTEGER PRIMARY KEY AUTOINCREMENT` | 64비트 정수 | `long` |
| `BIGINT`·`INT` | `INTEGER` | 64비트 정수 | `long`·`int` |
| `VARCHAR(n)`·`TEXT` | `TEXT` | UTF-8 문자열 | `String` |
| `BOOLEAN` | `INTEGER` + `CHECK (c IN (0, 1))` | 0/1 | `boolean`(널 허용은 `Boolean`: `routine.verify`) |
| `TIMESTAMPTZ` | `TEXT` | §3 형식 | `OffsetDateTime`(변환은 `Dates` 한 곳) |

**결정: STRICT 테이블을 쓴다.** 근거: ① 시험으로 확인했다 — 정수 컬럼에 문자열이 들어가면 거부되고, 불리언 컬럼의 `2`가 거부된다(PG의 타입 검사를 대신). ② SQLite의 느슨한 타입(선언과 다른 값 저장)이 날짜·불리언 형식 깨짐을 조용히 통과시키는 것을 막는다. 대가: `VARCHAR(n)` 같은 이름을 못 쓰고(`INT`·`INTEGER`·`REAL`·`TEXT`·`BLOB`·`ANY`만), SQLite 3.37 이상이 필요하다(sqlite-jdbc 3.54.1.0의 엔진은 충분). 길이 제한(`VARCHAR(n)`)은 사라진다 — 현행에서 길이 초과가 실제 오류로 이어지던 곳은 `research_job.requester`(32자) 한 곳뿐이고(CLAUDE 문서에 기록), 앱이 값을 `"routine"`으로 고정해 피하고 있다. **가정**: 길이 `CHECK`는 넣지 않는다(입력 검증은 경계에서). 필요하면 ②-a에서 `CHECK (length(c) <= n)`로 추가할 수 있다.

## 3. 날짜 저장 형식
| 기준 | ISO-8601 UTC 문자열(`2026-12-07T00:00:00.000Z`) | epoch 밀리초 정수 |
|---|---|---|
| 정렬(`ORDER BY at`) | 고정 폭이면 문자열 순서 = 시간 순서(시험 통과) | 정수 순서 |
| 범위 조건(`at >= ? AND at < ?`) | 파라미터도 같은 형식 문자열(시험 통과: UTC 자정·KST 경계) | 정수 비교 |
| `RoutineService.isDue` 시각 비교 | 값을 `OffsetDateTime`으로 파싱해 Java에서 비교(현행 방식 유지), SQL로도 동일 결과(시험 통과) | `Instant.ofEpochMilli` |
| Java 매핑 | `Dates.parse/format` 한 곳 | `Instant`·`OffsetDateTime` 변환 한 곳 |
| 사람이 읽기(DB 도구·로그·구성 묶음) | 그대로 읽힘 | 변환 필요 |
| 기본값(`now()` 대체) | `DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))` — 같은 형식, 밀리초까지 | `DEFAULT (CAST(unixepoch('subsec') * 1000 AS INTEGER))` |
| 위험 | **고정 폭을 어기면 정렬이 깨진다**: `Instant.toString()`은 0 밀리초를 생략(`…:00Z`)해서 `…:00.500Z`보다 뒤로 정렬된다(시험으로 증명) | 단위 착각(초 대 밀리초) |

**결정: ISO-8601 UTC 문자열, 항상 소수 3자리.** 근거: 사람이 읽는 DB·구성 묶음·진단 도구가 이 프로젝트에서 중요하고(T-045·T-046도 DB를 직접 봤다), 현행 `OffsetDateTime`과 가장 가깝다. 규칙: ① 저장은 **UTC `Z`만**(오프셋 `+09:00` 금지), ② Java에서 문자열을 만들 때는 `Dates.format`만 쓴다(`Instant.toString()`·`OffsetDateTime.toString()` 금지), ③ SQL에서 현재 시각이 필요하면 `Dates.NOW_SQL`(= 기본값과 같은 식)만 쓴다, ④ 화면 표시는 Java에서 `Asia/Seoul` 등으로 변환한다(DB는 시간대를 모른다), ⑤ 「오늘(KST)」 같은 범위는 KST 자정을 UTC 순간으로 바꿔 `[from, to)`로 묻는다(KST 00:00 = 전날 15:00Z, 시험 통과). `ensureTable` 시절의 `updated_at = now()`는 `updated_at = <NOW_SQL>`로 바뀐다.

## 4. DDL 초안
10개 테이블 전부. 원문은 `spike/sqlite/src/main/resources/schema/001_init.sql`과 같다(이 보고서는 그 파일을 그대로 붙였다). 규칙:
- `bigserial` → `INTEGER PRIMARY KEY AUTOINCREMENT`. **`AUTOINCREMENT`를 쓰는 이유**: id를 재사용하지 않게 하려는 것이다. `issue_event.id`는 SSE 커서(`id > afterId`)이고 `deleteBySession`이 행을 지우므로, 맨 끝 행을 지운 뒤 새 행이 같은 id를 받으면 커서를 가진 화면이 이벤트를 놓친다(PG 시퀀스는 재사용하지 않는다). 시험 `autoincrement_does_not_reuse_…`로 확인했다. 대가는 `sqlite_sequence` 갱신이 쓰기마다 한 번 늘어나는 것(측정된 처리량은 §8). 일관성을 위해 `bigserial`이던 7개 테이블에 모두 붙인다.
- `now()` 기본값은 `DEFAULT (strftime(...))`(괄호 필수).
- 생성 키: **`INSERT … RETURNING id`를 추천**한다(SQLite 3.35+). 시험에서 `RETURNING`과 `KeyHolder`(getGeneratedKeys) 둘 다 동작했다. `ON CONFLICT DO NOTHING … RETURNING id`는 충돌 시 **행이 없어** `Optional.empty()`가 된다(`IssueSessionMapper.insertIgnore`의 「이미 있음」 신호로 쓴다). `getGeneratedKeys`는 충돌 시 동작을 이번에 확인하지 않았다.
- 새 인덱스는 추가하지 않았다(현행과 같음). 필요하면 dba 소관이라 제안으로만 둔다.

```sql
-- SQLite schema draft (T-047). Applied once by PRAGMA user_version = 1.
-- Dates: ISO-8601 UTC text with fixed millisecond width, e.g. 2026-12-07T00:00:00.000Z
-- Booleans: INTEGER 0/1.  Ids: INTEGER PRIMARY KEY AUTOINCREMENT (ids are never reused).

CREATE TABLE IF NOT EXISTS bot_setting (
    key         TEXT    NOT NULL PRIMARY KEY,
    value       TEXT,
    updated_at  TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;

CREATE TABLE IF NOT EXISTS issue_session (
    id                 INTEGER PRIMARY KEY AUTOINCREMENT,
    project_path       TEXT    NOT NULL,
    issue_number       INTEGER NOT NULL,
    issue_title        TEXT,
    issue_url          TEXT,
    default_branch     TEXT,
    state              TEXT    NOT NULL,
    claude_session_id  TEXT,
    branch_name        TEXT,
    design_text        TEXT,
    change_summary     TEXT,
    commit_sha         TEXT,
    pr_url             TEXT,
    last_error         TEXT,
    feedback_rounds    INTEGER NOT NULL DEFAULT 0,
    verify_rounds      INTEGER NOT NULL DEFAULT 0,
    verify_result      TEXT,
    work_type          TEXT,
    base_branch        TEXT,
    created_at         TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at         TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    UNIQUE (project_path, issue_number)
) STRICT;

CREATE TABLE IF NOT EXISTS issue_event (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id  INTEGER NOT NULL,
    kind        TEXT    NOT NULL,
    message     TEXT,
    detail      TEXT,
    created_at  TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;

CREATE INDEX IF NOT EXISTS idx_issue_event_session ON issue_event (session_id, id);

CREATE TABLE IF NOT EXISTS claude_usage (
    id             INTEGER PRIMARY KEY AUTOINCREMENT,
    at             TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    source         TEXT    NOT NULL,
    stage          TEXT,
    model          TEXT,
    ref            TEXT,
    input_tokens   INTEGER NOT NULL DEFAULT 0,
    output_tokens  INTEGER NOT NULL DEFAULT 0,
    cache_read     INTEGER NOT NULL DEFAULT 0,
    cache_create   INTEGER NOT NULL DEFAULT 0,
    limit_hit      INTEGER NOT NULL DEFAULT 0 CHECK (limit_hit IN (0, 1))
) STRICT;

CREATE INDEX IF NOT EXISTS idx_claude_usage_at ON claude_usage (at);

CREATE TABLE IF NOT EXISTS research_job (
    id                 INTEGER PRIMARY KEY AUTOINCREMENT,
    parent_id          INTEGER,
    root_id            INTEGER NOT NULL DEFAULT 0,
    question           TEXT    NOT NULL,
    projects           TEXT    NOT NULL,
    model              TEXT,
    effort             TEXT,
    state              TEXT    NOT NULL,
    claude_session_id  TEXT,
    result_md          TEXT,
    last_error         TEXT,
    turns              INTEGER NOT NULL DEFAULT 0,
    input_tokens       INTEGER NOT NULL DEFAULT 0,
    output_tokens      INTEGER NOT NULL DEFAULT 0,
    elapsed_ms         INTEGER NOT NULL DEFAULT 0,
    notify             INTEGER NOT NULL DEFAULT 0 CHECK (notify IN (0, 1)),
    requester          TEXT,
    verify             INTEGER NOT NULL DEFAULT 0 CHECK (verify IN (0, 1)),
    verify_state       TEXT,
    verify_md          TEXT,
    kind               TEXT    NOT NULL DEFAULT 'doc',
    attachments        TEXT,
    created_at         TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    started_at         TEXT,
    finished_at        TEXT,
    updated_at         TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;

CREATE INDEX IF NOT EXISTS idx_research_job_root ON research_job (root_id, id);

CREATE TABLE IF NOT EXISTS maintain_turn (
    id                 INTEGER PRIMARY KEY AUTOINCREMENT,
    thread_id          INTEGER NOT NULL DEFAULT 0,
    question           TEXT    NOT NULL,
    answer_md          TEXT,
    state              TEXT    NOT NULL,
    claude_session_id  TEXT,
    model              TEXT,
    last_error         TEXT,
    turns              INTEGER NOT NULL DEFAULT 0,
    input_tokens       INTEGER NOT NULL DEFAULT 0,
    output_tokens      INTEGER NOT NULL DEFAULT 0,
    elapsed_ms         INTEGER NOT NULL DEFAULT 0,
    created_at         TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    started_at         TEXT,
    finished_at        TEXT,
    updated_at         TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;

CREATE INDEX IF NOT EXISTS idx_maintain_turn_thread ON maintain_turn (thread_id, id);

CREATE TABLE IF NOT EXISTS mcp_server (
    name         TEXT    NOT NULL PRIMARY KEY,
    type         TEXT    NOT NULL,
    url          TEXT,
    command      TEXT,
    args         TEXT,
    headers      TEXT,
    tools        TEXT,
    description  TEXT,
    enabled      INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
    updated_at   TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;

CREATE TABLE IF NOT EXISTS agent_skill (
    name         TEXT    NOT NULL PRIMARY KEY,
    description  TEXT    NOT NULL,
    body         TEXT    NOT NULL,
    stages       TEXT,
    enabled      INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
    updated_at   TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;

CREATE TABLE IF NOT EXISTS routine (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    name         TEXT    NOT NULL,
    question     TEXT    NOT NULL,
    projects     TEXT    NOT NULL,
    model        TEXT,
    effort       TEXT,
    verify       INTEGER CHECK (verify IN (0, 1)),
    days         TEXT,
    run_at       TEXT    NOT NULL,
    notify       INTEGER NOT NULL DEFAULT 0 CHECK (notify IN (0, 1)),
    enabled      INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
    last_run_at  TEXT,
    last_job_id  INTEGER,
    created_at   TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
    updated_at   TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;

CREATE TABLE IF NOT EXISTS notification (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    kind        TEXT    NOT NULL,
    level       TEXT    NOT NULL,
    title       TEXT    NOT NULL,
    body        TEXT,
    link        TEXT,
    created_at  TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
) STRICT;
```

## 5. 문장 대응
| 규칙 | PostgreSQL | SQLite | 적용 위치(§1 기준) |
|---|---|---|---|
| 현재 시각 | `now()` | `strftime('%Y-%m-%dT%H:%M:%fZ', 'now')` (`Dates.NOW_SQL`) | `now()` 사용 문장 전부 — `ensureTable`의 기본값은 DDL의 `DEFAULT (…)`로, `update`·`upsert`·`markRun`·`claimState`·`restartIfFinished`는 문장 안의 식으로 |
| upsert | `ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()` | **문법 그대로**(`EXCLUDED`/`excluded` 모두 가능), `now()`만 위 식으로 | `SettingMapper.upsert` · `McpServerMapper.upsert` · `AgentSkillMapper.upsert` |
| 충돌 무시 | `ON CONFLICT (…) DO NOTHING` | 그대로. 영향 행 0이 「이미 있음」 | `AgentSkillMapper.insertIfAbsent` · `IssueSessionMapper.insertIgnore` |
| 생성 키 | MyBatis `useGeneratedKeys` | `INSERT … RETURNING id` + `query(Long.class)` | `IssueEventMapper.insert` · `IssueSessionMapper.insertIgnore`(충돌 시 `optional()` 비어 있음) · `MaintainTurnMapper.insert` · `ResearchJobMapper.insert` · `RoutineMapper.insert` |
| 페이지 오프셋 | `OFFSET n LIMIT 1` | `LIMIT 1 OFFSET n` | `NotificationMapper.prune` (시험 통과, 보존 건수 4 → 6건 삭제) |
| 집계 | `bool_or(c IN (…))` | `MAX(c IN (…)) = 1` | `ResearchJobMapper.threadDoneAt` (시험 통과) |
| 불리언 식 | `(detail IS NOT NULL AND detail <> '') AS has_detail` | 그대로(0/1을 `Boolean`으로 읽음) | `IssueEventMapper.listAfterLight`·`listAfterLightIn` (시험 통과) |
| IN 목록 | `<foreach>` | `IN (:ids)`에 `List` 파라미터 | `IssueEventMapper.listAfterLightIn` · `ResearchJobMapper.summaries` (빈 목록은 호출 전에 걸러낼 것 — 이번에 확인하지 않음) |
| 조건부 컬럼 보충 | `ADD COLUMN IF NOT EXISTS`, `DO $$` 블록 | **삭제**. 새 DB는 처음부터 최종 컬럼을 갖고, 이후 변경은 §10의 번호 붙은 단계 파일 | `IssueSessionMapper.ensureColumns` · `ResearchJobMapper.ensureColumns` · `IssueEventMapper.renameLegacyKind` |
| 버전 조회 | `SHOW server_version` | `select sqlite_version()` | `Doctor` |
| 날짜 파라미터·반환 | `OffsetDateTime` 바인딩 | `Dates.format(…)` 문자열 바인딩, 반환은 `Dates.parse` | `ClaudeUsageMapper.since` · `threadDoneAt` · 모든 엔티티 날짜 필드 |

컬럼 이름 `at`·`key`·`value`·`level`·`type`·`name` 등은 따옴표 없이 쓸 수 있음을 시험으로 확인했다. 외래 키는 현행 스키마에 없다(`foreign_keys`는 §6에서 켜 두기만 한다).

## 6. 동시성 설정
| 설정 | 값 | 범위 | 거는 방법 |
|---|---|---|---|
| `journal_mode` | `WAL` | **파일에 한 번**(영속). 연결마다 걸어도 무해 | `SQLiteConfig.setJournalMode(WAL)` 또는 URL |
| `synchronous` | `NORMAL`(추천) | **커넥션마다** | `SQLiteConfig.setSynchronous(NORMAL)` |
| `busy_timeout` | `5000` ms | **커넥션마다** | `SQLiteConfig.setBusyTimeout(5000)` |
| `foreign_keys` | `ON` | **커넥션마다** | `SQLiteConfig.enforceForeignKeys(true)` |
| 트랜잭션 시작 | `BEGIN IMMEDIATE` | writer 커넥션 | `SQLiteConfig.setTransactionMode(IMMEDIATE)` — `setAutoCommit(false)` 때 적용 |
| 읽기 풀 | 읽기 전용 열기 | reader 커넥션 | `SQLiteConfig.setReadOnly(true)` **그리고** Hikari `setReadOnly(true)`(둘이 다르면 `Cannot change read-only flag` 오류, 시험 중 겪음) |
| 체크포인트 | 자동(`wal_autocheckpoint` 기본 1000쪽) + 종료 훅에서 `PRAGMA wal_checkpoint(TRUNCATE)` | 파일 | 가정: `journal_size_limit`은 64 MiB로 둔다(큰 `detail` 본문이 WAL을 키울 수 있음). 이번에 측정하지 않았다 |

결정과 근거:
- **`synchronous=NORMAL` 추천.** WAL에서 NORMAL은 앱 충돌에는 안전하고, OS 충돌·정전 때 마지막 몇 커밋을 잃을 수 있어도 파일은 깨지지 않는다. 이 DB의 데이터는 구성(소량, 재입력 가능)과 이력(재생성 가능)이라 허용 가능하다고 본다 — **가정**이며 §11에서 PM·사용자 확인 대상. FULL은 §8에서 Windows 약 2.5배·Linux(컨테이너) 약 6배 느렸다.
- 연결마다 거는 PRAGMA는 풀이 새 커넥션을 열 때마다 다시 적용돼야 한다. `SQLiteDataSource`에 `SQLiteConfig`를 넣으면 sqlite-jdbc가 매 커넥션에 적용하므로 Hikari `connectionInitSql`이 필요 없다(시험 구성이 이 방식).
- 읽기 전용 커넥션은 WAL 파일이 이미 있어야 열리므로 **writer 풀을 먼저 열고** reader 풀을 연다.
- `busy_timeout`은 안전망이다. 직렬화가 맞게 되어 있으면 쓰이지 않는다(§8 `busy=0`).

## 7. 쓰기 직렬화(OI-67)

### 7.1 쓰기 주체 전수(서비스 단위)
| 주체 | 스레드 | 쓰는 테이블 |
|---|---|---|
| `IssueAgentService` 메인 워커(`issue.concurrency`, 기본 2) | 고정 풀 2 | `issue_session`, `issue_event`(이벤트 버스 경유), `notification`, `claude_usage` |
| `IssueAgentService` 선분석 워커 | 단일 스레드 | 〃 (`claimState`로 메인 워커와 원자적 경합) |
| `IssueAgentScheduler`(스캔 2분·답변 폴링) | 스케줄러 풀 3 | `issue_session`, `notification` |
| `MessengerReceiver` 폴링(자기 대화 새 글 수신) | 스케줄러 풀 | `bot_setting`(메신저 커서) |
| `ResearchService` 워커·60초 틱·6시간 정리 | 단일 + 스케줄러 | `research_job`, `issue_event`, `notification`, `claude_usage` |
| `RoutineService` 60초 틱 | 스케줄러 | `routine`(`markRun`), `research_job`(접수) |
| `MaintainService` 워커 | 단일 스레드 | `maintain_turn`, `issue_event`, `claude_usage` |
| `IssueEventBus`(스트림 한 줄마다 insert) | 위 워커들 | `issue_event` — **가장 잦은 쓰기** |
| HTTP 요청 스레드(`SettingService`·`SkillService`·`McpConfigService`·`RoutineService`·이슈 시작·답변·메신저 알림 설정) | Tomcat 최대 16 | `bot_setting`, `agent_skill`, `mcp_server`, `routine`, `issue_session` |
| 기동 시(스킬 심기·`AlertService` ApplicationReady) | 메인 스레드 | `agent_skill`, `bot_setting`, `notification` |
| 종료 훅(`IssueAgentService` 종료 처리) | 종료 스레드 | `issue_session` — **writer 풀이 이미 닫히면 안 된다**(종료 순서 확인 필요) |

동시에 쓰기를 시도할 수 있는 스레드는 최대 워커 5개 + 스케줄러 3개 + HTTP 16개다. 현행 앱에는 `@Transactional`이 없고 쓰기는 모두 단일 문장 자동 커밋이다(②-a가 여러 문장 쓰기를 새로 만들지 않는 한 `writeTx`는 거의 쓰이지 않는다).

### 7.2 세 방식 비교
| 기준 | ① 단일 writer 커넥션 + 읽기 풀 | ② 앱 잠금(공용 풀 + 쓰기 구간 잠금) | ③ 풀 크기 1 |
|---|---|---|---|
| `SQLITE_BUSY` 0 보장 | **구조적**: writer 커넥션이 하나뿐이라 쓰기 경합이 없다. 읽기 트랜잭션은 읽기 전용이라 쓰기로 승격할 수 없다(시험: 읽기 풀에서 쓰면 `readonly` 오류로 **즉시 크게** 실패). | **규율에 의존**: 잠금 안 쓴 쓰기 한 곳이 있으면 그 경로만 BUSY. 공용 풀의 읽기 트랜잭션이 쓰기로 승격하면 잠금 밖이라도 BUSY | 구조적(연결 하나). 읽기도 같은 연결을 쓰므로 승격 문제 없음 |
| 쓰기 중 읽기 지연(화면 폴링·SSE) | 없음(WAL 스냅샷, 별도 풀) | 없음(WAL, 공용 풀 안의 다른 연결) | **있음**: 읽기도 연결 하나를 기다림. 쓰기가 느리면(큰 `detail`) 폴링이 줄 선다 |
| 트랜잭션 경계 | `writeTx`가 한 연결에서 `BEGIN IMMEDIATE`…COMMIT. 여러 문장 쓰기를 같은 연결에 묶기 쉬움 | 잠금 안에서 연결 하나로 트랜잭션. 잠금과 트랜잭션 순서를 맞춰야 함(데드락 주의: 잠금 → 연결 순서 고정) | 풀 크기 1이라 중첩 호출(트랜잭션 안에서 다른 repository 호출)이 **자기 자신을 기다려 교착** |
| 잠금을 빠뜨릴 위험 | 낮음: 쓰기/읽기가 메서드(`write`/`read`)로 갈린다. 잘못 가르면 읽기 풀이 크게 실패 | **높음**: 호출 지점마다 잠금 필요, 빠뜨려도 평소엔 안 터짐 | 없음 |
| 코드량 | `SqliteDb` 한 클래스(시험용 약 140줄). 저장소는 `write`/`read` 두 메서드로 호출 | 잠금 한 개 + 모든 쓰기 메서드 감싸기 | 가장 적음(설정만) |
| native 호환 | 일반 JDBC + Hikari. **가정**: Boot native에서 Hikari·sqlite-jdbc는 T-045로 가능성 확인 범위 안(추가 시험은 ②-b·native 단계) | 〃 | 〃 |
| 측정(§8, 8스레드×500, 읽기 2) | 4,000/4,000, busy 0 | 4,000/4,000, busy 0 | 4,000/4,000, busy 0 (Linux FULL에서 가장 느림 — 읽기 스레드가 같은 연결을 두고 경쟁하는 영향으로 **추정**, Windows에서는 차이 없음) |

**추천: ① 단일 writer 커넥션 + 읽기 전용 풀.** 이유: (a) BUSY 0이 규율이 아니라 구조로 보장되고, (b) 읽기가 쓰기에 막히지 않으며, (c) 잘못 쓰면 조용히 틀리지 않고 크게 실패한다. 처리량은 세 방식이 같다(§8) — 병목은 어차피 SQLite의 쓰기 잠금 하나다.

②-a 이관 지시서에 넣을 구현 규칙:
1. DataSource는 둘: `writer`(Hikari 풀 1, `SQLiteConfig` = WAL·NORMAL·`busy_timeout=5000`·`foreign_keys`·`transaction_mode=IMMEDIATE`)와 `reader`(Hikari 풀 4, 읽기 전용 열기). writer를 먼저 연다.
2. 모든 repository는 `JdbcClient` 두 개(writer·reader)를 받는다. `INSERT`·`UPDATE`·`DELETE`·`INSERT … RETURNING`은 writer, `SELECT`는 reader. **쓰기 직후 같은 요청 안에서 읽는 값은 writer로 읽는다**(읽기 풀은 커밋된 데이터는 보지만 같은 순간의 보장은 약하다 — 필요한 곳만).
3. 여러 문장을 한 덩어리로 써야 하면 `writeTx`(한 연결, 짧게). 트랜잭션 안에서 외부 호출(LLM·git·HTTP)을 하지 않는다 — writer 풀이 막혀 모든 쓰기가 선다.
4. writer 풀을 닫는 순서는 종료 훅(`issue_session` 정리) 이후. 종료 시 `wal_checkpoint(TRUNCATE)`.
5. `Hikari connectionTimeout`은 쓰기 대기열을 견딜 값(시험 120 s)으로 두고, 쓰기 한 건은 짧게 유지한다(큰 `detail` 본문은 한 문장으로).

### 7.3 OI-67의 「3,998/4,000행 — 2행 유실」은 어디서 났나
`spike/native`의 `Checks.insertRows`(ⓓ 시험)는 스레드 8개가 각각 500번 `insert`를 **자동 커밋 단일 문장**으로 보내고, 예외가 나면 `catch (Exception e)`에서 메시지에 `BUSY`/`locked`가 있으면 `busy` 카운터만 올리고 **재시도 없이 다음 행으로 넘어간다**(`serialized=false` 경로는 잠금도 없다). 즉 2행 유실 = **insert 2건이 예외로 끝났고 재시도하지 않았다**는 코드상 확실한 사실이다. 그 예외가 BUSY인지는 같은 시험이 `busy` 카운터로 구분하지만 이 보고서의 환경에서 그 원본 실행을 다시 하지는 않았다. 예외의 **원인**(왜 `busy_timeout=5000`이 있는데도 BUSY가 났나)은 추정이다: SQLite는 교착 가능성이 있거나 읽기 스냅샷에서 쓰기로 승격하려는 경우에는 busy 핸들러를 부르지 않고 즉시 BUSY를 돌려준다. 이 보고서의 기준선(CONCURRENT)은 일부러 「읽고 나서 쓰는」 트랜잭션을 써서 그 경로를 재현했고, 두 OS 모두 대량 유실이 났다(§8). 단순 자동 커밋 insert만으로는 이번에 재현을 시도하지 않았다. 결론: **유실은 SQLite 결함이 아니라 재시도·직렬화가 없는 쓰기 경로의 결과**이고, §7.2의 직렬화가 막는다. 앱 쪽에서 예외를 삼키는 지점이 없는지(`catch`로 로그만 남기는 곳)는 ②-a에서 BUSY를 오류로 올리는 방침을 정해야 한다(§11).

## 8. 실측
측정 대상: `spike/sqlite`의 `Measure`(모드 4 × sync 2 × 3회). 쓰기 스레드 8 × 500행, 읽기 스레드 2개가 동시에 `select count(*)`를 반복. **각 쓰기는 「읽고 나서 쓰는」 트랜잭션**(`select count(*) … where th = ?` → `insert` → commit)이고 재시도하지 않는다. 한 건 실패 = 한 행 유실. `busy`는 쓰기·읽기 스레드의 `SQLITE_BUSY`/`LOCKED` 오류 합계. 임시 디렉터리의 SQLite 파일, WAL, 풀: CONCURRENT·LOCK 5, POOL1 1, SINGLE_WRITER = writer 1 + reader 4(읽기 전용).

실행 환경: Windows = 이 PC(JDK 21, Gradle 9.2.1). Linux = T-045와 같은 podman 컨테이너 방식(GraalVM 빌더 이미지의 JDK 25, 컨테이너 안 overlay 파일 시스템, 같은 podman VM). 두 환경 모두 `MEASURE` 줄은 실행 출력 원문이다(다른 줄은 붙이지 않았다).

### 8.1 Windows (`os=win`, 24줄)
```text
MEASURE os=win mode=concurrent sync=NORMAL journal=WAL rows=4000/890 busy=3110 ms=980
MEASURE os=win mode=concurrent sync=NORMAL journal=WAL rows=4000/1069 busy=2931 ms=924
MEASURE os=win mode=concurrent sync=NORMAL journal=WAL rows=4000/1034 busy=2966 ms=819
MEASURE os=win mode=lock sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=2830
MEASURE os=win mode=lock sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=2509
MEASURE os=win mode=lock sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=2664
MEASURE os=win mode=single-writer sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=2720
MEASURE os=win mode=single-writer sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=2561
MEASURE os=win mode=single-writer sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=3041
MEASURE os=win mode=pool1 sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=2953
MEASURE os=win mode=pool1 sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=2415
MEASURE os=win mode=pool1 sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=2531
MEASURE os=win mode=concurrent sync=FULL journal=WAL rows=4000/321 busy=3679 ms=831
MEASURE os=win mode=concurrent sync=FULL journal=WAL rows=4000/302 busy=3698 ms=574
MEASURE os=win mode=concurrent sync=FULL journal=WAL rows=4000/320 busy=3680 ms=592
MEASURE os=win mode=lock sync=FULL journal=WAL rows=4000/4000 busy=0 ms=6740
MEASURE os=win mode=lock sync=FULL journal=WAL rows=4000/4000 busy=0 ms=6702
MEASURE os=win mode=lock sync=FULL journal=WAL rows=4000/4000 busy=0 ms=6585
MEASURE os=win mode=single-writer sync=FULL journal=WAL rows=4000/4000 busy=0 ms=6717
MEASURE os=win mode=single-writer sync=FULL journal=WAL rows=4000/4000 busy=0 ms=6579
MEASURE os=win mode=single-writer sync=FULL journal=WAL rows=4000/4000 busy=0 ms=6718
MEASURE os=win mode=pool1 sync=FULL journal=WAL rows=4000/4000 busy=0 ms=6869
MEASURE os=win mode=pool1 sync=FULL journal=WAL rows=4000/4000 busy=0 ms=6785
MEASURE os=win mode=pool1 sync=FULL journal=WAL rows=4000/4000 busy=0 ms=9072
```

### 8.2 Linux (`os=linux`, 24줄)
```text
MEASURE os=linux mode=concurrent sync=NORMAL journal=WAL rows=4000/1359 busy=2641 ms=818
MEASURE os=linux mode=concurrent sync=NORMAL journal=WAL rows=4000/1516 busy=2484 ms=786
MEASURE os=linux mode=concurrent sync=NORMAL journal=WAL rows=4000/1549 busy=2451 ms=767
MEASURE os=linux mode=lock sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=2015
MEASURE os=linux mode=lock sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=3212
MEASURE os=linux mode=lock sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=1770
MEASURE os=linux mode=single-writer sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=3089
MEASURE os=linux mode=single-writer sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=2909
MEASURE os=linux mode=single-writer sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=2007
MEASURE os=linux mode=pool1 sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=1386
MEASURE os=linux mode=pool1 sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=2006
MEASURE os=linux mode=pool1 sync=NORMAL journal=WAL rows=4000/4000 busy=0 ms=1756
MEASURE os=linux mode=concurrent sync=FULL journal=WAL rows=4000/92 busy=3908 ms=755
MEASURE os=linux mode=concurrent sync=FULL journal=WAL rows=4000/59 busy=3941 ms=521
MEASURE os=linux mode=concurrent sync=FULL journal=WAL rows=4000/137 busy=3863 ms=1098
MEASURE os=linux mode=lock sync=FULL journal=WAL rows=4000/4000 busy=0 ms=12429
MEASURE os=linux mode=lock sync=FULL journal=WAL rows=4000/4000 busy=0 ms=12456
MEASURE os=linux mode=lock sync=FULL journal=WAL rows=4000/4000 busy=0 ms=11620
MEASURE os=linux mode=single-writer sync=FULL journal=WAL rows=4000/4000 busy=0 ms=12108
MEASURE os=linux mode=single-writer sync=FULL journal=WAL rows=4000/4000 busy=0 ms=12832
MEASURE os=linux mode=single-writer sync=FULL journal=WAL rows=4000/4000 busy=0 ms=12710
MEASURE os=linux mode=pool1 sync=FULL journal=WAL rows=4000/4000 busy=0 ms=14334
MEASURE os=linux mode=pool1 sync=FULL journal=WAL rows=4000/4000 busy=0 ms=18569
MEASURE os=linux mode=pool1 sync=FULL journal=WAL rows=4000/4000 busy=0 ms=18912
```

### 8.3 해석
| 환경 | sync | concurrent (유실 행 / 4,000) | lock · single-writer · pool1 (시간, 3회 범위) |
|---|---|---|---|
| Windows | NORMAL | 2,931~3,110 | lock 2.5~2.8 s · single-writer 2.6~3.0 s · pool1 2.4~3.0 s |
| Windows | FULL | 3,679~3,698 | lock 6.6~6.7 s · single-writer 6.6~6.7 s · pool1 6.8~9.1 s |
| Linux 컨테이너 | NORMAL | 2,451~2,641 | lock 1.8~3.2 s · single-writer 2.0~3.1 s · pool1 1.4~2.0 s |
| Linux 컨테이너 | FULL | 3,863~3,941 | lock 11.6~12.5 s · single-writer 12.1~12.8 s · pool1 14.3~18.9 s |

- **직렬화 3방식(lock·single-writer·pool1) 36줄(OS당 18줄) 전부에서 `rows` 기대=실제, `busy=0`**이다. 직렬화 없는 CONCURRENT는 Windows·Linux 모두 매 회 `rows`가 기대보다 훨씬 작고 `busy` + `rows` 실제 = 4,000으로 맞는다 — 유실된 행은 전부 BUSY 예외 한 건씩이다(§7.3의 「예외 삼킴 = 유실」과 같은 구조).
- 세 직렬화 방식의 처리량은 같은 수준이다(Windows는 범위가 겹친다). 병목은 SQLite의 쓰기 잠금이고 방식 차이가 아니다. Linux 컨테이너 NORMAL은 실행마다 편차가 크다(예: lock 1.8~3.2 s) — 한 번씩의 차이로 순위를 매기지 않는다.
- **FULL은 NORMAL보다 느리다**: Windows 약 2.6배, Linux 컨테이너 약 5~6배(컨테이너의 overlay 파일 시스템 fsync 비용이 큰 것으로 **추정**). 쓰기 건당 시간은 NORMAL 기준 Windows 약 0.65 ms, FULL 약 1.7 ms.
- pool1은 Linux FULL에서만 눈에 띄게 느렸다(14.3~18.9 s 대 12 s대). 읽기 스레드 2개가 쓰기와 같은 연결 하나를 두고 줄 서기 때문일 가능성이 있으나 **원인은 이번 측정으로 확인하지 않았다**(Windows에는 같은 차이가 없다).
- **측정하지 않은 것**: 읽기 지연(화면 폴링·SSE가 쓰기 중 얼마나 기다리나), 큰 `detail`(수 MB) 쓰기, WAL 크기 증가, 장시간 실행. 읽기 쓰기 모두 `busy`만 셌다. 이 시험의 쓰기는 「읽고 나서 쓰기」라 단순 자동 커밋 insert보다 가혹하다(OI-67의 원 시험과 다른 조건).

### 8.4 ②-a 완료 조건용 실측 계획
| 항목 | 내용 |
|---|---|
| 시험 이름 | `SqliteWriteSerializationTest` (repository 계층 실제 코드로): ① 8스레드 × 500행을 `IssueEventRepository.insert`로(읽기 2스레드 `listAfterLight` 폴링 동시) ② 같은 시각에 `SettingRepository.upsert`·`NotificationRepository.insert`·`ClaudeUsageRepository.insert`를 섞은 쓰기 8스레드 ③ writer 풀을 거치지 않은 쓰기(읽기 풀에 쓰기)가 `readonly`로 실패 |
| 통과 기준 | 모든 쓰기 건 성공: `rows` 기대=실제, `busy=0`, 기타 예외 0. `sync=NORMAL`(추천값)과 `FULL` 둘 다. 3회 반복 모두 통과 |
| 환경 | Windows(이 PC) + Linux(podman 컨테이너, T-045 방식) 양쪽. Linux 불가 시 SKIP 사유를 남기고 PM이 판단 |
| 참고 측정 | `spike/sqlite`의 `Measure`를 ②-a 이후에도 기준선으로 남겨 두고, 읽기 지연 p99(쓰기 부하 중 `listAfterLight`)를 추가로 잰다 — 기준값은 가정으로 100 ms(PM 확인) |
| 실행 명령 | `./gradlew.bat test --tests "*SqliteWriteSerializationTest"`(Windows), Linux는 `spike/native/scripts/lib-linux.sh`와 같은 컨테이너에서 같은 Gradle 명령. 이번 보고서의 기준선 재현: `cd spike/sqlite && ./gradlew.bat -q measure -PmeasureArgs="sync=NORMAL"` |

## 9. 테이블 분류(이관)
구성 묶음(`BundleController` export/import)이 현재 싣는 것: 스킬, 사용자 정의 MCP 서버, 루틴, 설정(에이전트 모델 6키·서브/팀 에이전트 토글·대상 프로젝트). D-5 A 「구성만」.

| 테이블 / 키 | 분류 | 비고 |
|---|---|---|
| `agent_skill` | ① 묶음이 옮김 | |
| `mcp_server` | ① 묶음이 옮김 | 비밀 헤더는 `${ENV}` 자리표시자만 통과(현행 검증) |
| `routine` | ① 묶음이 옮김(설정 컬럼) | `last_run_at`·`last_job_id`·`created_at`·`updated_at`은 새 DB에서 초기화 — `isDue`는 `updated_at`을 보므로 import 시각이 곧 「수정 시각」이 되어 지난 시각의 즉시 실행이 막힌다 |
| `bot_setting.projects` | ① | `gitlab_projects`(옛 키)는 새 DB로 가져오지 않는다 |
| `bot_setting.agent_design_model`·`agent_design_effort`·`agent_dev_model`·`agent_dev_effort`·`agent_verify_model`·`agent_verify_effort` | ① | 묶음의 `designModel` 등 |
| `bot_setting.agent_subagents`·`agent_teams` | ① | 묶음의 `subagents`·`teams` |
| `bot_setting.messenger_notify_off` | **② 구성이지만 묶음에 없음** | 알림 유형 끄기 목록. 묶음에 추가하면 FR-707 범위가 넓어지므로 PM 결정 |
| `bot_setting.messenger_cursor.<provider>` | ③ 옮기지 않음 | 새 설치는 커서 없이 시작(메시지를 다시 읽지 않도록 어댑터가 현재 위치부터 시작하는지 ⑤에서 확인) |
| `bot_setting.usage_plan_snapshot`·`usage_window_capacity` | ③ | 사용량 캐시·추정치 |
| `bot_setting.skills_seeded` | ③ | 새 설치가 기본 스킬을 다시 심고, import가 같은 이름을 덮는다 |
| `bot_setting.issue_event_kind_renamed` | ③ (폐기) | 새 DB에는 옛 kind가 없어 필요 없음 |
| `issue_session`·`issue_event` | ③ 이력 | |
| `research_job`·`maintain_turn` | ③ 이력 | 첨부 이미지 파일(`research-attach/`)도 옮기지 않음 |
| `claude_usage`·`notification` | ③ 이력 | |

연동 자격증명(메신저 토큰·GitHub 토큰·LLM 구독)은 **DB에 없다** — `.env`/연동 설정 파일(FR-709·D-15)이며 묶음에도 넣지 않는다. 묶음이 빠뜨린 구성: `bot_setting.messenger_notify_off` 하나. (메신저·코딩 에이전트 구현체 선택은 `.env`라 DB 분류 대상이 아니다.)

## 10. 스키마 생성·변경 방식
**제안: `PRAGMA user_version` 기반 순차 단계 파일.** `Schema.apply`(시험 구현, `spike/sqlite`)가 `schema/00N_*.sql`을 번호 순서로, **단계마다 한 트랜잭션**으로 적용하고 끝에 `PRAGMA user_version = N`을 건다. SQLite는 DDL도 트랜잭션이라 중간 실패 시 되돌려진다(`CREATE … IF NOT EXISTS`로 한 번 더 멱등 — 시험 `ddl_applies_twice_…`가 두 경로(user_version·원문 재실행)를 모두 확인). 이미 적용된 단계 파일은 고치지 않고 새 파일을 추가한다(pg-dba §2 규칙과 같은 정신, Flyway 도입은 불필요하다고 판단).
- 대체되는 것: 각 매퍼의 `ensureTable`·`ensureIndex`·`ensureColumns`·`renameLegacyKind`(기동 때 호출하는 약 15곳), `db/schema.sql`, `Bootstrap`의 schema.sql 실행·DROP 제거·문장 분리 코드.
- `Bootstrap`·`EmbeddedDb`에서 빠질 것: 내장 PostgreSQL 기동(`EmbeddedDb`, zonky, `pgdata-embedded/`·`pg-bin/`, 포트 54329, 127.0.0.1 trust), `DB_URL` 자동 결정(기본값은 홈 아래 SQLite 파일 경로), 종료 훅의 DB 내리기, `Doctor`의 `SHOW server_version`(→ `sqlite_version()`)과 DB 점검 문구. `Bootstrap`은 `.env` 틀과 DB 파일 위치 결정만 남는다.
- 단계 적용 시점: writer 풀이 열린 직후, 서비스 빈이 DB를 쓰기 전. 한 곳(`Schema.apply`)에서만.
- 새 DB는 옛 PG 스키마를 이어받지 않는다(D-5 A). `ensureColumns`의 「옛 이름 변경」은 폐기.

## 11. ②-a 지시서에 넣을 것
**완료 조건 후보**
- [ ] `schema/001_init.sql`이 §4와 동일하고 `Schema.apply` 두 번 호출이 안전하다(시험)
- [ ] 10개 매퍼가 `JdbcClient` repository로 바뀌고 문장 79개가 §5 규칙대로 대응된다(기존 매퍼 시험 → repository 시험으로 이관, 문장별 왕복)
- [ ] 날짜는 `Dates`만 거친다: 저장 문자열이 고정 3자리 UTC임을 보는 시험, 정렬·범위·KST 경계 시험(`spike/sqlite` 시험을 출발점으로)
- [ ] §7.2 구현 규칙 5개(writer 풀 1 + 읽기 전용 풀, `BEGIN IMMEDIATE`, 종료 순서)와 §8.4 실측 계획이 통과한다 — Windows·Linux
- [ ] `RoutineService.isDue`·`UsageService`·`BundleController`의 날짜 처리가 같은 결과를 낸다(기존 시험 통과)
- [ ] `Bootstrap`·`EmbeddedDb` 제거 후에도 `/api/system/status`가 뜬다(빈 배선 오류는 단위 시험이 못 잡는다는 프로젝트 함정)

**위험**
- 쓰기 방향 오분류: 읽기 풀로 쓰면 크게 실패하므로 발견은 쉽지만, 쓰기 직후 읽기(read-your-writes)를 읽기 풀로 하면 매우 드물게 직전 값을 볼 수 있다. 해당 지점(`IssueSessionMapper.claimState` 직후 `find` 등)은 writer로 읽는다.
- writer 풀 점유: 긴 쓰기·트랜잭션 안의 외부 호출은 모든 쓰기를 세운다(규칙 3).
- 종료 순서: 종료 훅이 writer 풀이 닫힌 뒤 쓰면 실패한다.
- WAL 파일 크기: 큰 `detail` 본문과 체크포인트 정책은 측정하지 않았다(§6 가정).
- native 호환은 ②-b·native 단계에서 별도 확인(Hikari·sqlite-jdbc 조합은 시험 앱에서 가능성만 확인됨).

**결정이 필요한 것(PM·사용자)**
1. `synchronous=NORMAL`(추천) 허용 여부 — OS 충돌 시 마지막 커밋 유실을 받아들이는가(§6 가정).
2. 날짜 형식 확정(ISO UTC 문자열, §3).
3. `messenger_notify_off`를 구성 묶음에 추가할지(§9).
4. `VARCHAR(n)` 길이 제한을 `CHECK`로 유지할지 포기할지(§2 가정: 포기).
5. BUSY 오류를 앱에서 어떻게 다룰지(재시도 없이 오류로 올림을 추천 — 직렬화가 맞으면 발생하지 않아야 함).
6. 읽기 지연 목표값(§8.4 가정 100 ms).

## 파일 지도
| 파일 | 추가/수정 | 역할 (한 줄) |
|---|---|---|
| `spike/sqlite/build.gradle`, `settings.gradle`, `.gitignore` | 추가 | 독립 Gradle 프로젝트(JUnit 5 + sqlite-jdbc 3.54.1.0 + `spring-jdbc`의 `JdbcClient` + Hikari) |
| `spike/sqlite/gradlew`, `gradlew.bat`, `gradle/wrapper/*` | 추가 | `spike/native`의 래퍼 복사(Gradle 9.2.1) |
| `spike/sqlite/src/main/resources/schema/001_init.sql` | 추가 | §4 DDL 원문(10개 테이블) |
| `spike/sqlite/src/main/java/spike/sqlite/Dates.java` | 추가 | 날짜 형식 규칙(`format`·`parse`·`NOW_SQL`) |
| `spike/sqlite/src/main/java/spike/sqlite/Schema.java` | 추가 | `user_version` 단계 적용기(§10) |
| `spike/sqlite/src/main/java/spike/sqlite/SqliteDb.java` | 추가 | 직렬화 4모드(`write`·`writeTx`·`read`) 구현 |
| `spike/sqlite/src/main/java/spike/sqlite/Workload.java`, `Measure.java` | 추가 | 측정 부하(8×500, 읽기 2)와 `MEASURE` 출력 진입점 |
| `spike/sqlite/src/test/java/spike/sqlite/SchemaAndStatementTest.java` | 추가 | DDL·upsert·생성 키·문장 변환 시험 |
| `spike/sqlite/src/test/java/spike/sqlite/DateAndConcurrencyTest.java` | 추가 | 날짜 왕복·정렬·경계, 직렬화 3모드, 읽기 풀 쓰기 거부 시험 |
| `docs/tasks/results/T-047-sqlite-설계안.md` | 추가 | 이 보고서 |
| `docs/tasks/T-047-sqlite-설계안.md` | 수정 | 검증 증거·상태만 |

## 주요 결정
| 결정 | 이유 | 검토한 대안 |
|---|---|---|
| 시험 도구는 Spring 컨텍스트 없이 `spring-jdbc`의 `JdbcClient`만 | ②-a가 `JdbcClient`를 쓰므로 같은 API로 문장을 검증, 컨텍스트 없이 빨리 돈다 | 순수 JDBC(②-a 코드와 거리), Spring Boot 시험(과함) |
| 풀은 Hikari | 현행 앱이 Hikari(풀 5)라 같은 풀로 시험 | 직접 구현 풀 |
| 날짜: ISO UTC 문자열 고정 3자리 | §3 | epoch 밀리초 |
| STRICT + `AUTOINCREMENT` | §2·§4 | 느슨한 타입, 롤링 rowid |
| 추천: 단일 writer 커넥션 + 읽기 전용 풀 | §7.2 | 앱 잠금, 풀 크기 1 |
| 기준선(CONCURRENT)은 「읽고 쓰는」 트랜잭션 | 읽기→쓰기 승격 BUSY까지 포함하라는 지시서 기준(§7) | 단순 insert(OI-67 원 조건 — 재현 시도 안 함) |

## 지시서 밖 추가
없음. (`spike/sqlite/`·이 보고서·지시서의 검증 증거·상태만 만들거나 고쳤다. 메인 앱 파일은 읽기만.)

## 제안
- **P-001 §1.2와 현행 코드 차이**: `now()` 70곳으로 쓰였으나 이번 집계는 소스 54 + `db/schema.sql` 14 = 68(2 차이, 원인 미확인). 나머지(`timestamptz` 37, `bigserial` 14, `ON CONFLICT` 5, 매퍼 문장 79)는 일치.
- **03에 옮길 때**: `db/schema.sql`과 `ensureTable()`은 `research_job`에서 다르다(§1.1). 03은 schema.sql 기준(5개 컬럼 포함)이어야 한다.
- **02 D-14 보완**: 직렬화 방식(§7.2 추천)과 날짜 형식(§3)을 D-14의 「넘겨받을 설계 항목」 결정으로 기록할 것.
- **구성 묶음**: `messenger_notify_off`가 묶음에서 빠져 있다(§9) — FR-707 범위 판단 필요.
- **dba 영역(인덱스)**: 이번 설계는 인덱스를 늘리지 않았다. 목록 쿼리(`issue_session`의 `state`·`created_at` 필터)에 대한 인덱스는 필요하면 dba가 판단.
- **측정 보강**: 읽기 지연·큰 본문 쓰기·WAL 크기는 ②-a에서 측정(§8.4).
- **시험 구성 주의**: `spike/sqlite/`의 시험은 사용자 PC·Windows 경로에 의존하지 않는다(임시 디렉터리).

## 검증
- 검증 명령: `(cd spike/sqlite && ./gradlew.bat test)` → `BUILD SUCCESSFUL`, 시험 22개 전부 통과, 실패 0. `git diff --stat HEAD -- src db build.gradle settings.gradle gradle spike/native` → 출력 없음. `git status --porcelain` → `spike/sqlite/`와 이 보고서뿐(지시서는 검증 증거·상태 수정 후 추가됨). `MEASURE os=win` 24줄, `MEASURE os=linux` 24줄, 보고서의 `io.github.` 0줄, §4 DDL = `001_init.sql`(diff 일치).
- 테스트: 22개(SchemaAndStatementTest 12 + DateAndConcurrencyTest 10). 이번 작업은 설계 시험 코드라 커버리지 수치는 측정하지 않았다. 시험은 초안을 먼저 쓰고 돌린 뒤 고쳤다(엄밀한 RED 선행 아님: 첫 실행은 컴파일 오류·Hikari 읽기 전용 플래그 오류로 실패했고 구현을 고쳐 통과).
- security-scan: `security-scan` skill을 호출해 `spike/sqlite/`를 검사했다. 비밀값·`exec`류 없음. 문자열 연결 SQL은 `Schema`의 `PRAGMA user_version = <내부 int>`(PRAGMA는 바인딩 불가, 외부 입력 아님)와 시험 전용 DDL뿐. 시험 DB는 임시 디렉터리. 발견 사항 없음.
- Linux 측정: podman 컨테이너(T-045와 같은 빌더 이미지)에서 실행했다(SKIP 아님).
