package com.j.joker.operations;

import java.io.IOException;
import java.nio.channels.FileLock;
import java.nio.file.*;

/** 先取在线租约再运行 Flyway，避免在恢复中的表上启动业务。 */
public final class MaintenanceStartup {
    private static FileLock lease;

    private MaintenanceStartup() {}

    public static void protectOnlineDatabase() {
        String dir = MaintenanceStore.configuredDirectory();
        if (dir == null || dir.isBlank()) return;
        Path path = Path.of(dir);
        try {
            Files.createDirectories(path);
            lease = MaintenanceStore.lock(path.resolve("online.lock"), true);
            if (Files.exists(path.resolve("restoring.job")))
                throw new IllegalStateException("数据库还原中断，请用离线维护入口执行 --recover，再启动业务");
            Runtime.getRuntime()
                    .addShutdownHook(
                            new Thread(
                                    () -> {
                                        try {
                                            lease.channel().close();
                                        } catch (IOException ignored) {
                                        }
                                    }));
        } catch (IOException e) {
            throw new IllegalStateException("无法锁定后台私有备份卷", e);
        }
    }
}
