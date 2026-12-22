package cn.artefact.enchanted;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Serialized SQLite transactions. Work functions cannot access Bukkit objects. */
final class SchemaStore implements AutoCloseable {
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("ArtefactEnchanted-storage").factory());
    private final CompletableFuture<String> state;
    private final Path file;

    SchemaStore(Path dataFolder) {
        file = dataFolder.resolve("artefactenchanted.db");
        state = CompletableFuture.supplyAsync(() -> {
            try {
                initialize(file);
                return "SQLite v3 就绪";
            } catch (Exception | LinkageError e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, worker);
    }

    boolean ready() { return state.isDone() && !state.isCompletedExceptionally() && !worker.isShutdown(); }
    interface Work<T> { T apply(Connection db) throws SQLException; }
    <T> CompletableFuture<T> run(Work<T> job) {
        return state.thenApplyAsync(ignored -> {
            try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath())) {
                try (var sql=db.createStatement()) { sql.execute("PRAGMA busy_timeout = 1500"); }
                db.setAutoCommit(false);
                try {
                    T result = job.apply(db);
                    db.commit();
                    return result;
                } catch (SQLException | RuntimeException ex) {
                    db.rollback();
                    throw ex;
                }
            } catch (SQLException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        },worker);
    }

    String status() {
        if (state.isCompletedExceptionally()) return "存储异常，请检查启动日志";
        return state.getNow("检查中");
    }

    void reportFailure(java.util.logging.Logger log) {
        state.whenComplete((ignored, error) -> {
            if (error != null) log.log(java.util.logging.Level.SEVERE, "AE 数据库初始化失败，保留只读诊断", error);
        });
    }

    static void initialize(Path file) throws SQLException, ClassNotFoundException {
        Class.forName("org.sqlite.JDBC");
        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
             Statement sql = db.createStatement()) {
            sql.execute("PRAGMA busy_timeout = 1500");
            db.setAutoCommit(false);
            try {
                int version;
                try (var rows = sql.executeQuery("PRAGMA user_version")) {
                    version = rows.getInt(1);
                }
                if (version == 0) {
                    try (var rows = sql.executeQuery("SELECT 1 FROM sqlite_master WHERE name NOT LIKE 'sqlite_%' LIMIT 1")) {
                        if (rows.next()) throw new SQLException("拒绝接管已有的未知数据库");
                    }
                    sql.executeUpdate("CREATE TABLE ae_meta (id INTEGER PRIMARY KEY CHECK(id=1), owner TEXT NOT NULL)");
                    sql.executeUpdate("INSERT INTO ae_meta VALUES (1, 'artefactenchanted')");
                    sql.execute("PRAGMA user_version = 1");
                } else if (version < 1 || version > 3) {
                    throw new SQLException("不支持的数据库版本 " + version);
                }
                try (var rows = sql.executeQuery("SELECT owner FROM ae_meta WHERE id=1")) {
                    if (!rows.next() || !"artefactenchanted".equals(rows.getString(1)))
                        throw new SQLException("数据库身份不匹配");
                }
                if (version < 2) TradeStore.migrate(sql);
                if (version < 3) TradeStore.migratePayments(sql);
                TradeStore.checkTables(sql);
                db.commit();
            } catch (SQLException ex) {
                db.rollback();
                throw ex;
            }
        }
    }

    @Override public void close() {
        worker.shutdown();
        try {
            if (!worker.awaitTermination(3, TimeUnit.SECONDS)) worker.shutdownNow();
        } catch (InterruptedException e) {
            worker.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
