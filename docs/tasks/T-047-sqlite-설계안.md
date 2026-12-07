# T-047. SQLite 설계안(②-a 착수 전)

```
id: T-047
담당: backend-dev (backend-dev)
상태: 완료
depends: []
병렬: 가능            # T-044와 파일이 겹치지 않는다(T-044는 docs/·spike/ 제외). 단 T-044는 단독 원칙이라 T-047이 진행 중이면 T-044가 기다린다
충돌: []
관련 제안: P-001
Redmine 일감: 없음
Figma 반영: 아니오
유형: 설계            # dba 지시서 유형을 빌려 쓴다 — OI-72 결정으로 SQLite 설계는 backend-dev가 낸다
QA 확인: 아니오
DB 접속: 없음
대상: -
대상 저장소: -
클러스터 접속: 없음
수집 자료: -
작성: 2026-12-07
```

## 목적
②-a(DB 계층 교체 + SQLite, Boot 3.3.5 위)의 이관 지시서를 낼 수 있도록, PM이 03에 옮겨 적을 SQLite 설계안과 그 근거가 되는 sqlite-jdbc 실측·단위 시험 초안을 만든다.

## 근거
이 위치만 읽으면 착수할 수 있어야 한다.
- 결정: [00-INDEX OI-72](../00-INDEX.md)(설계 담당 (a), 순서 ②-a → ②-b), [OI-67](../00-INDEX.md)(Windows 동시 쓰기 실측 — 쓰기 직렬화 필수, WAL + `synchronous=NORMAL` 검토), [P-001 §3.7](../proposals/P-001-linux-오픈소스-배포.md#37-결정-변경-기록)
- 설계 항목 원문: [P-001 §1.2 ②](../proposals/P-001-linux-오픈소스-배포.md#12-단계-계획)(위험 ①~③ — `now()` 70곳·`timestamptz` 37곳·`bigserial` 14곳·`ON CONFLICT` 5곳, 동시 쓰기 주체), [§1.3](../proposals/P-001-linux-오픈소스-배포.md#13-db-접근-방식-비교-추천-jdbcclient)(`JdbcClient`, 매퍼와 같은 메서드 시그니처, 동적 SQL 2곳), [§3.4](../proposals/P-001-linux-오픈소스-배포.md#34-확정-단계-계획-12를-대신함)
- 아키텍처: [02 D-14](../02-architecture.md)(SQLite + `JdbcClient`, 넘겨받을 설계 항목, 데이터 이관은 구성만)
- 이관 범위: `FR-707`(구성 묶음 가져오기 — D-5 A 「구성만」), `FR-709`(연동 값 이관 — DB가 아니라 연동 설정 파일, D-15) ([01 §4.7](../01-requirements.md))
- 현행 스키마: `db/schema.sql`, 매퍼 10개의 `ensureTable()`·SQL, [03 §2·§4](../03-data-model.md)(현행 기준은 `db/schema.sql`과 `ensureTable()`)
- 실측 선례: [T-045 설명서](./results/T-045-native-시험-빌드.md) 「제안」의 Windows SQLite 쓰기, ⓓ CHECK(`d-sqlite-single-writer-workaround` 포함), [T-046 설명서](./results/T-046-시험-앱-boot42-재시험.md) ⓓ(sqlite-jdbc 3.54.1.0, WAL·`busy_timeout=5000`, Linux 8스레드 4,000행 busy 0·0.4 s)
- 코딩 규약: [04 §4](../04-project-structure.md)

## 관련 코드 경로
- 새로 만듦: `spike/sqlite/`(독립 Gradle 프로젝트 — 루트 `settings.gradle`에 넣지 않는다. 래퍼는 `spike/native/`의 것을 복사해도 된다), `docs/tasks/results/T-047-sqlite-설계안.md`
- 참고(읽기만): `db/schema.sql`, `src/main/java/**/*Mapper.java` 10개(`SettingMapper`·`IssueSessionMapper`·`IssueEventMapper`·`ClaudeUsageMapper`·`MaintainTurnMapper`·`McpServerMapper`·`NotificationMapper`·`ResearchJobMapper`·`RoutineMapper`·`AgentSkillMapper`), 매퍼를 부르는 서비스(쓰기 주체 파악용), `admin/BundleController`(구성 묶음 export/import 대상), `boot/Bootstrap`·`boot/EmbeddedDb`, `src/main/resources/application.yml`(Hikari·스케줄러·이슈 동시 처리 값), `spike/native/src/main/java/**/Checks.java`(ⓓ 시험 코드)

## 범위
1. **설계 보고서** `docs/tasks/results/T-047-sqlite-설계안.md`를 아래 절로 쓴다. 보고서는 **패키지 이름에 의존하지 않는다** — 클래스는 단순 이름(`SettingMapper`)과 테이블 이름으로만 가리키고 `io.github.…` 전체 이름을 쓰지 않는다(T-044 이름 변경 뒤에도 그대로 읽혀야 한다).
   - `## 그림`: 쓰기 경로(쓰기 주체 → 직렬화 지점 → SQLite)와 테이블 분류를 Mermaid로, 그림별 설명.
   - `## 1. 현행 목록`: 테이블별 컬럼·인덱스(`db/schema.sql`과 `ensureTable()`이 다르면 그 차이), 매퍼 문장 전수의 **PostgreSQL 전용 구문 목록**(`now()`·`timestamptz`·`bigserial`·`ON CONFLICT`·`RETURNING`·`::` 형변환·`interval`·`ILIKE`·`date_trunc`·배열·`JSONB` 등 실제로 나온 것만, 문장 위치 `매퍼.메서드`), 동적 SQL(`<script>`) 위치, 날짜를 Java에서 받는 타입.
   - `## 2. 타입 대응`: PostgreSQL 타입 → SQLite 선언 타입·저장 형식·Java 매핑 표. `STRICT` 테이블 사용 여부 결정과 근거.
   - `## 3. 날짜 저장 형식`: 후보(ISO-8601 UTC 문자열 / epoch 밀리초 정수)를 정렬·비교 SQL(`ORDER BY`, 범위 조건, `RoutineService.isDue`의 시각 비교), Java 매핑, 사람이 읽기, 기본값(`now()` 대체) 기준으로 비교하고 하나를 정한다. 시간대(UTC 저장·화면 표시) 규칙 포함.
   - `## 4. DDL 초안`: 10개 테이블 전부의 SQLite DDL(`CREATE TABLE IF NOT EXISTS`, 인덱스 포함). `bigserial` → `INTEGER PRIMARY KEY`(필요하면 `AUTOINCREMENT` — 쓸지 말지 근거), `now()` 기본값 대체, 생성 키 받는 방법(`RETURNING` 또는 `getGeneratedKeys`). DDL 원문은 `spike/sqlite/` 안 파일과 같아야 한다.
   - `## 5. 문장 대응`: `ON CONFLICT … DO UPDATE` 5곳, `now()` 사용 문장, 그 밖의 PG 전용 구문별 SQLite 대응 규칙과 예(전수 표는 §1 위치 기준으로 규칙 적용 여부만).
   - `## 6. 동시성 설정`: `journal_mode=WAL`, `busy_timeout`, `synchronous`, `foreign_keys`, `BEGIN IMMEDIATE` 여부, 체크포인트(자동·크기) — 커넥션마다 거는 PRAGMA와 파일에 한 번 거는 PRAGMA 구분, sqlite-jdbc에서 거는 방법(URL·`SQLiteConfig`).
   - `## 7. 쓰기 직렬화(OI-67)`: 쓰기 주체 전수(이슈 워커 `issue.concurrency`·리서치 워커·스케줄러 스레드·HTTP 요청 스레드·종료 훅 등, 서비스 단위). 세 방식 비교 — ① 단일 writer 커넥션(쓰기 전용 커넥션 1개 + 읽기 풀) ② 앱 잠금(공용 풀 + 쓰기 구간 잠금) ③ 풀 크기 1 — 기준: `SQLITE_BUSY` 0 보장(읽기 트랜잭션이 쓰기로 올라갈 때의 busy 포함), 쓰기 중 읽기(화면 폴링·SSE) 지연, 트랜잭션 경계(`@Transactional`·여러 문장 쓰기) 처리, 잠금을 빠뜨릴 위험, 코드량, native 호환. **하나를 추천**하고 ②-a 이관 지시서에 넣을 구현 규칙을 적는다. OI-67의 「3,998/4,000행 — 2행 유실」이 어디서 났는지(예외 처리·재시도 부재 등) 시험 코드 기준으로 설명한다.
   - `## 8. 실측`: 아래 범위 3의 결과 표와 해석, 그리고 ②-a 완료 조건으로 쓸 **Windows·Linux 실측 계획**(시험 이름, 행 수·스레드 수, 통과 기준, 실행 명령).
   - `## 9. 테이블 분류(이관)`: 테이블별 ① 구성 묶음이 옮기는 구성(FR-707) ② 구성이지만 묶음에 없는 것 ③ 이력(옮기지 않음 — D-5 A). `bot_setting`은 **키 단위**로 나눈다(예: 대상 프로젝트·에이전트 모델 vs `messenger_cursor.*`·`usage_plan_snapshot`·`skills_seeded`). 연동 자격증명은 DB에 없다는 것(FR-709·D-15)과 묶음이 빠뜨린 구성이 있으면 그 목록.
   - `## 10. 스키마 생성·변경 방식`: `ensureTable()`과 `db/schema.sql`을 무엇으로 대신할지(예: `PRAGMA user_version` 기반 순차 적용) 제안, `Bootstrap`·`EmbeddedDb`에서 빠질 것.
   - `## 11. ②-a 지시서에 넣을 것`: 완료 조건 후보, 위험, 결정이 필요한 것(PM·사용자).
   - `## 제안`, `## 지시서 밖 추가`(없으면 「없음」).
2. **단위 시험 초안** `spike/sqlite/`(JUnit 5 + sqlite-jdbc 3.54.1.0, Spring 없이 또는 `spring-jdbc`의 `JdbcClient`만 — 결정은 보고서에 적는다). 임시 디렉터리의 SQLite 파일로:
   - DDL 초안 적용과 두 번 적용(멱등)
   - `bot_setting` 류 upsert(`ON CONFLICT … DO UPDATE`) 왕복
   - 생성 키 받기(`bigserial` 대체)
   - 날짜 기본값·저장·정렬·범위 비교 왕복(정한 형식으로, 자정·UTC 경계 포함)
   - 정한 쓰기 직렬화 방식으로 여러 스레드 동시 쓰기 → 행 수 정확, `SQLITE_BUSY` 0
3. **실측** — `spike/sqlite/`에 측정 진입점을 두고 한 줄 형식 `MEASURE os=<win|linux> mode=<concurrent|lock|single-writer|pool1> sync=<FULL|NORMAL> journal=WAL rows=<기대>/<실제> busy=<n> ms=<n>`으로 출력한다. 조합: mode 4종 × sync 2종, 8스레드 × 500행, 읽기 스레드 2개 동시, 각 3회. 
   - Windows: 이 PC에서 실행(필수).
   - Linux: T-045와 같은 방식(podman 컨테이너)으로 실행. 컨테이너를 쓸 수 없으면 `MEASURE os=linux SKIP <사유>`를 남기고 계획만 적는다.

## 범위 밖
- `src/`, `db/`, 루트 `build.gradle`·`settings.gradle`·`gradle/`, `application.yml` 등 메인 앱 파일 일체(읽기만). T-044(이름 변경)가 대기 중이다.
- `spike/native/`(읽기만 — 래퍼 파일 복사는 허용)
- `docs/`의 01~07·00-INDEX·BOARD·`proposals/`(03 반영은 PM이 한다). 이 지시서는 검증 증거·상태만.
- 매퍼를 `JdbcClient` 저장소로 옮기는 실제 이관(②-a 지시서), Boot 올림(②-b), 이력 이관 도구(D-5 B — 하지 않음), 연동 설정 파일 구현(⑤)
- 의존성·도구 설치(JDK·podman 이미 있는 것만 쓴다)

## 완료 조건
- [ ] 설계 보고서가 범위 1의 절을 모두 갖추고, §2~§7·§9·§10마다 결정(또는 추천) 하나와 근거가 있다. 미정은 「가정」으로 표시하고 §11에 올렸다
- [ ] §4 DDL이 10개 테이블 전부이고 `spike/sqlite/` 안 DDL 파일과 내용이 같다
- [ ] §1 PG 전용 구문 목록이 매퍼 10개 전 문장을 훑은 결과다(문장 수 합계를 적었다 — P-001의 79개와 다르면 차이를 적었다)
- [ ] §7이 세 방식을 같은 기준으로 비교하고 하나를 추천했으며, 2행 유실 원인을 설명했다
- [ ] `spike/sqlite/`의 단위 시험이 전부 통과한다(범위 2의 5개 항목이 각각 시험으로 있다)
- [ ] Windows `MEASURE` 줄이 mode 4 × sync 2 × 3회 = 24줄이고, 직렬화 방식(lock·single-writer·pool1)은 `rows` 기대=실제·`busy=0`이다. Linux는 24줄 또는 `SKIP <사유>` 1줄
- [ ] 보고서와 시험 코드에 계정 이름·로컬 홈 경로·메일·서버 주소가 없고, `io.github.` 전체 패키지 이름을 보고서에 쓰지 않았다
- [ ] `git status --porcelain`의 변경이 `spike/sqlite/`, 설계 보고서, 이 지시서(검증 증거·상태)뿐이다
- [ ] 문서(P-001·02·03)와 실제 코드가 다르면 보고서 `## 제안`에 적었다

## 변경 설명서
개발 에이전트가 작성: [results/T-047-sqlite-설계안.md](./results/T-047-sqlite-설계안.md) — 이번 작업은 설계 보고서가 변경 설명서를 겸한다(그림·설명 포함, `## 파일 지도`에 만든 파일 목록).

## 검증 명령
```bash
# 저장소 루트에서 (Git Bash). 포그라운드, 한 번에 하나
(cd spike/sqlite && ./gradlew.bat test) 2>&1 | tail -15
git diff --stat HEAD -- src db build.gradle settings.gradle gradle spike/native
git status --porcelain
grep -c '^MEASURE os=win ' docs/tasks/results/T-047-sqlite-설계안.md
grep -E '^MEASURE os=linux' docs/tasks/results/T-047-sqlite-설계안.md | head -3
grep -n 'io\.github\.' docs/tasks/results/T-047-sqlite-설계안.md | head -3
```
기대: 시험 통과(`BUILD SUCCESSFUL`), 두 번째 줄 출력 없음, 변경은 `spike/sqlite/`·보고서·이 지시서뿐, Windows `MEASURE` 24, Linux 줄 있음(또는 SKIP), `io.github.` 0줄. 측정 줄은 보고서 `## 8. 실측`에 **실행 출력 원문 그대로** 붙인다(가공·요약 금지 — 해석은 표 아래에 따로).

## 검증 증거
- 일시: 2026-12-07
- 명령: `(cd spike/sqlite && ./gradlew.bat test)`, `git diff --stat HEAD -- src db build.gradle settings.gradle gradle spike/native`, `git status --porcelain`, 보고서 grep 3종, Windows `./gradlew.bat -q measure`, Linux podman 컨테이너 측정
- 결과: 시험 22개 통과(`BUILD SUCCESSFUL`), 메인 앱 diff 없음, 변경은 `spike/sqlite/`·보고서·이 지시서뿐, `MEASURE os=win` 24줄·`os=linux` 24줄(직렬화 3방식 전부 rows 기대=실제·busy=0), `io.github.` 0줄
- 변경 설명서: [results/T-047-sqlite-설계안.md](./results/T-047-sqlite-설계안.md)

## 이력
| 일자 | 상태 | 내용 |
|---|---|---|
| 2026-12-07 | 대기 | PM 작성(OI-72 사용자 결정 (a) — backend-dev 설계안 먼저, PM이 03 반영 뒤 ②-a 이관 지시서). 메인 앱 코드 변경 없음, `spike/sqlite/`·보고서만. 측정은 PM 검수에서 `spike/sqlite` 시험을 다시 실행해 확인. 리뷰 에이전트 호출 없음(설계 보고서는 PM 검수) |
| 2026-12-07 | 완료 | PM 검수. 변조 없음(HEAD b623c07 대비 상태·검증 증거만). 재실행: `gradlew.bat test --rerun-tasks` BUILD SUCCESSFUL(22개), 메인 앱 diff 없음, 변경은 `spike/sqlite/`·설명서·지시서뿐(`build/`·`.gradle/`는 `.gitignore`), 보고서 `MEASURE os=win` 24·`os=linux` 24줄(형식 위반 0, 직렬화 3방식 전부 `rows=4000/4000 busy=0`), Windows `measure sync=NORMAL` 12줄 재실행으로 같은 경향 재현(concurrent 2,911~3,128 유실, 나머지 busy 0), §4 DDL = `001_init.sql`(diff 일치), 계정·경로·메일 없음. 참고: 보고서 `io.github.` grep 1줄은 §검증 문장 안의 검사 문자열 언급이며 패키지 이름 사용이 아님 — 통과로 봄. 03 0.4 §4.2·§7, 02 0.21 D-14 반영. §11 결정: PM — 날짜 형식 확정, 길이 CHECK 없음, BUSY 재시도 없이 예외, 읽기 지연 100 ms는 기록만 / 사용자 — OI-73(`synchronous`), OI-74(묶음). 제안 처리: P-001 `now()` 70 vs 68은 세는 범위 차이로 보고 기록만(제안서 수정 안 함), `research_job` 차이는 03 §4.1 주의로, 02 D-14 보완 채택, 인덱스 추가는 기각(현행 3개 유지 — 필요해지면 별도 제안), 측정 보강은 03 §7.8 |
