# T-049. DB 계층 교체 — MyBatis·PostgreSQL → `JdbcClient` + SQLite (②-a, Boot 3.3.5 유지)

```
id: T-049
담당: backend-dev (backend-dev)
상태: 완료
depends: [T-048]
병렬: 불가            # 저장소 계층 전체·Bootstrap·build.gradle을 바꾼다. 다른 진행 작업이 없을 때 단독으로
충돌: [T-048]         # BundleController·SettingService·build.gradle
관련 제안: P-001
Redmine 일감: 없음
Figma 반영: 아니오
유형: 구현
QA 확인: 예           # 모든 저장·조회 경로가 바뀐다. 회귀는 @core 전체 + TC-041 ⑦ (TC-042·TC-043은 단위·통합)
DB 접속: 없음         # SQLite 파일(로컬). 외부 DB 접속 없음
대상: -
대상 저장소: -
클러스터 접속: 없음
수집 자료: -
작성: 2026-12-07
```

## 목적
데이터를 SQLite 파일 하나에 두고 DB 접근을 `JdbcClient`로 바꾼다. MyBatis·PostgreSQL 드라이버·내장 PostgreSQL(zonky)을 걷어 내고, 03 §7의 설계(단일 writer + 읽기 전용 풀, ISO UTC 날짜, `user_version` 단계 파일)를 그대로 구현한다. Spring Boot는 3.3.5 그대로다(올림은 ②-b).

## 근거
이 위치만 읽으면 착수할 수 있어야 한다.
- 설계(기준): [03 §4.2](../03-data-model.md) SQLite DDL 10개 테이블, [03 §7.1~§7.8](../03-data-model.md)(타입 대응·날짜 형식·문장 대응 표·동시성 설정·쓰기 직렬화 규칙 1~6·단계 파일·테이블 분류·잴 것). 문서와 코드가 다르면 임의로 맞추지 말고 보고
- 시험 원본: `spike/sqlite/`(`Dates`·`SqliteDb`·`Schema`·`Workload`·`schema/001_init.sql`, 시험 22개), [T-047 설계 보고서](./results/T-047-sqlite-설계안.md) §1.2(PG 전용 구문 위치 전수)·§8.4(완료 조건용 실측 계획)·§10·§11
- 결정: `OI-73` `synchronous=NORMAL`(사용자 결정), `OI-67`(Windows 동시 쓰기 — 직렬화 필수), `OI-74`(묶음 — T-048에서 2.x로 먼저 반영됨, 여기서는 SQLite 위 회귀), [02 D-14](../02-architecture.md), [P-001 §1.2 ②·§1.3·§3.4 순서 3·§3.7](../proposals/P-001-linux-오픈소스-배포.md)(D-4 `JdbcClient`, D-5 A 「구성만」 — 옛 PG 데이터는 옮기지 않는다)
- 가정: `OI-75`(DB 파일 위치·이름 — 이번에는 `DB_PATH`, 기본 실행 디렉터리의 `forgestead.db`), `OI-76`(`deploy/`의 PostgreSQL 경로는 이번에 손대지 않음)
- 요구사항: `FR-701`(SQLite 파일 하나, `JdbcClient`), `FR-707`(구성 묶음)
- 시험: `TC-042`(동시 쓰기), `TC-043`(스키마·날짜·문장 대응), 회귀 `TC-041`·`@core`([07 §4·§8](../07-test-plan.md))
- 규약: [04 §5](../04-project-structure.md)(DB 교체 중간 확인은 `3.0.0-alpha.N`), [04 §8](../04-project-structure.md)(격리 기동), CLAUDE.md 「함정」의 빈 생성자 두 개 → `@Autowired`·기동 확인 필수

## 관련 코드 경로
- 교체: 매퍼 10개 `src/main/java/io/github/forgestead/**/{Setting,IssueEvent,IssueSession,ClaudeUsage,MaintainTurn,McpServer,Notification,ResearchJob,Routine,AgentSkill}Mapper.java` → `JdbcClient` 저장소(이름은 구현 결정, 03 §7.3의 문장별 규칙)
- 신규: DB 구성(DataSource writer·reader, `JdbcClient` 둘), 날짜 변환 클래스(`spike/sqlite` `Dates` 출발), 스키마 적용(`Schema` 출발), `src/main/resources/schema/001_init.sql`(03 §4.2와 같은 내용 — 시험 원본에서 첫 줄 주석만 뺀 것)
- 삭제: `boot/EmbeddedDb.java`, `src/main/resources/db/schema.sql`, 매퍼의 `ensureTable`·`ensureIndex`·`ensureColumns`·`renameLegacyKind`
- 수정: `boot/Bootstrap.java`(`.env` 틀 + DB 파일 위치만), 종료 훅(DB 내리기 → writer `wal_checkpoint(TRUNCATE)` 뒤 닫기), `ops/Doctor.java`(DB 항목 `sqlite_version()`·파일 위치), `build.gradle`(의존성·version), `src/main/resources/application.yml`, `.env.example`, `src/main/resources/dist/env.template`, README의 DB 설명, `e2e/scripts/start-app.sh`(DB 초기화 줄만 — 범위 7)
- 참고: `RoutineService.isDue`, `UsageService`, `NotificationService`, `IssueAgentService`(쓰기 직후 읽기 지점), `admin/BundleController`

## 범위
1. **의존성**: `mybatis-spring-boot-starter`·`org.postgresql:postgresql`·zonky(`embedded-postgres`·바이너리 BOM·플랫폼 바이너리) 제거. `spring-boot-starter-jdbc`(Hikari 포함)와 `org.xerial:sqlite-jdbc` **3.54.1.0**(시험과 같은 판) 추가. P-001 표의 정리 대상인 `build.gradle`의 zonky 관련 주석도 같이 지운다.
2. **DB 구성**(03 §7.4·§7.5 규칙 1~6 그대로):
   - `SQLiteDataSource` + `SQLiteConfig`를 감싼 Hikari 풀 둘 — `writer`(풀 1: WAL·`synchronous=NORMAL`·`busy_timeout=5000`·`foreign_keys=ON`·`transaction_mode=IMMEDIATE`)와 `reader`(풀 4: 읽기 전용 — `SQLiteConfig.setReadOnly(true)`와 Hikari `setReadOnly(true)` 둘 다). **writer를 먼저** 연다. `synchronous`는 설정으로 바꿀 수 있게 하되 기본 `NORMAL`(시험이 FULL도 돈다).
   - 저장소는 `JdbcClient` 두 개를 받는다: `INSERT`·`UPDATE`·`DELETE`·`INSERT … RETURNING`은 writer, `SELECT`는 reader, **쓰기 직후 같은 흐름에서 그 값을 읽는 곳은 writer로 읽는다**(예: `IssueSessionMapper.claimState` 뒤 조회 — 찾은 곳을 설명서에 표로).
   - `SQLITE_BUSY`는 재시도하지 않고 예외로 올린다. 호출부가 저장 예외를 `catch`로 삼켜 행을 버리는 곳이 있으면 오류 로그로 드러나게 바꾸고 설명서에 적는다.
   - Hikari `connectionTimeout`은 쓰기 대기열을 견딜 값(시험 120 s 참고). 트랜잭션 안에서 외부 호출(LLM·git·HTTP) 금지.
3. **스키마**: `schema/00N_*.sql`을 번호 순서로 단계마다 한 트랜잭션, 끝에 `PRAGMA user_version = N`(03 §7.6). 적용은 writer 풀이 열린 직후 한 곳에서만, 서비스가 DB를 쓰기 전. `001_init.sql` 하나로 시작(10개 테이블·인덱스 4개 — 03 §4.2, 1차 검수 때 3 → 4 정정).
4. **문장 이관**(03 §7.3 표 전부): 79개 문장을 `JdbcClient`로. `now()` → `strftime('%Y-%m-%dT%H:%M:%fZ','now')`, `useGeneratedKeys` → `INSERT … RETURNING id`(충돌 무시는 빈 결과), `OFFSET n LIMIT 1` → `LIMIT 1 OFFSET n`, `bool_or` → `MAX(…) = 1`, 동적 `IN` 2곳은 이름 붙은 목록 파라미터(빈 목록은 호출 전에 거른다 — 가정이었으니 시험으로 확인), `SHOW server_version` → `sqlite_version()`. 불리언은 0/1, 날짜는 **날짜 변환 클래스만**(03 §7.2 규칙 1~6 — `Instant.toString()`·`OffsetDateTime.toString()`으로 저장 문자열을 만들지 않는다). 엔티티 필드 타입(`OffsetDateTime` 등)과 서비스 계층 동작은 바꾸지 않는다.
5. **Bootstrap·종료**: `EmbeddedDb`와 schema.sql 실행·DROP 제거 코드 삭제. DB 파일 위치는 `.env`/환경변수 `DB_PATH`(없으면 실행 디렉터리의 `forgestead.db` — **가정, OI-75**, 최종 위치·이름은 ④ 패키징). 상위 디렉터리가 없으면 만든다. `DB_URL`·`DB_USERNAME`·`DB_PASSWORD`·`DB_EMBEDDED_PORT`가 설정돼 있으면 **무시하고 WARN 한 줄**(값은 쓰지 않는다)과 설치 점검 WARN(「3.0.0은 PostgreSQL을 쓰지 않습니다 — 구성 묶음으로 옮기세요」 취지). 정상 종료 때 writer에서 `PRAGMA wal_checkpoint(TRUNCATE)` 뒤 풀을 닫는다(이슈 세션 정리 훅보다 뒤). `ChildEnv.SECRET_KEYS`에 `DB_PATH`를 넣을지는 판단해 설명서에 적는다(비밀값 아님).
6. **설정·문서 파일**: `application.yml`·`.env.example`·`env.template`에서 PG 설정을 빼고 `DB_PATH`를 주석으로(기본값 있는 키는 주석 — CLAUDE.md 규칙). README의 DB·내장 DB 설명을 SQLite로. 새 필수 자리표시자(`${X}`)를 만들지 않는다.
7. **`e2e/scripts/start-app.sh`**: DB 초기화 줄만 바꾼다 — `rm -rf "$HOME_DIR/pgdata-embedded"` → 격리 디렉터리의 DB 파일과 `-wal`·`-shm` 삭제, `unset DB_URL` 옆에 `unset DB_PATH`(격리 디렉터리의 기본 파일을 쓰게). 그 밖의 e2e(시드 `IssueSessions.java` 등)는 **T-050(qa)**이 옮긴다 — 건드리지 않는다.
8. **시험**:
   - 기존 매퍼 관련 단위 시험을 저장소 시험으로 옮긴다(임시 디렉터리의 실제 SQLite 파일, Spring 컨텍스트 없이). 문장별 왕복(넣기 → 읽기 → 고치기 → 읽기)을 테이블마다.
   - **TC-042 `SqliteWriteSerializationTest`**(저장소 계층 실제 코드, T-047 §8.4): ① 8스레드 × 500행 `issue_event` insert + 읽기 2스레드 `listAfterLight` 폴링 ② `bot_setting` upsert·`notification` insert·`claude_usage` insert를 섞은 쓰기 8스레드 ③ reader로 쓰기 → `readonly` 실패. `synchronous` NORMAL·FULL 각각, **3회 반복**. 행 수 기대=실제, `busy=0`, 기타 예외 0. 참고 측정(통과 기준 아님): 쓰기 부하 중 읽기 지연 p99(잠정 100 ms — 넘으면 설명서에 적는다, PM이 OI로), 1 MB `detail` 한 건 쓰기 시간, 끝난 뒤 WAL 크기.
   - **TC-043**(단위): ① `Schema` 빈 DB 적용 → `user_version=1`·테이블 10개·인덱스 4개 ② 두 번 적용해도 오류·변화 없음 ③ 날짜 저장 문자열이 `YYYY-MM-DDTHH:MM:SS.sssZ` 고정 폭(0 밀리초 포함), 정렬 = 시간 순 ④ KST 「오늘」 범위 `[from, to)` 경계 ⑤ STRICT가 잘못된 타입(정수 칸 문자열, 불리언 칸 2)을 거부 ⑥ `INSERT … RETURNING id` 값 = 읽은 id, 충돌 무시는 빈 결과 ⑦ 빈 `IN` 목록을 거른다 ⑧ `NotificationMapper.prune` 대응 문장이 최근 200건만 남김 ⑨ `RoutineService.isDue`·`UsageService` 기존 시험이 SQLite 날짜로 같은 결과.
   - Linux: 같은 `SqliteWriteSerializationTest`를 podman 컨테이너(T-045·T-047 방식 — `spike/native/scripts/lib-linux.sh`와 같은 이미지)에서 Gradle로 실행. 실행용 스크립트가 필요하면 `tools/sqlite-linux-test.sh`로 둔다(값·경로를 박지 않는다).
9. **버전** `build.gradle` → **`3.0.0-alpha.1`**(04 §5 — DB 비호환 변경, 3.0.0 전 중간 확인판).
10. 설명서에 **CLAUDE.md에서 바꿀 줄 목록**(「기동 준비」의 내장 DB·schema.sql, 「코드 작업 규칙」의 `ensureTable()`·`db/schema.sql`, MyBatis `<script>` 함정 등 — 줄과 바꿀 취지)을 적는다. CLAUDE.md는 고치지 않는다(메인 세션).

## 범위 밖
- Spring Boot 올림(②-b), native·jlink 빌드, 패키징·XDG 경로·이름(OI-63·OI-75 최종 결정)
- `deploy/`(systemd unit·`resolve-db.sh`·`server-smoke.sh`·`start-server-check.sh`의 PostgreSQL 경로 — OI-76, ④에서), 서버 반영
- 옛 PostgreSQL 데이터 옮기기(D-5 A — 구성 묶음만), 연동 설정 파일(FR-708·FR-709)
- 인덱스 추가·DDL 변경(03 §4.2와 다르게 하려면 멈추고 보고), 서비스 계층 리팩터링
- `e2e/`의 범위 7 밖 파일(T-050), `spike/`, CLAUDE.md, `docs/`(설명서·이 지시서의 검증 증거·상태 제외), 커밋·푸시

## 완료 조건
측정 가능하게 쓴다. PM 검수 기준이다.
- [ ] `build.gradle`에 `mybatis`·`postgresql`·`zonky` 일치 0, `sqlite-jdbc:3.54.1.0`·`spring-boot-starter-jdbc` 있음, version `3.0.0-alpha.1`
- [ ] `src/main`에서 `org.apache.ibatis`·`EmbeddedDb`·`ensureTable`·`ensureColumns`·SQL `now()`(Java `.now()` 제외) 일치 0, `db/schema.sql` 없음. DB에 넣는 날짜 문자열은 모두 날짜 변환 클래스를 거친다(설명서에 바인딩 지점 표 — 묶음의 `exportedAt`처럼 DB에 넣지 않는 값은 제외)
- [ ] `src/main/resources/schema/001_init.sql`이 시험 원본에서 첫 줄 주석만 뺀 것과 같다(`diff <(tail -n +2 spike/…/001_init.sql) src/main/resources/schema/001_init.sql` 출력 없음 — 원본 첫 줄이 주석 한 줄일 때)
- [ ] **TC-042 Windows**: NORMAL·FULL 각 3회, 3개 시나리오 모두 행 수 기대=실제·`busy=0`·기타 예외 0, ③ `readonly` 실패 확인. **행 손실 0**을 설명서 표(회차·sync·시나리오·기대·실제·busy·예외·시간)로
- [ ] **TC-042 Linux**(podman): 같은 표. podman을 쓸 수 없으면 SKIP 사유를 쓰고 `보류` 표시 — PM이 판단
- [ ] TC-043 ①~⑨ 통과, 기존 시험 전부 통과 — `./gradlew.bat clean test bootJar` 실패 0, 산출물 `build/libs/forgestead.jar`
- [ ] 8778 격리 기동(빈 DB) → `/api/system/status` 200·version `3.0.0-alpha.1`, 격리 디렉터리에 `forgestead.db` 생성, `GET /api/system/doctor`의 DB 항목이 SQLite 버전을 보임. **정지 → 다시 기동**해도 200이고 앞에서 만든 데이터(예: 묶음 가져오기로 넣은 스킬 1개)가 남아 있다
- [ ] 8778에서 구성 묶음 왕복: `GET /api/bundle/export` → 스킬 1개·`messengerNotifyOff` 1개 이상이 든 묶음 `POST /api/bundle/import`(Origin 헤더 포함) → 다시 export에 반영
- [ ] `.env`에 `DB_URL`이 있어도 기동하고 WARN 한 줄만 남는다(값이 로그에 없다)
- [ ] 변경 파일이 `파일 지도`와 맞고 범위 밖(`deploy/`·`spike/`·CLAUDE.md·`e2e/` 범위 7 밖) 변경이 없다
- [ ] 명세(03 §4.2·§7)와 실제가 다른 곳은 설명서 `제안`에 적었다(맞춘 쪽과 이유)
- [ ] 변경 설명서(`docs/tasks/results/T-049-db-계층-교체-sqlite.md`)에 그림(① 구성도: 서비스 → 저장소 → writer/reader `JdbcClient` → SQLite 파일 ② 기동 순서: `Bootstrap` → writer 열기 → 스키마 적용 → reader 열기 → 서비스, 종료 순서)·설명, 문장 79개 대응 표(매퍼·문장·writer/reader·규칙), 쓰기 직후 읽기 지점 표, TC-042 결과 표(Windows·Linux), 참고 측정, CLAUDE.md 바꿀 줄 목록이 있다

## 재작업 (1차 반려, 2026-12-07 — java-reviewer Block 반영)
PM 검수 기준: 아래 R1~R6 전부 + 위 완료 조건 유지. 기존 결과(문장 이관·TC-042·격리 기동)는 그대로 두고 이 항목만 고친다. 검토 에이전트는 다시 부르지 않는다(PM 검수로 확인).
- [ ] **R1 (H-1) DB 파일 커밋 방지**: `.gitignore`에 `*.db`·`*.db-wal`·`*.db-shm`을 추가한다(이번 재작업에서만 `.gitignore`를 범위에 넣는다). `git check-ignore`로 `forgestead.db`·`forgestead.db-wal`·`forgestead.db-shm`·`e2e/test-results/qa-home/forgestead.db`가 모두 무시되고, `git ls-files '*.db'`가 0줄.
- [ ] **R2 (M-1) 저장 실패 삼킴 제거**(03 §7.5 규칙 6): `UsageService.record`의 `log.debug` → `log.error`(예외 객체 포함, 흐름은 막지 않음). `IssueEventBus`의 `issue_event` 기록 실패 `log.warn`도 `log.error`로(설명서 제안 → PM 결정). `src/main`에서 저장소 호출을 감싼 `catch`가 debug·trace·빈 블록으로 삼키는 곳을 전수 찾아 같은 규칙으로 바꾸고, 설명서에 표(파일:줄·전·후)로. 시험: 저장소가 예외를 던져도 `record`가 예외를 올리지 않음.
- [ ] **R3 (M-2) 옛 jar로 새 DB 열기 차단**(03 §7.6 0.6 추가 규칙): 파일의 `user_version`이 아는 마지막 단계보다 크면 `Schema` 적용이 예외로 기동을 멈춘다. 메시지에 파일 번호·jar 번호·「새 판으로 실행하거나 백업에서 되돌리세요」. 시험: `user_version=99`인 DB → 예외, 테이블·`user_version` 변화 없음.
- [ ] **R4 (M-3) 종료 순서**(03 §7.5 규칙 4): ① 이슈·질의(Research)·플랫폼 관리(Maintain) 워커 풀을 `@PreDestroy`에서 `shutdown` + 상한 있는 `awaitTermination`(상수, 10 s 이하 — 넘으면 `shutdownNow` 후 WARN) ② 그 뒤에 writer 체크포인트(워커 빈이 DB 빈보다 먼저 내려가는 근거 — 의존 관계·`@DependsOn` 등 — 를 설명서에) ③ 체크포인트용 커넥션 얻기는 Hikari `connectionTimeout`(120 s)을 쓰지 말고 짧은 상한(상수, 10 s 이하)으로, 실패하면 WARN 한 줄 뒤 풀을 닫는다. 그림 2(종료 순서)를 고친다.
- [ ] **R5 (L-8) 빠진 시험**: ⓐ `Rows` NULL 칸 → 엔티티 필드 null(날짜·정수·불리언 각각) ⓑ `Dates` 왕복(UTC 아닌 offset의 `OffsetDateTime` → 저장 문자열 → 읽기 = 같은 순간, 0 밀리초 포함) ⓒ 체크포인트 — 쓰기 뒤 `close()` → `-wal` 크기 0 또는 없음, writer가 다른 스레드에 잡혀 있어도 `close()`가 R4 상한 + 여유 안에 끝남 ⓓ writer로 커밋한 값을 reader가 바로 읽음 ⓔ R3 `user_version` 초과 ⓕ `src/main/resources/schema/*.sql`에 줄 끝 주석(문장 뒤 `--`)이 없음(03 §7.6 0.6 추가 규칙 — L-4).
- [ ] **R6 문서·검증**: 설명서 `## 제안`의 인덱스·`now()` 항목은 PM이 정정했으므로(지시서·07 TC-043 ① 4개, 검증 명령 정규식) 「반영됨」으로 표시, `## 재작업` 절(R1~R5 결과·바뀐 파일)을 덧붙이고 `파일 지도`를 갱신. 위 `검증 명령` 전부 + 아래 재작업 명령을 다시 실행해 `## 검증`에 출력 끝부분.

수용하고 고치지 않는 지적(설명서에 그대로 두면 된다): L-1 `findFresh`/`find` 혼용(결과 같음), L-2 두 문장 비원자(MyBatis 때와 같음), L-3 `BINARY` 정렬(03 §7.3 0.6에 기록), L-5 `Rows` 캐시·모르는 타입, L-6 Doctor 쓰기 점검 없음, L-7 루트 `db/schema.sql`(OI-76 ④)·CLAUDE.md(메인 세션).

재작업 검증 명령(Git Bash, 저장소 루트):
```bash
git check-ignore forgestead.db forgestead.db-wal forgestead.db-shm e2e/test-results/qa-home/forgestead.db | wc -l   # 4
git ls-files '*.db' | wc -l                                                                                       # 0
grep -n 'log\.debug' src/main/java/io/github/forgestead/llm/UsageService.java | grep -c '기록 실패'                 # 0
./gradlew.bat clean test bootJar
./gradlew.bat test --tests "*SqliteWriteSerializationTest" --rerun-tasks
# 8778 격리 기동 → 정지 뒤 WAL 정리 확인
bash e2e/scripts/start-app.sh > e2e/test-results/t049-app.log 2>&1 &
for i in $(seq 1 90); do curl -s -o /dev/null --max-time 2 http://localhost:8778/api/system/status && break; sleep 2; done
bash e2e/scripts/stop-app.sh; echo "stop=$?"                                                                      # stop=0
ls -l e2e/test-results/qa-home/ | grep -E 'forgestead\.db-wal' || echo WAL-GONE-OR-EMPTY                            # -wal 없음 또는 크기 0
git status --porcelain
```

## 변경 설명서
개발 에이전트가 작성: [results/T-049-db-계층-교체-sqlite.md](./results/T-049-db-계층-교체-sqlite.md)

## 검증 명령
```bash
# 저장소 루트에서 (Git Bash). 8777은 건드리지 않는다
grep -n -iE 'mybatis|postgresql|zonky' build.gradle | wc -l          # 0
grep -n -E "sqlite-jdbc:3\.54\.1\.0|spring-boot-starter-jdbc|^version" build.gradle
grep -rn -E 'org\.apache\.ibatis|EmbeddedDb|ensureTable|ensureColumns' src/main | wc -l   # 0
grep -rn -E '(^|[^.A-Za-z_])now\(\)' src/main | grep -vE 'AlertService\.java:[0-9]+:.*(\+ now\(\)|String now\(\))' | wc -l   # 0 (SQL now() — Java의 .now()와 AlertService의 Java 메서드 now()는 제외, 1차 검수 때 정정)
ls src/main/resources/db/schema.sql 2>/dev/null | wc -l               # 0
diff <(tail -n +2 spike/sqlite/src/main/resources/schema/001_init.sql) src/main/resources/schema/001_init.sql && echo DDL-SAME
./gradlew.bat clean test bootJar
./gradlew.bat test --tests "*SqliteWriteSerializationTest" --rerun-tasks
ls build/libs/
# 격리 기동 (start-app.sh는 exec java라 백그라운드로)
bash e2e/scripts/start-app.sh > e2e/test-results/t049-app.log 2>&1 &
for i in $(seq 1 90); do curl -s -o /dev/null --max-time 2 http://localhost:8778/api/system/status && break; sleep 2; done
curl -s -o /dev/null -w '%{http_code}\n' http://localhost:8778/api/system/status
curl -s http://localhost:8778/api/system/status | grep -o '"version":"[^"]*"'
ls e2e/test-results/qa-home/ | grep -c '^forgestead.db$'                # 1
bash e2e/scripts/stop-app.sh
git status --porcelain
```
(재기동 데이터 유지·묶음 왕복·`DB_URL` WARN·Linux 시험은 설명서에 명령과 출력 끝부분을 남긴다.)

## 검증 증거
- 일시: 2026-12-07 (재작업 R1~R6 뒤)
- 명령: 검증 명령 전부 + 재작업 검증 명령(check-ignore·ls-files·grep·`./gradlew.bat clean test bootJar`·`--tests "*SqliteWriteSerializationTest" --rerun-tasks`·8778 격리 기동 → `stop-app.sh` → `-wal` 확인·`git status --porcelain`)
- 결과: check-ignore 4·ls-files 0·`log.debug '기록 실패'` 0, mybatis/postgresql/zonky 0, ibatis/EmbeddedDb/ensureTable 0, SQL now() 0, `DDL-SAME`. 시험 481개 실패 0, `forgestead.jar` 생성, TC-042 Windows 재실행 rc 0. 8778 status 200·3.0.0-alpha.1·`forgestead.db` 1·doctor `sqlite 3.54.1`, `stop=0`·`WAL-GONE-OR-EMPTY`. Linux podman 은 재실행하지 않음(1차 결과 유지). 8777 무접촉.
- 변경 설명서: [results/T-049-db-계층-교체-sqlite.md](./results/T-049-db-계층-교체-sqlite.md) (`## 재작업`)

## 이력
| 일자 | 상태 | 내용 |
|---|---|---|
| 2026-12-07 | 대기 | PM 작성(T-044 검수 뒤, 03 §4.2·§7 기준). ②-a. OI-73 NORMAL, OI-67 단일 writer + 읽기 전용 풀, BUSY 재시도 없음, 완료 조건에 Windows 행 손실 0(TC-042 NORMAL·FULL × 3회)과 Linux. OI-74 묶음 키는 T-048(2.7.6)이 먼저 넣고 여기서는 SQLite 위 왕복만. DB 파일 위치 가정 OI-75, `deploy/` 제외 OI-76. e2e 시드 전환은 T-050(qa). 3.0.0-alpha.1. QA 확인: 예(T-050 뒤). **리뷰: java-reviewer 1회**(쓰기 방향 분류·종료 순서·예외 삼킴) |
| 2026-12-07 | 반려 | 1차 검수(PM). PM 재실행: build.gradle 의존성·version 3.0.0-alpha.1 확인, ibatis/EmbeddedDb/ensureTable 0, `db/schema.sql`(resources) 없음, `DDL-SAME`, 인덱스 4개, `.gitignore`에 DB 파일 없음 확인(H-1 재현), `UsageService.record` debug 삼킴 확인(M-1 재현). 빌드·TC-042·8778 기동은 재작업 뒤 재실행. **반려 사유**: java-reviewer Block — H-1(DB 파일이 공개 원격에 커밋될 수 있음), M-1(03 §7.5 규칙 6 위반), M-2(옛 jar 롤백 시 기록 유실), M-3(종료 때 워커 대기 없음·체크포인트 120 s 대기). **재작업**: 위 `## 재작업` R1~R6. PM 정정(개발 에이전트 잘못 아님): 인덱스 3 → 4(03 §4.2 DDL 기준, 07 TC-043 ①·범위 3·8), `now()` 검증 정규식에서 AlertService Java 메서드 제외. 03 0.6(§7.3 BINARY 정렬, §7.6 `user_version` 초과 중지·줄 끝 주석 금지). CLAUDE.md 갱신은 설명서 「CLAUDE.md 에서 바꿀 줄」 목록대로 메인 세션 |
| 2026-12-07 | 보류 | 2차 검수(PM). 변조 없음(HEAD 대비 상태·검증 증거만 바뀜). PM 재실행 통과: check-ignore 4·ls-files `*.db` 0·UsageService debug '기록 실패' 0, mybatis/postgresql/zonky 0, `sqlite-jdbc:3.54.1.0`·`spring-boot-starter-jdbc`·`3.0.0-alpha.1`, ibatis/EmbeddedDb/ensureTable/ensureColumns 0, SQL `now()` 0, `db/schema.sql` 0, `DDL-SAME`. 코드 확인: R2 남은 `ignore`·debug catch는 날짜 파싱·GitHub·git 호출로 저장소 호출 아님(표 밖 `NotificationService.add` → error 수용), R3 `Schema.apply`가 단계 적용 전 초과 검사, R4 `WorkerShutdown`(8 s)·세 서비스 `@PreDestroy`·체크포인트 데몬 스레드 + 8 s 상한(판단 수용 — 단 세 서비스가 차례로 기다리면 최악 약 24 s + 8 s). **보류 사유(환경)**: `./gradlew.bat clean test bootJar` 재실행이 `:test` 도중 시스템 메모리 부족으로 강제 중단(compileJava·bootJar·compileTestJava는 성공). 시험 481개·TC-042 rerun·8778 기동/정지·WAL 확인은 PM이 아직 재실행하지 못함 — 메모리 여유가 있을 때 PM 재검수(같은 명령)로 판정. 코드 재작업은 요구하지 않는다 |
| 2026-12-07 | 검수 요청 | 3차 검수(PM, 보류 해제). PM 재실행(하나씩 포그라운드): `./gradlew.bat clean test bootJar` BUILD SUCCESSFUL(3m 58s) — 시험 481개 실패 0·오류 0, `build/libs/forgestead.jar`. `--tests "*SqliteWriteSerializationTest" --rerun-tasks` rc 0(19개 실패 0). 8778 격리 기동 status 200·`"version":"3.0.0-alpha.1"`·`forgestead.db` 1, `stop=0`, `WAL-GONE-OR-EMPTY`. 8777 무접촉. 코드 검수 통과 — QA 확인: 예이므로 판정 보류, **T-050(qa 유지) 완료 뒤 qa T-049 확인**을 거쳐 PM 판정 |
| 2026-12-07 | 완료 | qa 판정(PM). 지시서 변조 없음(HEAD 150aad2 대비 변경 없음). [qa 보고서](./results/T-049-db-계층-교체-sqlite-qa.md) **QA PASS** — TC-049-A(묶음 가져오기·화면 스킬·알림 끄기·내보내기·다시 가져오기 = TC-041 ⑦ SQLite 위) 통과, TC-049-B(DB를 지우지 않고 재기동 → 데이터 유지·3.0.0-alpha.1·설치 점검 sqlite 정상·정지 뒤 `-wal` 0) 통과. `report.json` 1/0/0·1/0/0이 표와 같음. `@core`는 같은 jar(17:03)로 직전 T-050 qa 결과 인용(12 통과/1 실패 TC-024 390px = 기존 결함 OI-58) — 그 뒤 앱 코드·jar 변경 없어 수용. qa가 확인하지 못한 것: `.env` `DB_URL` WARN(개발 증거·PM 2차 확인으로 수용), Linux podman TC-042(1차 개발 증거, 재작업은 종료 경로뿐이라 수용). qa 지적(설치 점검 카드 경로)은 04 §8 가림 규칙에 명시 — 결함 아님. 04 0.27·07 0.56 반영. 새 시험 `e2e/tasks/T-049.spec.ts`는 남긴다(묶음 제안 없음). **CLAUDE.md 줄 목록 보완(PM, 설명서 목록 + 아래)**: ① 「기동 준비」 두 가지 실행 방식의 `java -jar`(`DB_URL` 지정 또는 내장 DB) → `DB_PATH`(기본 실행 디렉터리 `forgestead.db`) ② 「기동 준비」 루틴 문장의 `research_job.requester 는 VARCHAR(32) 라` → SQLite `TEXT`라 길이 제한은 없어 이유 문구를 고친다(`"routine"` 고정 동작은 바꾸지 않았다) ③ 「함정」 경량화 2차 ①의 `DEBUG 는 MyBatis SQL·파라미터` → `JdbcClient` SQL(문장은 그대로 시끄러움) 또는 문장 삭제 ④ 「기동 준비」 정상 종료 문장에 「워커를 최대 8초 기다린 뒤(`WorkerShutdown`) 체크포인트」 — 작업 중 종료 시 FAILED 처리 규칙과 함께 ⑤ 「코드 작업 규칙」의 `MyBatis 어노테이션 매퍼` 대체 문구는 「`*Mapper` 이름의 `JdbcClient` 저장소(writer·reader)」 |
