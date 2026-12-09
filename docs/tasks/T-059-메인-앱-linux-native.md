# T-059. 메인 앱 Linux native 빌드 — 힌트·CHECK 스크립트·실측 (③ native 2/2)

```
id: T-059
담당: backend-dev (backend-dev)
상태: 대기
depends: [T-058]
병렬: 불가            # 빌드 최대 메모리 약 5GB — 이 PC에서 다른 앱 기동(8778·qa)·다른 podman 작업과 겹치지 않는다
충돌: [T-056, T-057, T-058]
관련 제안: P-001
Redmine 일감: 없음
Figma 반영: 아니오
유형: 구현
QA 확인: 아니오       # JVM jar 동작 불변. native 기능 확인은 TC-054 CHECK 스크립트(컨테이너 안). native 판 위 e2e(qa)는 ④ 패키지 뒤
DB 접속: 없음
대상: -
대상 저장소: -
클러스터 접속: 없음
수집 자료: -
작성: 2026-12-09
```

## 목적
메인 앱 전체를 GraalVM native 실행 파일로 빌드해 Linux x86_64에서 주요 기능이 돌고, 크기·메모리·기동 시간을 실측한다 — PM이 D-3(native / jlink)과 NFR-101~103을 판정할 근거(Windows는 보류).

## 근거
- 결정: [02 §4.2 D-13](../02-architecture.md)(native, 실패 시 jlink)·D-16(T-058로 끝남), [P-001 §3.4](../proposals/P-001-linux-오픈소스-배포.md) 순서 5 ③, [§3.7](../proposals/P-001-linux-오픈소스-배포.md)(Boot 4.2.x — GraalVM 25 이상 요구)
- 요구사항: `FR-702`, `NFR-101`~`NFR-103` 잠정 목표(native ≤ 150MB·압축 ≤ 60MB, 대기 private ≤ 200MB, 기동 ≤ 1초 / jlink 값) ([01 §4.7·§5](../01-requirements.md))
- 테스트: `TC-054` ①~⑩·측정 ([07 §4](../07-test-plan.md))
- 시험 빌드 실측·스크립트: [T-045 설명서](./results/T-045-native-시험-빌드.md) 「측정 표」·「주요 결정」(GraalVM CE 25 이미지, debian-slim 실행 이미지, Gradle 캐시 볼륨, tar 전달 — NTFS 복사가 링크·권한을 잃음)·「제안」(빌드 최대 메모리 약 5GB), [T-046 설명서](./results/T-046-시험-앱-boot42-재시험.md) 「측정 표」. 스크립트 `spike/native/scripts/`(`linux-native.sh`·`lib-linux.sh`·`in-container-build.sh`·`checks.sh`·`Containerfile.runtime`)
- 개발 환경: [04 §4](../04-project-structure.md)(Spring Boot 4.2, GraalVM 25), [04 §5](../04-project-structure.md)(native 빌드 명령은 ③에서 정해 표에 더한다), [04 §7](../04-project-structure.md)(GraalVM 25·podman, 도구는 저장소 밖 `~/`), [04 §8](../04-project-structure.md)(로컬 실행)
- 선행: `OI-81`(T-056 스모크), T-058(`@ConditionalOnProperty` 0)

## 관련 코드 경로
- 수정: `build.gradle`(native 플러그인 `org.graalvm.buildtools.native` — T-045·T-046과 같은 1.1.20 또는 그 뒤 patch, `version` → `3.0.0-alpha.7`)
- 추가: `tools/native/`(빌드·CHECK·측정 스크립트 — `spike/native/scripts/`를 **복사해** 메인 앱에 맞춘다), 힌트(`RuntimeHintsRegistrar` 또는 `src/main/resources/META-INF/native-image/` — 판단)
- 참고: `spike/native/`(고치지 않는다), `src/main/resources/static/**`·`schema/*.sql`·`dist/env.template`(리소스 힌트 대상), Jackson으로 직접 읽고 쓰는 record·`JsonNode` 사용처(T-045 「비호환 목록」의 9개 파일), `platform/ChildEnv`·`platform/Os`(자식 프로세스), `boot/Bootstrap`

## 범위
1. **기본 빌드에 영향 없게**: `./gradlew test bootJar`의 결과(jar 동작·시험 수)와 시간이 크게 바뀌지 않는다. native 플러그인을 늘 적용할지 속성(`-Pnative` 등)으로만 적용할지는 판단 — `bootJar`·`test`에 AOT 처리가 끼어드는지 확인해 설명서 `## 주요 결정`에(시간 전후 비교 포함).
2. **힌트**: 리플렉션·리소스·직렬화 힌트를 더해 TC-054 ①~⑩이 통과하게. 추측으로 넓게 열지 말고 실패한 CHECK에서 필요한 것만(GraalVM tracing agent를 써도 되지만 결과를 그대로 넣지 말고 필요한 항목만 골라 남긴다 — 고른 근거를 설명서에).
3. **빌드 스크립트**: `tools/native/linux-native.sh` — podman 빌드 컨테이너(GraalVM CE 25)에서 `nativeCompile` → 실행 컨테이너(debian-slim + git + curl)에서 TC-054 CHECK·측정 → 마지막 줄 `NATIVE LINUX PASS|FAIL`. 측정 방법은 T-045와 같게(크기·tar.gz, 기동 30초 뒤 `smaps_rollup` Private_Clean+Private_Dirty, `/api/system/status` 200까지 3회 중앙값, 빌드 시간·빌드 최대 메모리). 산출물·로그는 `build/`(git 제외) 아래.
4. CHECK에서 Claude Code CLI는 컨테이너에 없다 — 설치 점검의 CLI·로그인 항목이 FAIL/WARN인 것은 정상이고 CHECK 대상이 아니다. GitHub·Telegram 실제 호출은 하지 않는다(토큰 없음, 닿지 않는 GitHub 주소 — 04 §8 격리 기동과 같게).
5. **Windows native는 보류**: MSVC 빌드 도구가 이 PC에 없다(T-045·T-046 SKIP, D-3 확정 조건). `tools/native/windows-native.*`는 만들지 않는다(필요하면 ④ CI에서). 대신 같은 jar로 Windows **JVM** 기동만 8778에서 확인(`/api/system/status` 200).
6. 결과로 04 §5에 넣을 native 빌드 명령 한 줄과 필요 도구를 설명서 `## 04 반영 안내`에 적는다(PM이 옮긴다).
7. `build.gradle` `version` = `3.0.0-alpha.7`.

## 실행 주의
- **메모리가 빠듯하다**: native 빌드 최대 메모리 약 5GB(T-045 5019MiB), podman machine(WSL) 약 5.9GB. 빌드 중에는 8778 앱·qa·다른 컨테이너를 띄우지 않는다. 빌드가 메모리 부족으로 죽으면 `-J-Xmx`·`--parallelism`을 스크립트 인자로 낮춰 다시 시도하고(값과 빌드 시간을 기록), 그래도 안 되면 podman machine 메모리를 바꾸지 말고 **보류**로 보고한다(설정 변경은 사용자).
- **빌드 시간**: 한 번에 약 6분(시험 앱 270~400초 — 메인 앱은 더 길 수 있다), 이미지·캐시 포함 디스크 약 5GB. 힌트를 고칠 때마다 다시 빌드하므로 실패한 CHECK를 모아 한 번에 고친다. 명령 하나가 Bash 도구 상한에 닿을 수 있으니 백그라운드 실행 + 로그 파일로.
- 8777(사용자가 쓰는 앱)은 건드리지 않는다. 컨테이너·볼륨 이름은 `forgestead-native-*`로 시험 앱의 `forgestead-spike-*`와 구분하고, 끝나면 실행 컨테이너를 지운다(이미지·Gradle 캐시 볼륨은 남겨도 된다 — 설명서에 이름과 크기).

## 범위 밖
- Windows·macOS·aarch64 native 빌드(④ CI), jlink 판 구성(D-3이 jlink로 바뀔 때 따로)
- 패키징(`.deb`·`.rpm`·`tar.gz`·systemd 사용자 unit — ④), `deploy/` 정리(OI-76)
- `spike/native/` 수정, 기능 코드 변경(힌트 등록과 native에서만 깨지는 부분의 최소 수정은 허용 — 고친 곳은 `지시서 밖 추가`가 아니라 `## 주요 결정`에 이유와 함께)
- `docs/` 01~07·BOARD(PM이 고친다)

## 완료 조건
- [ ] `bash tools/native/linux-native.sh` 마지막 줄 `NATIVE LINUX PASS` — TC-054 ①~⑩ 각 CHECK의 PASS 줄이 설명서 `## 검증`에 스크립트 출력 원문으로
- [ ] 측정 표(실행 파일 크기·tar.gz, 대기 private 메모리, 기동 3회 중앙값, 빌드 시간·빌드 최대 메모리)를 NFR-101~103 native 목표와 T-045 시험 앱 값 옆에. 목표를 넘어도 값 그대로(판정은 PM)
- [ ] `gradlew test bootJar` 전부 통과(실패 0, 개수와 소요 시간 — 변경 전후), 8778 JVM 기동 `/api/system/status` 200·`version` = `3.0.0-alpha.7`
- [ ] 힌트 목록과 각 항목이 필요한 이유(어느 CHECK가 실패했는지)
- [ ] 저장소에 빌드 산출물·이미지·비밀값·홈 경로가 없다(`git status --porcelain`, 스크립트 안 경로는 상대·`$HOME`)
- [ ] 명세와 구현이 다르면 응답에 보고했다
- [ ] 변경 설명서(`docs/tasks/results/T-059-메인-앱-linux-native.md`)가 그림(빌드 → 실행 컨테이너 → CHECK·측정)·설명·`## 04 반영 안내`와 함께 있다

## 변경 설명서
개발 에이전트가 작성: [results/T-059-메인-앱-linux-native.md](./results/T-059-메인-앱-linux-native.md)

## 검증 명령
```bash
# 저장소 루트에서 (Git Bash). 8777은 건드리지 않는다. 빌드 중 다른 앱·컨테이너 없음(메모리)
./gradlew.bat test bootJar
bash tools/native/linux-native.sh            # 약 6분+. 마지막 줄 NATIVE LINUX PASS
git status --porcelain                       # build.gradle, tools/native/, 힌트 파일, docs/tasks/results 만
# 8778 JVM 격리 기동(04 §8) 뒤
curl -s http://127.0.0.1:8778/api/system/status   # version 3.0.0-alpha.7
```

## 검증 증거
개발 에이전트가 작성: 실행한 명령, 결과 요약(통과/실패 수), 일시.

## 이력
| 일자 | 상태 | 내용 |
|---|---|---|
| 2026-12-09 | 대기 | PM 작성(③ native 기획 2/2 — P-001 §3.4 순서 5, 02 D-13·D-16, T-045·T-046 측정·스크립트, OI-81 선행). Windows native는 MSVC 없음으로 보류(D-3·FR-702 인수조건 판정은 Windows 재시험 또는 사용자 결정 뒤). PM 검수는 스크립트 재실행(메모리 확보 뒤). 검토는 java-reviewer 1회(메인 세션 판단) |
