package spike.sqlite;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Measurement entry point. Args: "all" or any of mode=(concurrent|lock|single-writer|pool1), sync=(FULL|NORMAL), repeat=n.
 * Prints one MEASURE line per run (8 threads x 500 rows, 2 reader threads).
 */
public final class Measure {

    static final int THREADS = 8;
    static final int ROWS_PER_THREAD = 500;
    static final int READERS = 2;

    private Measure() {
    }

    public static void main(String[] args) throws Exception {
        List<SqliteDb.Mode> modes = new ArrayList<>(List.of(SqliteDb.Mode.values()));
        List<SqliteDb.Sync> syncs = new ArrayList<>(List.of(SqliteDb.Sync.values()));
        int repeat = 3;
        for (String a : args) {
            if (a.startsWith("mode=")) {
                modes = List.of(SqliteDb.Mode.valueOf(a.substring(5).toUpperCase(Locale.ROOT).replace('-', '_')));
            } else if (a.startsWith("sync=")) {
                syncs = List.of(SqliteDb.Sync.valueOf(a.substring(5).toUpperCase(Locale.ROOT)));
            } else if (a.startsWith("repeat=")) {
                repeat = Integer.parseInt(a.substring(7));
            }
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "win" : "linux";
        Path dir = Files.createTempDirectory("sqlite-spike-");
        try {
            for (SqliteDb.Sync sync : syncs) {
                for (SqliteDb.Mode mode : modes) {
                    for (int i = 0; i < repeat; i++) {
                        Workload.Result r = Workload.run(dir, mode, sync, THREADS, ROWS_PER_THREAD, READERS);
                        System.out.println("MEASURE os=" + os + " mode=" + mode.name().toLowerCase(Locale.ROOT).replace('_', '-')
                                + " sync=" + sync + " journal=WAL rows=" + r.expected() + "/" + r.actual()
                                + " busy=" + r.busy() + " ms=" + r.ms());
                        if (r.other() > 0) {
                            System.out.println("NOTE other-errors=" + r.other() + " first=" + r.firstOther());
                        }
                    }
                }
            }
        } finally {
            try (var s = Files.list(dir)) {
                s.forEach(p -> p.toFile().delete());
            }
            Files.deleteIfExists(dir);
        }
    }
}
