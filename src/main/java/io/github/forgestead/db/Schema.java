package io.github.forgestead.db;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import javax.sql.DataSource;

/** PRAGMA user_version 단계 적용기(03 §7.6): 단계 N = classpath 파일 하나, 한 트랜잭션. */
public final class Schema {

    /** 인덱스 = 목표 버전 - 1. 새 단계는 끝에만 추가하고 적용된 파일은 고치지 않는다. */
    static final List<String> STEPS = List.of("schema/001_init.sql");

    private Schema() {
    }

    static String script(int index) {
        try (InputStream in = Schema.class.getClassLoader().getResourceAsStream(STEPS.get(index))) {
            if (in == null) {
                throw new IllegalStateException("schema file missing: " + STEPS.get(index));
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + STEPS.get(index), e);
        }
    }

    /** 주석 줄을 빼고 세미콜론으로 나눈다(스키마 파일은 문자열 안에 세미콜론을 쓰지 않는다). */
    static List<String> statements(String script) {
        StringBuilder sb = new StringBuilder();
        for (String line : script.split("\\R")) {
            if (!line.strip().startsWith("--")) {
                sb.append(line).append('\n');
            }
        }
        return Arrays.stream(sb.toString().split(";")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    /** 대기 중인 단계를 적용하고 결과 user_version 을 돌려준다. writer 커넥션에서만 호출한다. */
    public static int apply(DataSource writer) throws SQLException {
        try (Connection c = writer.getConnection()) {
            int current = userVersion(c);
            if (current > STEPS.size()) {
                throw new IllegalStateException("DB 파일의 스키마 번호(" + current + ")가 이 jar 가 아는 마지막 번호("
                        + STEPS.size() + ")보다 큽니다 — 새 판으로 실행하거나 백업에서 되돌리세요");
            }
            for (int v = current + 1; v <= STEPS.size(); v++) {
                applyStep(c, v);
            }
            return userVersion(c);
        }
    }

    private static void applyStep(Connection c, int v) throws SQLException {
        c.setAutoCommit(false);
        try (Statement st = c.createStatement()) {
            for (String sql : statements(script(v - 1))) {
                st.execute(sql);
            }
            st.execute("PRAGMA user_version = " + v);   // PRAGMA 는 바인딩 불가 — v 는 내부 int
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    static int userVersion(Connection c) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("PRAGMA user_version")) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }
}
