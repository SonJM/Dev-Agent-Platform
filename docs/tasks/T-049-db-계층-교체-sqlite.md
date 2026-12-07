# T-049. DB 계층 교체 — MyBatis·PostgreSQL → `JdbcClient` + SQLite (②-a, Boot 3.3.5 유지)

```
id: T-049
담당: backend-dev (backend-dev)
상태: 대기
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
3. **스키마**: `schema/00N_*.sql`을 번호 순서로 단계마다 한 트랜잭션, 끝에 `PRAGMA user_version = N`(03 §7.6). 적용은 writer 풀이 열린 직후 한 곳에서만, 서비스가 DB를 쓰기 전. `001_init.sql` 하나로 시작(10개 테이블·인덱스 3개).
4. **문장 이관**(03 §7.3 표 전부): 79개 문장을 `JdbcClient`로. `now()` → `strftime('%Y-%m-%dT%H:%M:%fZ','now')`, `useGeneratedKeys` → `INSERT … RETURNING id`(충돌 무시는 빈 결과), `OFFSET n LIMIT 1` → `LIMIT 1 OFFSET n`, `bool_or` → `MAX(…) = 1`, 동적 `IN` 2곳은 이름 붙은 목록 파라미터(빈 목록은 호출 전에 거른다 — 가정이었으니 시험으로 확인), `SHOW server_version` → `sqlite_version()`. 불리언은 0/1, 날짜는 **날짜 변환 클래스만**(03 §7.2 규칙 1~6 — `Instant.toString()`·`OffsetDateTime.toString()`으로 저장 문자열을 만들지 않는다). 엔티티 필드 타입(`OffsetDateTime` 등)과 서비스 계층 동작은 바꾸지 않는다.
5. **Bootstrap·종료**: `EmbeddedDb`와 schema.sql 실행·DROP 제거 코드 삭제. DB 파일 위치는 `.env`/환경변수 `DB_PATH`(없으면 실행 디렉터리의 `forgestead.db` — **가정, OI-75**, 최종 위치·이름은 ④ 패키징). 상위 디렉터리가 없으면 만든다. `DB_URL`·`DB_USERNAME`·`DB_PASSWORD`·`DB_EMBEDDED_PORT`가 설정돼 있으면 **무시하고 WARN 한 줄**(값은 쓰지 않는다)과 설치 점검 WARN(「3.0.0은 PostgreSQL을 쓰지 않습니다 — 구성 묶음으로 옮기세요」 취지). 정상 종료 때 writer에서 `PRAGMA wal_checkpoint(TRUNCATE)` 뒤 풀을 닫는다(이슈 세션 정리 훅보다 뒤). `ChildEnv.SECRET_KEYS`에 `DB_PATH`를 넣을지는 판단해 설명서에 적는다(비밀값 아님).
6. **설정·문서 파일**: `application.yml`·`.env.example`·`env.template`에서 PG 설정을 빼고 `DB_PATH`를 주석으로(기본값 있는 키는 주석 — CLAUDE.md 규칙). README의 DB·내장 DB 설명을 SQLite로. 새 필수 자리표시자(`${X}`)를 만들지 않는다.
7. **`e2e/scripts/start-app.sh`**: DB 초기화 줄만 바꾼다 — `rm -rf "$HOME_DIR/pgdata-embedded"` → 격리 디렉터리의 DB 파일과 `-wal`·`-shm` 삭제, `unset DB_URL` 옆에 `unset DB_PATH`(격리 디렉터리의 기본 파일을 쓰게). 그 밖의 e2e(시드 `IssueSessions.java` 등)는 **T-050(qa)**이 옮긴다 — 건드리지 않는다.
8. **시험**:
   - 기존 매퍼 관련 단위 시험을 저장소 시험으로 옮긴다(임시 디렉터리의 실제 SQLite 파일, Spring 컨텍스트 없이). 문장별 왕복(넣기 → 읽기 → 고치기 → 읽기)을 테이블마다.
   - **TC-042 `SqliteWriteSerializationTest`**(저장소 계층 실제 코드, T-047 §8.4): ① 8스레드 × 500행 `issue_event` insert + 읽기 2스레드 `listAfterLight` 폴링 ② `bot_setting` upsert·`notification` insert·`claude_usage` insert를 섞은 쓰기 8스레드 ③ reader로 쓰기 → `readonly` 실패. `synchronous` NORMAL·FULL 각각, **3회 반복**. 행 수 기대=실제, `busy=0`, 기타 예외 0. 참고 측정(통과 기준 아님): 쓰기 부하 중 읽기 지연 p99(잠정 100 ms — 넘으면 설명서에 적는다, PM이 OI로), 1 MB `detail` 한 건 쓰기 시간, 끝난 뒤 WAL 크기.
   - **TC-043**(단위): ① `Schema` 빈 DB 적용 → `user_version=1`·테이블 10개·인덱스 3개 ② 두 번 적용해도 오류·변화 없음 ③ 날짜 저장 문자열이 `YYYY-MM-DDTHH:MM:SS.sssZ` 고정 폭(0 밀리초 포함), 정렬 = 시간 순 ④ KST 「오늘」 범위 `[from, to)` 경계 ⑤ STRICT가 잘못된 타입(정수 칸 문자열, 불리언 칸 2)을 거부 ⑥ `INSERT … RETURNING id` 값 = 읽은 id, 충돌 무시는 빈 결과 ⑦ 빈 `IN` 목록을 거른다 ⑧ `NotificationMapper.prune` 대응 문장이 최근 200건만 남김 ⑨ `RoutineService.isDue`·`UsageService` 기존 시험이 SQLite 날짜로 같은 결과.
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

## 변경 설명서
개발 에이전트가 작성: [results/T-049-db-계층-교체-sqlite.md](./results/T-049-db-계층-교체-sqlite.md)

## 검증 명령
```bash
# 저장소 루트에서 (Git Bash). 8777은 건드리지 않는다
grep -n -iE 'mybatis|postgresql|zonky' build.gradle | wc -l          # 0
grep -n -E "sqlite-jdbc:3\.54\.1\.0|spring-boot-starter-jdbc|^version" build.gradle
grep -rn -E 'org\.apache\.ibatis|EmbeddedDb|ensureTable|ensureColumns' src/main | wc -l   # 0
grep -rn -E '(^|[^.A-Za-z_])now\(\)' src/main | wc -l                 # 0 (SQL now() — Java의 .now()는 제외)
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
개발 에이전트가 작성: 실행한 명령, 결과 요약(통과/실패 수), 일시.

## 이력
| 일자 | 상태 | 내용 |
|---|---|---|
| 2026-12-07 | 대기 | PM 작성(T-044 검수 뒤, 03 §4.2·§7 기준). ②-a. OI-73 NORMAL, OI-67 단일 writer + 읽기 전용 풀, BUSY 재시도 없음, 완료 조건에 Windows 행 손실 0(TC-042 NORMAL·FULL × 3회)과 Linux. OI-74 묶음 키는 T-048(2.7.6)이 먼저 넣고 여기서는 SQLite 위 왕복만. DB 파일 위치 가정 OI-75, `deploy/` 제외 OI-76. e2e 시드 전환은 T-050(qa). 3.0.0-alpha.1. QA 확인: 예(T-050 뒤). **리뷰: java-reviewer 1회**(쓰기 방향 분류·종료 순서·예외 삼킴) |
