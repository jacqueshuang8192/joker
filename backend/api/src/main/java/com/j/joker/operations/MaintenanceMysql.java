package com.j.joker.operations;

import java.io.*;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.*;

/** MySQL 自带客户端负责跨版本表结构、二进制列、字符集和 INSERT 的转义；后台不会执行用户提供的 SQL。 */
final class MaintenanceMysql {
    private final String host, user, password, ssl;
    final String database;
    private final int port;

    MaintenanceMysql(String url, String user, String password) {
        if (!url.startsWith("jdbc:mysql://"))
            throw new IllegalArgumentException("备份只支持单节点 MySQL 连接");
        URI uri = URI.create(url.substring(5));
        host = uri.getHost();
        port = uri.getPort() < 0 ? 3306 : uri.getPort();
        database = uri.getPath().substring(1);
        if (host == null
                || !database.matches("[a-zA-Z0-9_]+")
                || Set.of("mysql", "sys", "information_schema", "performance_schema")
                        .contains(database.toLowerCase(Locale.ROOT)))
            throw new IllegalArgumentException("业务库地址无效");
        var params = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        for (String entry : Objects.toString(uri.getRawQuery(), "").split("&")) {
            String[] pair = entry.split("=", 2);
            if (pair.length == 2)
                params.put(pair[0], URLDecoder.decode(pair[1], StandardCharsets.UTF_8));
        }
        String mode = params.get("sslMode");
        if (mode == null)
            mode =
                    "false".equalsIgnoreCase(params.get("useSSL"))
                            ? "DISABLED"
                            : "true".equalsIgnoreCase(params.get("verifyServerCertificate"))
                                    ? "VERIFY_CA"
                                    : "true".equalsIgnoreCase(params.get("requireSSL"))
                                            ? "REQUIRED"
                                            : "PREFERRED";
        ssl = mode.toUpperCase(Locale.ROOT);
        if (!Set.of("DISABLED", "PREFERRED", "REQUIRED", "VERIFY_CA", "VERIFY_IDENTITY")
                .contains(ssl)) throw new IllegalArgumentException("不支持此数据库 TLS 设置");
        this.user = user;
        this.password = password;
    }

    private List<String> arguments(String program, List<String> options) {
        var args =
                new ArrayList<>(
                        List.of(
                                program,
                                "--no-defaults",
                                "--protocol=tcp",
                                "--host=" + host,
                                "--port=" + port,
                                "--user=" + user,
                                "--ssl-mode=" + ssl,
                                "--default-character-set=utf8mb4"));
        if (program.equals("mysql")) args.add("--connect-timeout=15");
        args.addAll(options);
        args.add(database);
        return args;
    }

    private Process start(String program, List<String> options) throws IOException {
        var command = new ProcessBuilder(arguments(program, options));
        command.environment().put("MYSQL_PWD", password);
        // 原始客户端错误有时回显正在处理的行；统一报告操作阶段和退出码。
        command.redirectError(ProcessBuilder.Redirect.DISCARD);
        return command.start();
    }

    private static final long PROCESS_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(5);

    /** 启动独立看门狗虚拟线程，在子进程阻塞于 transferTo / readNBytes 阶段时按超时强杀子进程并解除管道阻塞。 */
    private static Thread startWatchdog(Process child, AtomicBoolean timedOut) {
        return Thread.startVirtualThread(
                () -> {
                    try {
                        Thread.sleep(PROCESS_TIMEOUT_MS);
                        if (child.isAlive()) {
                            timedOut.set(true);
                            child.destroyForcibly();
                        }
                    } catch (InterruptedException ignored) {
                    }
                });
    }

    private static void check(Process child, String stage, AtomicBoolean timedOut) throws IOException {
        try {
            if (!child.waitFor(5, TimeUnit.MINUTES) || timedOut.get()) {
                child.destroyForcibly();
                throw new IOException(stage + "等待超时");
            }
            if (child.exitValue() != 0)
                throw new IOException(
                        stage + "失败，MySQL 客户端退出码 " + child.exitValue() + "，请核对连接、权限和磁盘空间");
        } catch (InterruptedException e) {
            child.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException(stage + "被中断", e);
        }
    }

    static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String inspect(String resource) throws IOException {
        Process process = start("mysql", List.of("--batch", "--skip-column-names", "--raw"));
        AtomicBoolean timedOut = new AtomicBoolean(false);
        Thread watchdog = startWatchdog(process, timedOut);
        try {
            try (var sql = MaintenanceMysql.class.getResourceAsStream("/maintenance/" + resource);
                    var input = process.getOutputStream()) {
                if (sql == null) throw new IOException("镜像缺少维护校验资源");
                sql.transferTo(input);
            }
            byte[] result;
            try (var output = process.getInputStream()) {
                result = output.readNBytes(4 * 1024 * 1024 + 1);
            }
            if (timedOut.get()) throw new IOException("读取数据库信息等待超时");
            if (result.length > 4 * 1024 * 1024) throw new IOException("库结构清单过大");
            check(process, "读取数据库信息", timedOut);
            return new String(result, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            if (timedOut.get()) throw new IOException("读取数据库信息等待超时", ex);
            throw ex;
        } finally {
            watchdog.interrupt();
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    String instance() throws IOException {
        return inspect("instance.mysql").trim();
    }

    String fingerprint() throws IOException {
        return HexFormat.of()
                .formatHex(
                        digest().digest(
                                        inspect("identity.mysql")
                                                .getBytes(StandardCharsets.UTF_8)));
    }

    void requireIdle() throws IOException {
        if (!inspect("sessions.mysql").trim().equals("0"))
            throw new IOException("业务库仍有其他连接，请停止游戏、API 及其他写入服务后重试");
    }

    String dump(Path destination) throws IOException {
        Process process =
                start(
                        "mysqldump",
                        List.of(
                                "--opt",
                                "--single-transaction",
                                "--quick",
                                "--hex-blob",
                                "--no-tablespaces",
                                "--set-gtid-purged=OFF",
                                "--column-statistics=0",
                                "--routines",
                                "--events",
                                "--triggers"));
        AtomicBoolean timedOut = new AtomicBoolean(false);
        Thread watchdog = startWatchdog(process, timedOut);
        var sha = digest();
        try {
            process.getOutputStream().close();
            try (var source = process.getInputStream();
                    var file = Files.newOutputStream(destination, StandardOpenOption.CREATE_NEW);
                    var zipped =
                            new GZIPOutputStream(
                                    new DigestOutputStream(new BufferedOutputStream(file), sha),
                                    65536)) {
                source.transferTo(zipped);
            }
            if (timedOut.get()) throw new IOException("备份数据库等待超时");
            check(process, "备份数据库", timedOut);
            return HexFormat.of().formatHex(sha.digest());
        } catch (IOException ex) {
            if (timedOut.get()) throw new IOException("备份数据库等待超时", ex);
            throw ex;
        } finally {
            watchdog.interrupt();
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    void restore(Path file) throws IOException {
        Process process =
                start(
                        "mysql",
                        List.of("--binary-mode", "--local-infile=0", "--max-allowed-packet=1G"));
        AtomicBoolean timedOut = new AtomicBoolean(false);
        Thread watchdog = startWatchdog(process, timedOut);
        try {
            Thread.startVirtualThread(
                    () -> {
                        try (var out = process.getInputStream()) {
                            out.transferTo(OutputStream.nullOutputStream());
                        } catch (IOException ignored) {
                        }
                    });
            try (var sql = new GZIPInputStream(Files.newInputStream(file), 65536);
                    var client = process.getOutputStream()) {
                sql.transferTo(client);
            }
            if (timedOut.get()) throw new IOException("还原数据库等待超时");
            check(process, "还原数据库", timedOut);
        } catch (IOException ex) {
            if (timedOut.get()) throw new IOException("还原数据库等待超时", ex);
            throw ex;
        } finally {
            watchdog.interrupt();
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    static String checksum(Path file) throws IOException {
        var sum = digest();
        try (var in = new DigestInputStream(Files.newInputStream(file), sum)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(sum.digest());
    }
}
