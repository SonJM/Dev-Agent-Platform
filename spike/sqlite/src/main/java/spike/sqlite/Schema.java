package spike.sqlite;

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

/** Minimal PRAGMA user_version migrator: step N is one classpath file, applied in one transaction. */
public final class Schema {

    /** Index = target version - 1. Add new steps at the end only; never edit an applied file. */
    static final List<String> STEPS = List.of("schema/001_init.sql");

    private Schema() {
    }

    public static String script(int index) {
        try (InputStream in = Schema.class.getClassLoader().getResourceAsStream(STEPS.get(index))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + STEPS.get(index), e);
        }
    }

    /** Statements split on semicolons after dropping comment lines (script files contain no semicolon inside strings). */
    static List<String> statements(String script) {
        StringBuilder sb = new StringBuilder();
        for (String line : script.split("\\R")) {
            if (!line.strip().startsWith("--")) {
                sb.append(line).append('\n');
            }
        }
        return Arrays.stream(sb.toString().split(";")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    /** Applies pending steps and returns the resulting user_version. Run on the writer connection only. */
    public static int apply(DataSource writer) throws SQLException {
        try (Connection c = writer.getConnection()) {
            int current = userVersion(c);
            for (int v = current + 1; v <= STEPS.size(); v++) {
                c.setAutoCommit(false);
                try (Statement st = c.createStatement()) {
                    for (String sql : statements(script(v - 1))) {
                        st.execute(sql);
                    }
                    st.execute("PRAGMA user_version = " + v);   // PRAGMA cannot be parameterised; v is an int we own
                    c.commit();
                } catch (SQLException | RuntimeException e) {
                    c.rollback();
                    throw e;
                } finally {
                    c.setAutoCommit(true);
                }
            }
            return userVersion(c);
        }
    }

    static int userVersion(Connection c) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("PRAGMA user_version")) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }
}
