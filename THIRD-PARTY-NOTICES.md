# 제3자 구성 요소와 라이선스

Forgestead(2.7.4)의 실행 jar(`forgestead.jar`)에 들어가는 구성 요소입니다. 의존 목록은 `./gradlew dependencies --configuration runtimeClasspath` 의 모든 group 입니다. 라이선스는 각 artifact 의 POM 으로 확인했고, POM 에 없는 것은 "확인 필요" 로 표시했습니다. 이 프로젝트 자신의 라이선스는 Apache-2.0([LICENSE](LICENSE), [NOTICE](NOTICE)).

## 라이브러리 (Maven)

| group | artifact | 라이선스 |
|---|---|---|
| ch.qos.logback | logback-classic, logback-core | EPL-1.0 또는 LGPL-2.1 (이중, 확인 필요: POM에 표기 없음) |
| com.fasterxml.jackson, .core, .datatype, .module | jackson-* | Apache-2.0 (core·bom POM 확인, datatype·module은 같은 BOM 소속 — 확인 필요) |
| com.zaxxer | HikariCP | Apache-2.0 (POM 확인) |
| commons-codec | commons-codec | Apache-2.0 (확인 필요: POM에 표기 없음) |
| commons-io | commons-io | Apache-2.0 (확인 필요: POM에 표기 없음) |
| io.github.cdimascio | dotenv-java | Apache-2.0 (POM 확인) |
| io.micrometer | micrometer-commons, micrometer-observation | Apache-2.0 (BOM POM 확인) |
| io.zonky.test | embedded-postgres | Apache-2.0 (POM 확인) |
| io.zonky.test.postgres | embedded-postgres-binaries-* (darwin-amd64, darwin-arm64v8, linux-amd64, windows-amd64) | 래퍼 Apache-2.0 (POM 확인). 안에 묶인 PostgreSQL 16.4 바이너리는 아래 PostgreSQL License |
| jakarta.annotation | jakarta.annotation-api | EPL-2.0 또는 GPL-2.0 with Classpath Exception (POM 확인) |
| me.paulschwarz | spring-dotenv | MIT (POM 확인) |
| org.apache.commons | commons-compress, commons-lang3 | Apache-2.0 (확인 필요: POM에 표기 없음) |
| org.apache.logging.log4j | log4j-api, log4j-to-slf4j | Apache-2.0 (POM 확인) |
| org.apache.tomcat.embed | tomcat-embed-core, -el, -websocket | Apache-2.0 (POM 확인) |
| org.checkerframework | checker-qual | MIT (POM 확인) |
| org.mybatis | mybatis, mybatis-spring | Apache-2.0 (확인 필요: 해당 POM에 표기 없음, 상위 POM은 Apache) |
| org.mybatis.spring.boot | mybatis-spring-boot-starter, -autoconfigure | Apache-2.0 (확인 필요: 해당 POM에 표기 없음) |
| org.postgresql | postgresql (JDBC) | BSD-2-Clause (POM 확인) |
| org.slf4j | slf4j-api, jul-to-slf4j | MIT (확인 필요: POM에 표기 없음) |
| org.springframework | spring-core 외 | Apache-2.0 (POM 확인) |
| org.springframework.boot | spring-boot 외 starter | Apache-2.0 (POM 확인) |
| org.tukaani | xz | Public Domain (POM 확인) |
| org.yaml | snakeyaml | Apache-2.0 (POM 확인) |

## 화면 자원

| 구성 요소 | 라이선스 | 비고 |
|---|---|---|
| highlight.js 11.12.0 (`static/vendor/highlight/`) | BSD-3-Clause | jar 에 포함. 전문은 아래 |
| Pretendard (글꼴) | 배포물에 포함하지 않음(CDN) | 화면이 CDN 에서 받음 |

## 전문

### highlight.js — BSD 3-Clause License

```text
BSD 3-Clause License

Copyright (c) 2006, Ivan Sagalaev.
All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are met:

* Redistributions of source code must retain the above copyright notice, this
  list of conditions and the following disclaimer.

* Redistributions in binary form must reproduce the above copyright notice,
  this list of conditions and the following disclaimer in the documentation
  and/or other materials provided with the distribution.

* Neither the name of the copyright holder nor the names of its
  contributors may be used to endorse or promote products derived from
  this software without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```

### PostgreSQL 바이너리 — PostgreSQL License

내장 DB(`io.zonky.test.postgres:embedded-postgres-binaries-*`)가 jar 에 묶어 두었다가 실행 때 풀어 쓰는 PostgreSQL 16.4 바이너리에 적용됩니다.

```text
PostgreSQL Database Management System
(formerly known as Postgres, then as Postgres95)

Portions Copyright (c) 1996-2024, The PostgreSQL Global Development Group

Portions Copyright (c) 1994, The Regents of the University of California

Permission to use, copy, modify, and distribute this software and its
documentation for any purpose, without fee, and without a written agreement
is hereby granted, provided that the above copyright notice and this
paragraph and the following two paragraphs appear in all copies.

IN NO EVENT SHALL THE UNIVERSITY OF CALIFORNIA BE LIABLE TO ANY PARTY FOR
DIRECT, INDIRECT, SPECIAL, INCIDENTAL, OR CONSEQUENTIAL DAMAGES, INCLUDING
LOST PROFITS, ARISING OUT OF THE USE OF THIS SOFTWARE AND ITS
DOCUMENTATION, EVEN IF THE UNIVERSITY OF CALIFORNIA HAS BEEN ADVISED OF THE
POSSIBILITY OF SUCH DAMAGE.

THE UNIVERSITY OF CALIFORNIA SPECIFICALLY DISCLAIMS ANY WARRANTIES,
INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY
AND FITNESS FOR A PARTICULAR PURPOSE. THE SOFTWARE PROVIDED HEREUNDER IS
ON AN "AS IS" BASIS, AND THE UNIVERSITY OF CALIFORNIA HAS NO OBLIGATIONS TO
PROVIDE MAINTENANCE, SUPPORT, UPDATES, ENHANCEMENTS, OR MODIFICATIONS.
```
