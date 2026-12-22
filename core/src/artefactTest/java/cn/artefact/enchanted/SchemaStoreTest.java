package cn.artefact.enchanted;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class SchemaStoreTest {
    @TempDir Path dir;
    @Test void restartAndShutdown() throws Exception {
        Path db = dir.resolve("artefactenchanted.db");
        for (int i = 0; i < 2; i++) {
            SchemaStore state = new SchemaStore(dir);
            state.close();
            assertEquals("SQLite v3 就绪", state.status());
        }
        try(var connection = DriverManager.getConnection("jdbc:sqlite:" + db);
            var sql = connection.createStatement();
            var rows = sql.executeQuery("SELECT name FROM sqlite_master WHERE type='table'")) {
            var names = new java.util.HashSet<String>();
            while (rows.next()) names.add(rows.getString(1));
            assertEquals(java.util.Set.of("ae_meta","ae_rounds","ae_trades","ae_last_draw","ae_payments"),names);
        }
    }
    @Test void rejectsForeignDatabaseWithoutMutation() throws Exception {
        Path db = dir.resolve("other.db");
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + db);
             var sql = connection.createStatement()) {
            sql.execute("CREATE TABLE firenchant_enchanting_history (id INTEGER)");
            assertThrows(SQLException.class, () -> SchemaStore.initialize(db));
            try (var rows = sql.executeQuery("SELECT count(*) FROM sqlite_master WHERE type='table'")) {
                assertEquals(1, rows.getInt(1));
            }
        }
    }
    @Test void refusesDowngrade() throws Exception {
        Path db = dir.resolve("future.db");
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + db);
             var sql = connection.createStatement()) {
            sql.execute("PRAGMA user_version=4");
            assertThrows(SQLException.class, () -> SchemaStore.initialize(db));
            try (var rows = sql.executeQuery("PRAGMA user_version")) { assertEquals(4, rows.getInt(1)); }
        }
    }
    @Test void rejectsWrongOwnerEvenWhenVersionMatches() throws Exception {
        Path db = dir.resolve("artefactenchanted.db");
        SchemaStore.initialize(db);
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + db);
             var sql = connection.createStatement()) {
            sql.executeUpdate("UPDATE ae_meta SET owner='other'");
            var store = new SchemaStore(dir);
            store.close();
            assertTrue(store.status().contains("异常"));
            try (var rows = sql.executeQuery("SELECT owner FROM ae_meta")) {
                assertTrue(rows.next());
                assertEquals("other", rows.getString(1));
            }
        }
    }
}
