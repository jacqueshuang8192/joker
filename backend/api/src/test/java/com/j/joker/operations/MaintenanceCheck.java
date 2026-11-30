package com.j.joker.operations;

import java.nio.file.*;
import java.sql.*;
import java.util.Properties;

/** 此检查只接受独立创建的测试库，覆盖真实客户端的压缩快照、外键和旧 MyISAM 表。 */
public final class MaintenanceCheck {
    static void expect(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    interface Step {
        void run() throws Exception;
    }

    static void mustFail(Step step, String why) throws Exception {
        try {
            step.run();
        } catch (Exception expected) {
            return;
        }
        throw new AssertionError(why);
    }

    public static void main(String[] args) throws Exception {
        String url = "jdbc:mysql://db:3306/joker_maintenance_check?useSSL=false";
        String password = System.getenv("MAINTENANCE_TEST_PASSWORD");
        var mysql = new MaintenanceMysql(url, "maintenance_test", password);
        var dir = Files.createTempDirectory("joker-maintenance-test-");
        var store = new MaintenanceStore(dir, mysql);
        try (var db = DriverManager.getConnection(url, "maintenance_test", password);
                var ddl = db.createStatement()) {
            ddl.execute(
                    "CREATE TABLE flyway_schema_history(installed_rank INT,version"
                        + " VARCHAR(12),checksum INT,success BOOLEAN)");
            ddl.execute("INSERT INTO flyway_schema_history VALUES(1,'1',87,1)");
            ddl.execute(
                    "CREATE TABLE legacy(id INT PRIMARY KEY, title VARCHAR(50)) ENGINE=MyISAM"
                        + " DEFAULT CHARSET=utf8mb4");
            ddl.execute(
                    "CREATE TABLE player(id INT PRIMARY KEY, name VARCHAR(50), photo LONGBLOB)"
                        + " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            ddl.execute(
                    "CREATE TABLE charge(id INT PRIMARY KEY,uid INT,FOREIGN KEY(uid) REFERENCES"
                        + " player(id)) ENGINE=InnoDB");
            ddl.execute("INSERT INTO legacy VALUES(1,'原角色')");
            ddl.execute("INSERT INTO player VALUES(1,'原玩家',REPEAT(0xff,70000))");
            ddl.execute("INSERT INTO charge VALUES(1,1)");
            store.backup("admin");
        }
        var snapshot = store.state().backups().getFirst();
        expect(snapshot.bytes() > 0 && snapshot.sha256().length() == 64, "snapshot");
        mustFail(() -> store.queue("../passwd", "joker_maintenance_check", "admin"), "invalid ID");
        mustFail(() -> store.queue(snapshot.id(), "other", "admin"), "wrong database");
        store.queue(snapshot.id(), "joker_maintenance_check", "admin");
        mustFail(
                () -> store.queue(snapshot.id(), "joker_maintenance_check", "admin"),
                "duplicate request");
        store.cancel(snapshot.id());
        store.queue(snapshot.id(), "joker_maintenance_check", "admin");
        var lease = MaintenanceStore.lock(dir.resolve("online.lock"), true);
        try (var channel = lease.channel();
                lease) {
            mustFail(() -> store.offline(false), "online service");
        }
        try (var db = DriverManager.getConnection(url, "maintenance_test", password);
                var sql = db.createStatement()) {
            sql.execute("UPDATE legacy SET title='更新角色'");
            sql.execute("UPDATE player SET name='更新玩家'");
            mustFail(() -> store.offline(false), "active database connection");
        }
        Path gzip = dir.resolve(snapshot.id() + ".sql.gz");
        byte[] content = Files.readAllBytes(gzip);
        Files.write(gzip, new byte[] {1, 2, 3});
        mustFail(() -> store.offline(false), "tampered backup");
        Files.write(gzip, content);
        store.offline(false);
        var state = store.state();
        expect(
                "done".equals(state.job().state())
                        && state.backups().size() == 2
                        && state.pending().isEmpty()
                        && !state.recoveryRequired(),
                "completed restore");
        verify(url, password, "原角色", "原玩家");
        var previous =
                state.backups().stream()
                        .filter(b -> b.kind().equals("还原前备份"))
                        .findAny()
                        .orElseThrow();
        var marker = new Properties();
        marker.setProperty("original", previous.id());
        try (var os = Files.newOutputStream(dir.resolve("restoring.job"))) {
            marker.store(os, null);
        }
        store.offline(true);
        verify(url, password, "更新角色", "更新玩家");
        expect(
                !store.state().recoveryRequired()
                        && "rolledBack".equals(store.state().job().state()),
                "crash recovery");

        // 只在一次性卷中构造「可解压但导入途中失败」的快照，确认已执行的 DDL/DML 也会回滚。
        store.queue(snapshot.id(), "joker_maintenance_check", "admin");
        try (var zipped = new java.util.zip.GZIPOutputStream(Files.newOutputStream(gzip))) {
            zipped.write(
                    "DELETE FROM legacy;\nSELECT * FROM missing_test_table;\n"
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        var infoFile = dir.resolve(snapshot.id() + ".info");
        var meta = new Properties();
        try (var stream = Files.newInputStream(infoFile)) {
            meta.load(stream);
        }
        meta.setProperty("sha256", MaintenanceMysql.checksum(gzip));
        try (var stream = Files.newOutputStream(infoFile)) {
            meta.store(stream, null);
        }
        mustFail(() -> store.offline(false), "failed import must roll back");
        verify(url, password, "更新角色", "更新玩家");
        expect(
                "rolledBack".equals(store.state().job().state())
                        && !store.state().recoveryRequired(),
                "automatic compensating restore");
        System.out.println(
                "MaintenanceCheck passed: online lock, live connection, checksum, queue, restore,"
                    + " pre-restore backup and recovery");
    }

    private static void verify(String url, String password, String role, String name)
            throws Exception {
        try (var db = DriverManager.getConnection(url, "maintenance_test", password);
                var s = db.createStatement();
                var r =
                        s.executeQuery(
                                "SELECT l.title,p.name,OCTET_LENGTH(p.photo),c.uid FROM legacy l"
                                    + " JOIN player p ON l.id=p.id JOIN charge c ON c.uid=p.id")) {
            expect(
                    r.next()
                            && r.getString(1).equals(role)
                            && r.getString(2).equals(name)
                            && r.getInt(3) == 70000
                            && r.getInt(4) == 1,
                    "data verification");
        }
    }
}
