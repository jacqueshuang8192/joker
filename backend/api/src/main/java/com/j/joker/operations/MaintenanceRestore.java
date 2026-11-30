package com.j.joker.operations;

import java.io.*;
import java.nio.file.*;
import java.util.Properties;

/** 由停机后的同一 API 镜像执行。输入来源限定为后台审批单与服务器生成的备份。 */
public final class MaintenanceRestore {
    private MaintenanceRestore() {}

    public static void main(String[] args) {
        try {
            if (args.length != 1
                    || !(args[0].equals("--execute-pending") || args[0].equals("--recover")))
                throw new IllegalArgumentException("请选择 --execute-pending 或 --recover");
            String dir = MaintenanceStore.configuredDirectory();
            if (dir == null || dir.isBlank()) throw new IllegalArgumentException("未挂载后台私有备份卷");
            Properties config = new Properties();
            try (var reader =
                    Files.newBufferedReader(
                            Path.of(
                                    System.getenv()
                                            .getOrDefault("JOKER_CONFIG", "config.properties")))) {
                config.load(reader);
            }
            var mysql =
                    new MaintenanceMysql(
                            config.getProperty("jdbc.url"),
                            config.getProperty("jdbc.user"),
                            config.getProperty("jdbc.password"));
            var store = new MaintenanceStore(Path.of(dir), mysql);
            store.offline(args[0].equals("--recover"));
            System.out.println(store.state().job().message());
        } catch (Exception e) {
            System.err.println(MaintenanceStore.safeReason(e));
            System.exit(1);
        }
    }
}
