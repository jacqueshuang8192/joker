package com.j.joker.operations;

import static java.nio.file.StandardOpenOption.*;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.*;

/** 备份文件、审批单和恢复日志在独立卷内，恢复业务库也不会回卷这些凭据。 */
final class MaintenanceStore {
    final Path directory;
    private final MaintenanceMysql mysql;

    record Backup(
            String id,
            String database,
            String created,
            String kind,
            String operator,
            long bytes,
            String sha256) {}

    record Job(String state, String time, String message, String backup) {}

    record State(
            String database,
            List<Backup> backups,
            Job job,
            String pending,
            boolean recoveryRequired) {}

    @FunctionalInterface
    interface Operation<T> {
        T run() throws IOException;
    }

    MaintenanceStore(Path directory, MaintenanceMysql mysql) throws IOException {
        this.directory = directory.toAbsolutePath().normalize();
        this.mysql = mysql;
        Files.createDirectories(this.directory);
        try {
            Files.setPosixFilePermissions(this.directory, PosixFilePermissions.fromString("rwx------"));
        } catch (UnsupportedOperationException ignored) {
            // 非 POSIX 文件系统（如 Windows 或部分挂载卷）跳过 POSIX 权限位设置
        }
    }

    static String configuredDirectory() {
        return System.getenv("JOKER_OPS_BACKUP_DIR");
    }

    private Path file(String name) {
        return directory.resolve(name);
    }

    private static String valid(String id) {
        if (id == null
                || !id.matches(
                        "[a-f0-9]{8}[-][a-f0-9]{4}[-][a-f0-9]{4}[-][a-f0-9]{4}[-][a-f0-9]{12}"))
            throw new IllegalArgumentException("备份编号无效");
        return id;
    }

    static FileLock lock(Path path, boolean shared) throws IOException {
        var channel = FileChannel.open(path, CREATE, READ, WRITE);
        try {
            var lock = channel.tryLock(0, Long.MAX_VALUE, shared);
            if (lock == null) throw new IllegalStateException("备份或还原正在进行，请稍后重试");
            return lock;
        } catch (OverlappingFileLockException e) {
            channel.close();
            throw new IllegalStateException("维护操作正在进行", e);
        } catch (Exception e) {
            channel.close();
            throw e;
        }
    }

    private <T> T exclusive(Operation<T> op) throws IOException {
        var lease = lock(file("jobs.lock"), false);
        try (var channel = lease.channel();
                lease) {
            return op.run();
        }
    }

    private void save(String name, Map<String, String> values) throws IOException {
        var p = new Properties();
        p.putAll(values);
        Path temp = Files.createTempFile(directory, "write-", ".tmp");
        try {
            try (var out = Files.newOutputStream(temp)) {
                p.store(out, null);
            }
            try (var channel = FileChannel.open(temp, WRITE)) {
                channel.force(true);
            }
            Files.move(
                    temp,
                    file(name),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            syncDirectory();
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private void syncDirectory() throws IOException {
        try (var dir = FileChannel.open(directory, READ)) {
            dir.force(true);
        }
    }

    private Properties read(String name) throws IOException {
        var p = new Properties();
        try (var in = Files.newInputStream(file(name))) {
            p.load(in);
        }
        return p;
    }

    private Properties info(String id) throws IOException {
        return read(valid(id) + ".info");
    }

    private static String requiredProp(Properties p, String key) {
        String val = p.getProperty(key);
        if (val == null || val.isBlank()) throw new IllegalArgumentException("备份元数据缺少字段 " + key);
        return val.trim();
    }

    private Backup metadata(String id, Properties p) {
        return new Backup(
                id,
                requiredProp(p, "database"),
                requiredProp(p, "created"),
                requiredProp(p, "kind"),
                requiredProp(p, "operator"),
                Long.parseLong(requiredProp(p, "bytes")),
                requiredProp(p, "sha256"));
    }

    private void job(String state, String message, String id) throws IOException {
        save(
                "last.job",
                Map.of(
                        "state",
                        state,
                        "time",
                        Instant.now().toString(),
                        "message",
                        message,
                        "backup",
                        id));
    }

    State state() throws IOException {
        var items = new ArrayList<Backup>();
        try (var list = Files.newDirectoryStream(directory, "*.info")) {
            for (Path entry : list) {
                String name = entry.getFileName().toString();
                String id = name.substring(0, name.length() - 5);
                try {
                    items.add(metadata(id, info(id)));
                } catch (IOException | RuntimeException bad) {
                    org.slf4j.LoggerFactory.getLogger(MaintenanceStore.class)
                            .warn("跳过损坏的备份元数据文件 {}: {}", name, safeReason(bad));
                }
            }
        }
        items.sort(Comparator.comparing(Backup::created, Comparator.nullsLast(Comparator.reverseOrder())));
        Properties last =
                Files.isRegularFile(file("last.job")) ? read("last.job") : new Properties();
        Job current =
                new Job(
                        last.getProperty("state", "idle"),
                        last.getProperty("time", ""),
                        last.getProperty("message", ""),
                        last.getProperty("backup", ""));
        String pending =
                Files.isRegularFile(file("pending.job"))
                        ? read("pending.job").getProperty("backup", "")
                        : "";
        return new State(
                mysql.database,
                items,
                current,
                pending,
                Files.isRegularFile(file("restoring.job")));
    }

    private Backup dump(String operator, String kind) throws IOException {
        String id = UUID.randomUUID().toString(), fingerprint = mysql.fingerprint();
        Path temp = file(id + ".partial"), finalFile = file(id + ".sql.gz");
        try {
            String instance = mysql.instance();
            String sha = mysql.dump(temp);
            if (!mysql.fingerprint().equals(fingerprint))
                throw new IOException("备份期间数据库结构发生变化，请重试");
            try (var bytes = FileChannel.open(temp, WRITE)) {
                bytes.force(true);
            }
            Files.move(temp, finalFile, StandardCopyOption.ATOMIC_MOVE);
            save(
                    id + ".info",
                    Map.of(
                            "database",
                            mysql.database,
                            "created",
                            Instant.now().toString(),
                            "fingerprint",
                            fingerprint,
                            "instance",
                            instance,
                            "kind",
                            kind,
                            "operator",
                            operator,
                            "bytes",
                            String.valueOf(Files.size(finalFile)),
                            "sha256",
                            sha));
            return metadata(id, info(id));
        } finally {
            Files.deleteIfExists(temp);
            if (!Files.exists(file(id + ".info"))) Files.deleteIfExists(finalFile);
        }
    }

    void backup(String operator) throws IOException {
        exclusive(
                () -> {
                    if (Files.exists(file("restoring.job")))
                        throw new IllegalStateException("请先完成中断的还原");
                    job("running", "正在备份 MySQL 业务库", "");
                    try {
                        var snapshot = dump(operator, "手动备份");
                        job("done", "数据库备份已完成", snapshot.id());
                    } catch (IOException | RuntimeException e) {
                        job("failed", safeReason(e), "");
                        throw e;
                    }
                    return null;
                });
    }

    void queue(String id, String confirmed, String operator) throws IOException {
        exclusive(
                () -> {
                    if (!mysql.database.equals(confirmed))
                        throw new IllegalArgumentException("输入的库名不匹配");
                    var info = info(id);
                    if (!mysql.fingerprint().equals(info.getProperty("fingerprint")))
                        throw new IllegalStateException("备份所属实例、库或迁移版本与当前环境不一致");
                    if (Files.exists(file("restoring.job")) || Files.exists(file("pending.job")))
                        throw new IllegalStateException("已有待执行的还原，请先完成或取消");
                    save(
                            "pending.job",
                            Map.of(
                                    "backup",
                                    id,
                                    "operator",
                                    operator,
                                    "time",
                                    Instant.now().toString()));
                    job("queued", "还原单已登记，等待维护窗口", id);
                    return null;
                });
    }

    void cancel(String id) throws IOException {
        exclusive(
                () -> {
                    String checkedId = valid(id);
                    if (Files.exists(file("restoring.job"))
                            || !Files.isRegularFile(file("pending.job"))
                            || !Objects.equals(
                                    read("pending.job").getProperty("backup"), checkedId))
                        throw new IllegalStateException("该还原单已经变更");
                    Files.delete(file("pending.job"));
                    job("cancelled", "已取消待执行的还原单", checkedId);
                    return null;
                });
    }

    void deleteBackup(String id) throws IOException {
        exclusive(
                () -> {
                    String checkedId = valid(id);
                    if (Files.exists(file("restoring.job"))) {
                        throw new IllegalStateException("还原恢复期间不可删除备份文件");
                    }
                    if (Files.isRegularFile(file("pending.job"))
                            && Objects.equals(read("pending.job").getProperty("backup"), checkedId)) {
                        throw new IllegalStateException("该备份已登记为待还原快照，请先取消还原单");
                    }
                    Path infoFile = file(checkedId + ".info");
                    Path archiveFile = file(checkedId + ".sql.gz");
                    if (!Files.exists(infoFile) && !Files.exists(archiveFile)) {
                        throw new IllegalArgumentException("指定的备份快照不存在");
                    }
                    Files.deleteIfExists(infoFile);
                    Files.deleteIfExists(archiveFile);
                    syncDirectory();
                    return null;
                });
    }

    /** 读取备份卷可用与总磁盘空间，供运营人员评估备份与维护窗口余量。 */
    Map<String, Long> diskSpace() {
        try {
            FileStore fs = Files.getFileStore(directory);
            return Map.of("usableBytes", fs.getUsableSpace(), "totalBytes", fs.getTotalSpace());
        } catch (IOException ignored) {
            return Map.of("usableBytes", -1L, "totalBytes", -1L);
        }
    }

    /** 维护窗口前主动复核指定备份快照的 SHA-256 摘要、实例/库归属以及当前库结构指纹一致性。 */
    Map<String, Object> verifyBackup(String id) throws IOException {
        return exclusive(
                () -> {
                    String checkedId = valid(id);
                    verifyFile(checkedId);
                    var manifest = info(checkedId);
                    boolean schemaMatches = Objects.equals(mysql.fingerprint(), manifest.getProperty("fingerprint"));
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("id", checkedId);
                    out.put("database", manifest.getProperty("database", ""));
                    out.put("sha256", manifest.getProperty("sha256", ""));
                    out.put("bytes", Files.size(file(checkedId + ".sql.gz")));
                    out.put("schemaMatches", schemaMatches);
                    out.put("verifiedAt", Instant.now().toString());
                    return out;
                });
    }

    private void verifyFile(String id) throws IOException {
        var manifest = info(id);
        if (!mysql.instance().equals(manifest.getProperty("instance"))
                || !mysql.database.equals(manifest.getProperty("database"))
                || !MaintenanceMysql.checksum(file(id + ".sql.gz"))
                        .equals(manifest.getProperty("sha256"))) throw new IOException("备份完整性检查失败");
    }

    private void importFile(String id) throws IOException {
        verifyFile(id);
        mysql.restore(file(id + ".sql.gz"));
        if (!mysql.fingerprint().equals(info(id).getProperty("fingerprint")))
            throw new IOException("还原后库结构复核失败");
    }

    void offline(boolean recover) throws IOException {
        // 所有启动中的 API 持有共享锁；离线工具必须独占同一卷，防止正常进程与导入同时启动。
        var lease = lock(file("online.lock"), false);
        try (var channel = lease.channel();
                lease) {
            exclusive(
                    () -> {
                        mysql.requireIdle();
                        if (recover) {
                            String original = read("restoring.job").getProperty("original");
                            importFile(original);
                            complete("rolledBack", "已从维护前备份恢复", original);
                            return null;
                        }
                        if (Files.exists(file("restoring.job")))
                            throw new IllegalStateException("前一次还原中断，请先执行 --recover");
                        var pending = read("pending.job");
                        String id = pending.getProperty("backup");
                        verifyFile(id);
                        if (!mysql.fingerprint().equals(info(id).getProperty("fingerprint")))
                            throw new IOException("当前实例、库或迁移版本与备份不一致");
                        var original = dump(pending.getProperty("operator"), "还原前备份");
                        save("restoring.job", Map.of("backup", id, "original", original.id()));
                        job("restoring", "正在还原业务库", id);
                        try {
                            importFile(id);
                        } catch (IOException | RuntimeException failure) {
                            try {
                                importFile(original.id());
                            } catch (Exception rollback) {
                                job("recoveryRequired", "还原中断，需离线执行 --recover", original.id());
                                failure.addSuppressed(rollback);
                                throw failure;
                            }
                            complete("rolledBack", "目标还原失败，已恢复到操作前", original.id());
                            throw new IOException("目标还原失败，已恢复到操作前", failure);
                        }
                        complete("done", "数据库已还原；维护前备份为 " + original.id(), id);
                        return null;
                    });
        }
    }

    private void complete(String state, String message, String id) throws IOException {
        // 成功或补偿完成后才移除恢复标记。中途断电会保留恢复入口。
        job(state, message, id);
        Files.deleteIfExists(file("pending.job"));
        Files.delete(file("restoring.job"));
        syncDirectory();
    }

    static String safeReason(Exception e) {
        if (e instanceof NoSuchFileException) return "找不到指定的备份或还原单";
        if (e instanceof AccessDeniedException) return "备份卷或 MySQL 客户端权限不足";
        if (e.getMessage() != null && e.getMessage().matches(".*[\\p{IsHan}].*"))
            return e.getMessage();
        return "维护操作失败，请检查私有备份卷、数据库客户端与可用磁盘空间";
    }
}
