# 03. 데이터 모델 설계서

> Dev Agent — 개인 개발 서버용 에이전트 운용 플랫폼으로의 전환(2.0)
> 버전 0.6 · 2026-12-07 · 상태: Draft
> 대상: **PostgreSQL 16**(2.x) · **SQLite**(3.0.0, ②-a부터 — §4.2·§7)
> 선행 문서: [02. 아키텍처 설계서](./02-architecture.md)

현재 스키마의 기준은 `db/schema.sql`과 각 매퍼의 `ensureTable()`이다. 이 문서는 **단계별 변경**만 적는다. 새 테이블은 없다. 3.0.0(②-a)의 SQLite 설계는 §4.2·§7이 기준이고, 근거·실측은 [T-047 설계 보고서](./tasks/results/T-047-sqlite-설계안.md)다.

---

## 1. ERD (목표 — 남는 테이블)

```mermaid
erDiagram
    issue_session ||--o{ issue_event : "session_id"
    research_job ||--o{ issue_event : "session_id = 10억 + id"
    maintain_turn ||--o{ issue_event : "session_id = 20억 + id"
    research_job ||--o{ research_job : "root_id"
    routine ||--o{ research_job : "last_job_id"
    bot_setting {
        varchar key PK
        text value
    }
    issue_session {
        bigserial id PK
        text project_path "owner/repo"
        bigint issue_number
        varchar state
        text pr_url
    }
    issue_event {
        bigserial id PK
        bigint session_id
        varchar kind
    }
    research_job {
        bigserial id PK
        bigint root_id
        text projects
        varchar state
    }
    maintain_turn {
        bigserial id PK
        bigint thread_id
    }
    routine {
        bigserial id PK
    }
    notification {
        bigserial id PK
    }
    claude_usage {
        bigserial id PK
    }
    mcp_server {
        varchar name PK
    }
    agent_skill {
        varchar name PK
    }
```

외래 키 제약은 지금도 없다(`issue_event.session_id`는 값 규약으로만 연결). 그대로 둔다.

## 2. 설계 결정

| 결정 | 이유 | 관련 요구사항 |
|---|---|---|
| **Phase 2**: `chat_message`·`chat_room_cursor`·`chat_summary`·`mention_reply` 삭제 | 수집·요약·멘션 제거. 메시지를 저장하지 않는다 | FR-201 |
| **Phase 2**: `doc_chunk` 삭제 | 사내 문서 RAG 제거(OI-02) | FR-202 |
| **Phase 2**: `issue_session.wait_after_seq` 삭제 | 답변을 `chat_message.seq` 기준으로 소비하지 않는다([02 §3.1](./02-architecture.md#31-메신저-명령답변-수신-fr-203-fr-204)) | FR-204 |
| **Phase 2**: 메신저 수신 커서는 `bot_setting`의 키 `messenger_cursor.<provider>`(구현체별 하나, 예 `messenger_cursor.telegram`)로 저장. 값은 어댑터가 정한 문자열 그대로. 테이블을 만들지 않는다 | 구현체마다 값 하나면 충분하다. 구현체를 바꿔도 다른 구현체의 커서를 해석하지 않는다(T-006) | FR-203 |
| **Phase 2**: `bot_setting`의 방 설정 키(자동응답 방 등)와 `messenger_notify_off`의 `summary`·`mention` 값은 쓰지 않는다 | 기능 제거 | FR-205 |
| **Phase 3**: `issue_session.project_id`(GitLab 숫자 id) 삭제 | GitHub는 `owner/repo`로 식별한다 | FR-301 |
| **Phase 3**: `issue_session.issue_iid` → `issue_number`, `mr_url` → `pr_url` | GitHub 용어 | FR-305 |
| **Phase 3**: `issue_session.work_id` 삭제, `base_branch`는 유지(값 = 저장소 기본 브랜치) | 일감번호 추출 폐지(OI-10) | FR-304 |
| **Phase 3**: `issue_event.kind` 값 `GITLAB` → `REMOTE` | 호스팅 이름을 값에 넣지 않는다 | NFR-401 |
| **Phase 3**: `bot_setting` 키 `gitlab_projects` → `projects` | [02 §4.2 D-10](./02-architecture.md#d-10-개명-범위) | FR-301 |
| 기존 데이터를 옮기지 않는다. 서버는 **공유 PostgreSQL 인스턴스 안의 전용 DB(전용 role 소유, 빈 상태)** 에서 시작하고, 스키마는 앱의 첫 기동(`Bootstrap`)이 `public` 스키마에 만든다 | 하위 호환 불필요, 2026-11-24 결정(OI-08). [02 §4.2 D-3](./02-architecture.md) | CON-06 |
| 전용 DB 밖의 객체(다른 DB, role, 확장)를 만들거나 바꾸는 DDL을 넣지 않는다. `db/schema.sql`을 사람이 직접 실행하지 않는다(파일 앞의 DROP 문) | 공유 인스턴스 | CON-06 |
| `mcp_server`는 유지한다(사용자 정의 MCP 등록 — 가정 AS-07). 내장 운영 MCP 제거에 따른 테이블 변경은 없다(내장 3종은 설정값이었다) | OI-03 | FR-208 |
| 마이그레이션 스크립트를 만들지 않는다. 개발 PC의 기존 DB는 버리고 새로 만든다 | 위와 같음. 변경이 삭제·개명뿐이라 dba 설계 단계를 두지 않고 backend-dev 지시서 범위에 명시한다 | — |

주의: 매퍼의 `ensureTable()`은 멱등 생성만 하고 컬럼을 지우거나 이름을 바꾸지 않는다. 개명·삭제 뒤에는 `db/schema.sql`과 `ensureTable()` 정의가 **같아야** 하고, 옛 DB에 붙으면 동작을 보장하지 않는다(빈 DB 전제).

## 이름 규칙

기존 규칙을 유지한다(새 테이블이 없으므로 표준 접두어 `tn_`을 도입하지 않는다).

| 대상 | 규칙 | 예 |
|---|---|---|
| 테이블 | snake_case 단수형, 접두어 없음 | `issue_session` |
| PK | `id BIGSERIAL` 또는 자연 키 | `agent_skill.name` |
| 인덱스 | `idx_<테이블>_<용도>` | `idx_issue_event_session` |

## 3. 상태 머신

### 3.1 이슈 세션 (변경 없음)

```mermaid
stateDiagram-v2
    [*] --> NEW
    NEW --> PREPARING: 선분석(앞 건 대기 중)
    PREPARING --> READY
    READY --> DESIGN_WAIT: 앞 건 종료 후 제시
    NEW --> ANALYZING
    ANALYZING --> DESIGN_WAIT
    DESIGN_WAIT --> FIXING: 진행
    DESIGN_WAIT --> ANALYZING: 피드백(재설계)
    FIXING --> VERIFYING
    VERIFYING --> FIXING: FAIL(자동 재수정 최대 2회)
    VERIFYING --> REVIEW_WAIT
    REVIEW_WAIT --> FIXING: 피드백
    REVIEW_WAIT --> PUSHING: 진행
    PUSHING --> DONE
    DESIGN_WAIT --> ABORTED: 중단
    REVIEW_WAIT --> ABORTED: 중단
    ANALYZING --> FAILED
    FIXING --> FAILED
    PUSHING --> FAILED
    DONE --> [*]
```

### 3.2 상태 코드
| 코드 | 의미 | 종료 상태 여부 |
|---|---|---|
| NEW / PREPARING / READY | 대기열 / 선분석 중 / 선분석 완료 | 아니오 |
| ANALYZING / FIXING / VERIFYING / PUSHING | 작업 중(재시작하면 FAILED) | 아니오 |
| DESIGN_WAIT / REVIEW_WAIT | 사용자 확인 대기 | 아니오 |
| DONE / ABORTED / FAILED | 완료 / 중단 / 실패 | 예 |

리서치(`research_job`)·플랫폼 관리(`maintain_turn`) 상태는 NEW/RUNNING/DONE/FAILED/ABORTED로 변경 없다.

## 4. DDL

마이그레이션 도구: 없음 — `db/schema.sql`(빈 DB 첫 기동 때 실행, DROP 문 제외) + 매퍼 `ensureTable()` · 경로: `db/schema.sql`, `src/main/java/**/**Mapper.java`

### 4.1 `issue_session` (Phase 3 이후 목표, 바뀌는 컬럼만)

```sql
-- 삭제: project_id, wait_after_seq(Phase 2), work_id
-- 개명: issue_iid → issue_number, mr_url → pr_url
    project_path   TEXT    NOT NULL,   -- "owner/repo"
    issue_number   BIGINT  NOT NULL,
    pr_url         TEXT,
    base_branch    TEXT,               -- 저장소 기본 브랜치
    UNIQUE (project_path, issue_number)
```

그 외 컬럼과 다른 테이블의 정의는 `db/schema.sql` 현행 그대로다. `research_job.kind`·`projects`의 주석(GitLab, group/repo)은 Phase 3에서 문구만 고친다.

주의(T-047 확인): `research_job`은 `ensureTable()`에 `verify`·`verify_state`·`verify_md`·`kind`·`attachments` 5개 컬럼이 없고 `ensureColumns()`가 보충한다. 최종 스키마는 `db/schema.sql`(5개 포함)과 같다 — 기준은 `db/schema.sql`.

### 4.2 (3.0.0) SQLite DDL 초안 — 10개 테이블 전부

마이그레이션 도구: 없음 — `PRAGMA user_version` 기반 순차 단계 파일(§7.6) · 경로(②-a 이후): `schema/001_init.sql`(시험 원본 `spike/sqlite/src/main/resources/schema/001_init.sql`과 같은 내용). 이미 적용된 단계 파일은 고치지 않고 `002_*.sql`을 추가한다.

```sql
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

위 블록은 시험 원본 파일에서 첫 줄 주석(`-- SQLite schema draft (T-047)…`) 한 줄만 뺀 것이다. 인덱스는 현행과 같은 3개만 둔다(늘리지 않음 — 필요해지면 별도 제안).

## 5. 핵심 쿼리 패턴

변경 없음. 삭제되는 것: `ChatMessageMapper.selectSelfAfter`(자기방 답변 조회, 봇 접두어 제외 조건 포함).

## 6. 보관·정리 정책

| 데이터 | 보관 기간 | 방법 |
|---|---|---|
| `notification` | 최근 200건 | 현행(추가 때 정리) |
| 리서치 첨부 파일 | 스레드 종료 후 7일 | 현행(`research.attachment-keep-days`) |
| `issue_event`·`claude_usage` | 정리 없음(현행) | 서버 장기 운용 시 증가 — 필요해지면 별도 제안 |
| DB 백업 | 미정 | 서버 절차서(T-003)에 전용 DB만 대상으로 하는 수동 백업 명령(`pg_dump`)을 적는다 |

## 7. (3.0.0) SQLite 설계 (②-a)

[02 D-14](./02-architecture.md)의 「넘겨받을 설계」를 정한다. 근거·시험·실측은 [T-047 설계 보고서](./tasks/results/T-047-sqlite-설계안.md)(절 번호는 보고서의 것), 시험 코드는 `spike/sqlite/`(단위 시험 22개). 2.x(PostgreSQL)에는 적용하지 않는다.

### 7.1 타입 대응 — STRICT 테이블

| PostgreSQL | SQLite 선언 | 저장 형식 | Java |
|---|---|---|---|
| `BIGSERIAL PRIMARY KEY` | `INTEGER PRIMARY KEY AUTOINCREMENT` | 64비트 정수, id 재사용 없음 | `long` |
| `BIGINT`·`INT` | `INTEGER` | 64비트 정수 | `long`·`int` |
| `VARCHAR(n)`·`TEXT` | `TEXT` | UTF-8 | `String` |
| `BOOLEAN` | `INTEGER` + `CHECK (c IN (0, 1))` | 0/1 | `boolean`(널 허용 `routine.verify`는 `Boolean`) |
| `TIMESTAMPTZ` | `TEXT` | §7.2 형식 | `OffsetDateTime`(변환은 날짜 변환 클래스 한 곳) |

- 모든 테이블을 `STRICT`로 만든다 — 선언과 다른 값(정수 칸의 문자열, 불리언 칸의 `2`)을 거부해 PG의 타입 검사를 대신한다(시험 확인). SQLite 3.37 이상 필요(sqlite-jdbc 3.54.1.0 충족).
- **`VARCHAR(n)` 길이 제한은 옮기지 않는다**(PM 결정, 2026-12-07): `CHECK (length(c) <= n)`를 넣지 않고 입력 길이는 경계(API·서비스)에서 검증한다. 현행에서 길이 초과가 실제로 문제였던 곳은 `research_job.requester`(32자) 하나이고 앱이 값을 고정해 피한다.
- 외래 키는 현행처럼 없다(`foreign_keys=ON`은 켜 두기만).

### 7.2 날짜 저장 형식 — ISO-8601 UTC 문자열, 소수 3자리 (PM 결정, 2026-12-07)

형식 `2026-12-07T00:00:00.000Z`(항상 `Z`, 항상 밀리초 3자리). 고정 폭이라 문자열 순서 = 시간 순서다. epoch 밀리초 정수 대신 이 형식을 고른 이유는 DB 도구·구성 묶음·진단에서 그대로 읽히고 현행 `OffsetDateTime`과 가깝기 때문이다(보고서 §3 비교표).

규칙:
1. 저장은 UTC `Z`만. 오프셋(`+09:00`) 금지.
2. Java에서 문자열을 만들 때는 날짜 변환 클래스(시험 코드의 `Dates.format`)만 쓴다. `Instant.toString()`·`OffsetDateTime.toString()` 금지 — 0 밀리초를 생략(`…:00Z`)해 정렬이 깨진다(시험으로 증명).
3. SQL의 현재 시각·기본값은 `strftime('%Y-%m-%dT%H:%M:%fZ', 'now')` 한 가지(`now()` 대체).
4. 화면 표시는 Java에서 시간대(`Asia/Seoul` 등)로 변환한다. DB는 시간대를 모른다.
5. 「오늘(KST)」 같은 범위는 KST 자정을 UTC 순간으로 바꿔 `[from, to)`로 묻는다(KST 00:00 = 전날 15:00Z).
6. `RoutineService.isDue`는 지금처럼 값을 `OffsetDateTime`으로 읽어 Java에서 비교한다.

### 7.3 문장 대응

현행 매퍼 10개의 문장은 79개다(P-001과 같음). PG 전용 구문의 위치 전수는 보고서 §1.2.

| 규칙 | PostgreSQL | SQLite | 적용 위치 |
|---|---|---|---|
| 현재 시각 | `now()` | `strftime('%Y-%m-%dT%H:%M:%fZ', 'now')` | `now()`를 쓰는 문장 전부(기본값은 DDL `DEFAULT`) |
| upsert | `ON CONFLICT … DO UPDATE SET … = EXCLUDED.…` | 문법 그대로, `now()`만 교체 | `SettingMapper.upsert`·`McpServerMapper.upsert`·`AgentSkillMapper.upsert` |
| 충돌 무시 | `ON CONFLICT … DO NOTHING` | 그대로(영향 행 0 = 이미 있음) | `AgentSkillMapper.insertIfAbsent`·`IssueSessionMapper.insertIgnore` |
| 생성 키 | MyBatis `useGeneratedKeys` | **`INSERT … RETURNING id`** + `query(Long.class)`(충돌 무시는 `optional()` 비어 있음) | `IssueEventMapper.insert`·`IssueSessionMapper.insertIgnore`·`MaintainTurnMapper.insert`·`ResearchJobMapper.insert`·`RoutineMapper.insert` |
| 페이지 오프셋 | `OFFSET n LIMIT 1` | **`LIMIT 1 OFFSET n`**(순서 필수) | `NotificationMapper.prune` |
| 집계 | `bool_or(c IN (…))` | `MAX(c IN (…)) = 1` | `ResearchJobMapper.threadDoneAt` |
| IN 목록(동적 SQL 2곳) | `<script>` + `<foreach>` | `JdbcClient` 이름 붙은 목록 파라미터 `IN (:ids)` — 빈 목록은 호출 전에 거른다(가정, ②-a에서 시험) | `IssueEventMapper.listAfterLightIn`·`ResearchJobMapper.summaries` |
| 조건부 컬럼 보충·개명 | `ADD COLUMN IF NOT EXISTS`, `DO $$ … $$` | **삭제** — 새 DB는 최종 컬럼으로 시작, 이후 변경은 §7.6 단계 파일 | `IssueSessionMapper.ensureColumns`·`ResearchJobMapper.ensureColumns`·`IssueEventMapper.renameLegacyKind` |
| 버전 조회 | `SHOW server_version` | `select sqlite_version()` | `Doctor` |
| 날짜 파라미터·반환 | `OffsetDateTime` 바인딩 | §7.2 형식 문자열로 바인딩, 읽을 때 파싱 | `ClaudeUsageMapper.since`·`threadDoneAt`·엔티티 날짜 필드 전부 |

`::` 형변환·`ILIKE`·`interval`·`date_trunc`·배열·`JSONB`는 현행에 없다. 컬럼 이름 `at`·`key`·`value`·`level`·`type`·`name`은 따옴표 없이 쓸 수 있다(시험 확인).

- 문자열 `ORDER BY`(스킬·MCP 서버 이름 등)는 SQLite 기본 `BINARY` 콜레이션(바이트 순 — 대문자가 소문자보다 앞)이다. PG의 로캘 콜레이션과 순서가 다를 수 있으나 화면 목록 순서만 바뀌므로 그대로 둔다(PM, 2026-12-07 T-049 검수 — java-reviewer L-3).

### 7.4 동시성 설정

| 설정 | 값 | 범위 | sqlite-jdbc에서 |
|---|---|---|---|
| `journal_mode` | `WAL` | 파일에 한 번(영속) | `SQLiteConfig.setJournalMode(WAL)` |
| `synchronous` | **`NORMAL`**(2026-12-07 사용자 결정 — OI-73) | 커넥션마다 | `SQLiteConfig.setSynchronous(NORMAL)` |
| `busy_timeout` | `5000` ms | 커넥션마다 | `SQLiteConfig.setBusyTimeout(5000)` |
| `foreign_keys` | `ON` | 커넥션마다 | `SQLiteConfig.enforceForeignKeys(true)` |
| 트랜잭션 시작 | `BEGIN IMMEDIATE` | writer 커넥션 | `SQLiteConfig.setTransactionMode(IMMEDIATE)` |
| 읽기 풀 | 읽기 전용 열기 | reader 커넥션 | `SQLiteConfig.setReadOnly(true)`와 Hikari `setReadOnly(true)`를 **둘 다**(다르면 `Cannot change read-only flag`) |
| 체크포인트 | 자동(기본 1000쪽) + 종료 때 `PRAGMA wal_checkpoint(TRUNCATE)` | 파일 | `journal_size_limit` 64 MiB는 가정(측정 안 함 — ②-a 측정) |

- 커넥션마다 거는 PRAGMA는 `SQLiteDataSource`에 `SQLiteConfig`를 넣어 매 커넥션에 적용한다(Hikari `connectionInitSql` 불필요).
- 읽기 전용 커넥션은 WAL 파일이 있어야 열리므로 **writer 풀을 먼저** 연다.
- `synchronous=NORMAL`은 WAL에서 앱 충돌에는 안전하고, OS 충돌·정전 때 마지막 몇 커밋을 잃을 수 있다(파일은 깨지지 않는다). FULL은 실측에서 Windows 약 2.6배, Linux 컨테이너 약 5~6배 느렸다. **NORMAL로 확정**(2026-12-07 사용자 결정, OI-73) — 잃을 수 있는 것은 재입력·재생성 가능한 구성 마지막 변경이나 이력 몇 줄이다.

### 7.5 쓰기 직렬화 — 단일 writer 커넥션 + 읽기 전용 풀 (OI-67)

비교한 세 방식(① 단일 writer 커넥션 + 읽기 풀 ② 앱 잠금 ③ 풀 크기 1)은 모두 Windows·Linux 실측에서 4,000/4,000행·`busy=0`이고 처리량도 같았다(병목은 SQLite 쓰기 잠금 하나). **①로 정한다**(PM, 2026-12-07): BUSY 0이 호출 지점의 규율이 아니라 구조로 보장되고(②는 잠금을 한 곳만 빠뜨려도 평소엔 드러나지 않는다), 읽기가 쓰기에 막히지 않으며(③은 화면 폴링이 쓰기 뒤에 줄 선다, 중첩 호출 교착 위험), 잘못 쓰면 읽기 풀이 `readonly` 오류로 즉시 실패한다.

②-a 구현 규칙:
1. DataSource 둘: `writer`(Hikari 풀 1, WAL·`synchronous`·`busy_timeout=5000`·`foreign_keys`·`transaction_mode=IMMEDIATE`)와 `reader`(Hikari 풀 4, 읽기 전용). writer를 먼저 연다.
2. 모든 저장소는 `JdbcClient` 두 개를 받는다. `INSERT`·`UPDATE`·`DELETE`·`INSERT … RETURNING`은 writer, `SELECT`는 reader. **쓰기 직후 같은 흐름에서 그 값을 읽는 곳은 writer로 읽는다**(예: `IssueSessionMapper.claimState` 직후 조회).
3. 여러 문장을 묶어 써야 하면 writer 한 커넥션의 짧은 트랜잭션으로. 트랜잭션 안에서 외부 호출(LLM·git·HTTP)을 하지 않는다 — 모든 쓰기가 선다. (현행 앱에는 `@Transactional`이 없고 쓰기는 모두 단일 문장 자동 커밋이다.)
4. writer 풀은 종료 훅(`issue_session` 정리) 뒤에 닫고, 닫기 전에 `wal_checkpoint(TRUNCATE)`.
5. Hikari `connectionTimeout`은 쓰기 대기열을 견딜 값으로 두고(시험 120 s), 쓰기 한 건은 짧게(큰 `detail` 본문도 한 문장).
6. **`SQLITE_BUSY`는 재시도하지 않고 예외로 올린다**(PM 결정, 2026-12-07). 직렬화가 맞으면 나지 않아야 하므로, 나면 숨기지 않고 오류 로그로 드러나게 한다. 호출부가 `catch`로 삼켜 행을 조용히 버리지 않게 한다.

OI-67의 「3,998/4,000행 — 2행 유실」: T-045 시험 코드(`Checks.insertRows`)가 직렬화 없는 경로에서 insert 예외를 `busy` 카운터만 올리고 **재시도 없이 넘긴** 결과다(코드상 사실). `busy_timeout`이 있는데도 BUSY가 난 원인은 「읽기 스냅샷에서 쓰기로 승격하는 경우 SQLite가 busy 핸들러를 부르지 않는다」로 추정한다(T-047 기준선이 이 경로로 대량 유실을 재현). 규칙 1·2·6이 이 경로를 막는다.

### 7.6 스키마 생성·변경 — `PRAGMA user_version` 순차 단계 파일

- `schema/00N_*.sql`을 번호 순서로, 단계마다 한 트랜잭션으로 적용하고 끝에 `PRAGMA user_version = N`. SQLite는 DDL도 트랜잭션이라 중간 실패 시 되돌려진다. `CREATE … IF NOT EXISTS`로 한 번 더 멱등(시험 확인). 적용한 파일은 고치지 않고 새 번호를 추가한다. Flyway는 쓰지 않는다.
- 적용 시점: writer 풀이 열린 직후, 서비스가 DB를 쓰기 전, 한 곳에서만.
- **파일의 `user_version`이 이 jar가 아는 마지막 단계 번호보다 크면 기동을 멈춘다**(새 판이 만든 DB를 옛 jar로 여는 경우 — 모르는 칸·STRICT 제약 때문에 쓰기가 하나씩 실패하며 기록이 사라진다). 오류 메시지에 파일의 번호·jar의 번호와 「새 판으로 실행하거나 백업에서 되돌리세요」를 쓴다(PM, 2026-12-07 T-049 검수 — java-reviewer M-2).
- 단계 파일에는 **줄 단위 주석(`--`로 시작하는 줄)만** 쓴다. 문장 뒤 줄 끝 주석은 쓰지 않는다(적용기가 `;`로 문장을 나눈다 — java-reviewer L-4).
- 없어지는 것: 매퍼의 `ensureTable`·`ensureIndex`·`ensureColumns`·`renameLegacyKind`(약 15곳), `db/schema.sql`과 `Bootstrap`의 schema.sql 실행·DROP 제거 코드, `EmbeddedDb`(zonky 내장 PostgreSQL, `pgdata-embedded/`·`pg-bin/`, 포트 54329)와 종료 훅의 DB 내리기, `Doctor`의 PG 점검 문구. `Bootstrap`에는 `.env` 틀과 DB 파일 위치 결정만 남는다. 새 DB는 옛 PG 스키마를 이어받지 않는다(D-5 A).

### 7.7 테이블 분류(이관 — D-5 A 「구성만」)

| 테이블 / `bot_setting` 키 | 분류 |
|---|---|
| `agent_skill`·`mcp_server`(비밀 헤더는 `${ENV}`만 — 현행 검증) | ① 구성 묶음이 옮김(FR-707) |
| `routine`(설정 컬럼만, `last_run_at`·`last_job_id`·시각 컬럼은 새 DB에서 초기화 — import 시각이 수정 시각이 되어 지난 예약이 바로 돌지 않는다) | ① |
| `bot_setting.projects`, `agent_design_model`·`agent_design_effort`·`agent_dev_model`·`agent_dev_effort`·`agent_verify_model`·`agent_verify_effort`, `agent_subagents`·`agent_teams` | ① |
| `bot_setting.messenger_notify_off` | ① — **구성 묶음에 넣는다**(2026-12-07 사용자 결정, OI-74). 지금 2.x 묶음에는 없으므로 export/import 양쪽에 추가(FR-707) |
| `bot_setting.messenger_cursor.<provider>`·`usage_plan_snapshot`·`usage_window_capacity`·`skills_seeded`·`issue_event_kind_renamed`(폐기)·`gitlab_projects`(옛 키) | ③ 옮기지 않음 |
| `issue_session`·`issue_event`·`research_job`(첨부 파일 포함)·`maintain_turn`·`claude_usage`·`notification` | ③ 이력 — 옮기지 않음 |

연동 자격증명은 DB에 없다(`.env` → 연동 설정 파일, FR-709·D-15). 구현체 선택도 `.env`라 분류 대상이 아니다.

### 7.8 ②-a에서 잴 것(완료 조건 후보)

- 저장소 계층 실제 코드로 동시 쓰기 시험: ① 8스레드 × 500행 `issue_event` insert + 읽기 2스레드 목록 조회 ② `bot_setting` upsert·`notification`·`claude_usage` 쓰기를 섞은 8스레드 ③ 읽기 풀로 쓰면 `readonly`로 실패. 통과 기준: 모든 쓰기 성공(행 수 기대=실제), `busy=0`, 기타 예외 0, `synchronous` NORMAL·FULL 둘 다, 3회 반복. Windows와 Linux(podman 컨테이너, T-045 방식) 양쪽.
- 참고 측정(완료 조건 아님, PM 결정 2026-12-07): 쓰기 부하 중 읽기 지연 p99, 큰 `detail` 쓰기, WAL 크기. 읽기 지연 p99는 **잠정 기준 100 ms**로 기록만 하고, 넘으면 OI로 올린다.
- `spike/sqlite`의 측정 진입점은 ②-a 이후에도 기준선으로 남긴다.

---

## 변경 이력

| 일자 | 버전 | 내용 |
|---|---|---|
| 2026-11-24 | 0.1 | 최초 작성 |
| 2026-11-24 | 0.2 | 서버 DB를 공유 PostgreSQL의 전용 DB로 변경(§2), `mcp_server` 유지 명시 |
| 2026-11-24 | 0.3 | T-006 반영: 수신 커서 키를 구현체별 `messenger_cursor.<provider>`로 정정(§2). 기존 설치의 `issue_session.wait_after_seq` 컬럼은 정의에서만 빠지고 DROP하지 않는다(nullable·미사용, 서버는 Phase 2 종료 때 빈 DB로 다시 시작) |
| 2026-12-07 | 0.4 | T-047 검수 반영: §4.2 (3.0.0) SQLite DDL 초안(10개 테이블, STRICT), §7 SQLite 설계(타입 대응·날짜 형식 ISO UTC 3자리·문장 대응·동시성 설정·쓰기 직렬화 단일 writer + 읽기 전용 풀·`user_version` 단계 파일·테이블 분류·②-a 측정). `research_job`의 `ensureTable()`/`db/schema.sql` 컬럼 차이 주의(§4.1). `synchronous=NORMAL`은 가정(OI-73), `messenger_notify_off` 묶음 포함은 OI-74 |
| 2026-12-07 | 0.5 | 사용자 결정 반영: §7.4 `synchronous=NORMAL` 확정(OI-73), §7.7 `bot_setting.messenger_notify_off`를 ① 구성 묶음으로(OI-74, FR-707) |
| 2026-12-07 | 0.6 | T-049 검수(1차 반려) 반영: §7.3 문자열 정렬 `BINARY` 콜레이션 수용, §7.6 `user_version`이 jar보다 크면 기동 중지·단계 파일 줄 끝 주석 금지. §4.2 인덱스는 4개(DDL 그대로 — 07 TC-043 ① 정정) |
