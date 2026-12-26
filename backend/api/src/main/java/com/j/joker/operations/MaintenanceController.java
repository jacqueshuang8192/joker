package com.j.joker.operations;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.*;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
@RequestMapping("/ops/workbench/maintenance")
public class MaintenanceController {
    private final OperationsController access;
    private final MaintenanceStore store;
    private final AtomicBoolean creating = new AtomicBoolean(false);
    /** 记录异步备份启动或抢锁失败（未能写入 last.job）时的最新报错，避免界面沿用上次成功提示。 */
    private volatile Map<String, Object> lastAsyncError = null;

    MaintenanceController(
            OperationsController access,
            @Value("${JOKER_OPS_BACKUP_DIR:}") String dir,
            @Value("${jdbc.url}") String url,
            @Value("${jdbc.user}") String user,
            @Value("${jdbc.password}") String password)
            throws IOException {
        this.access = access;
        this.store =
                dir.isBlank()
                        ? null
                        : new MaintenanceStore(
                                Path.of(dir), new MaintenanceMysql(url, user, password));
    }

    record Selection(String id, String database) {}

    @ModelAttribute
    void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping
    public Object state(HttpServletRequest request) throws IOException {
        access.permit(request, "system");
        if (store == null) return Map.of("available", false);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", true);
        out.put("state", store.state());
        out.put("creating", creating.get());
        out.put("disk", store.diskSpace());
        if (lastAsyncError != null) out.put("lastError", lastAsyncError);
        return out;
    }

    private String actor(HttpServletRequest request) {
        String name = access.permit(request, "system");
        if (store == null)
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "请挂载持久备份卷并设置 JOKER_OPS_BACKUP_DIR");
        return name;
    }

    @PostMapping(value = "/backup", headers = "X-Joker-Ops=1", consumes = "application/json")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void backup(HttpServletRequest req) {
        var name = actor(req);
        if (!creating.compareAndSet(false, true))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已有备份正在执行");
        lastAsyncError = null;
        try {
            access.audit(name, "备份数据库", "MySQL", "开始创建备份");
            Thread.startVirtualThread(
                    () -> {
                        try {
                            store.backup(name);
                            lastAsyncError = null;
                            try {
                                access.audit(name, "备份数据库完成", "MySQL", "快照已成功写入持久卷");
                            } catch (Exception ignored) {
                            }
                        } catch (Exception e) {
                            String reason = MaintenanceStore.safeReason(e);
                            lastAsyncError = Map.of("message", reason, "time", Instant.now().toString());
                            org.slf4j.LoggerFactory.getLogger(MaintenanceController.class)
                                    .error("数据库备份失败：{}", reason);
                            try {
                                access.audit(name, "备份数据库失败", "MySQL", reason);
                            } catch (Exception ignored) {
                            }
                        } finally {
                            creating.set(false);
                        }
                    });
        } catch (RuntimeException e) {
            creating.set(false);
            throw e;
        }
    }

    /** 维护窗口前主动复核备份快照 SHA-256 完整性及当前库结构一致性。 */
    @PostMapping(value = "/verify", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Object> verify(HttpServletRequest req, @RequestBody Selection selection) throws IOException {
        String name = actor(req);
        String id = selection == null ? null : selection.id();
        var result = store.verifyBackup(id);
        boolean matches = Boolean.TRUE.equals(result.get("schemaMatches"));
        access.audit(name, "校验数据库备份", String.valueOf(result.get("id")),
                matches ? "SHA-256 与库结构校验通过" : "SHA-256 完整，但当前库结构指纹与备份不一致");
        return result;
    }

    @PostMapping(value = "/restore", headers = "X-Joker-Ops=1", consumes = "application/json")
    public void queue(HttpServletRequest req, @RequestBody Selection selection) throws IOException {
        String name = actor(req);
        if (selection == null) throw new IllegalArgumentException("请选择备份记录");
        store.queue(selection.id(), selection.database(), name);
        access.audit(name, "登记数据库还原", selection.id(), "等待维护窗口");
    }

    @PostMapping(value = "/cancel", headers = "X-Joker-Ops=1", consumes = "application/json")
    public void cancel(HttpServletRequest req, @RequestBody Selection selection)
            throws IOException {
        String name = actor(req);
        if (selection == null) throw new IllegalArgumentException("请选择备份记录");
        store.cancel(selection.id());
        access.audit(name, "取消数据库还原", selection.id(), "");
    }

    @PostMapping(value = "/delete", headers = "X-Joker-Ops=1", consumes = "application/json")
    public void deleteBackup(HttpServletRequest req, @RequestBody Selection selection)
            throws IOException {
        String name = actor(req);
        if (selection == null) throw new IllegalArgumentException("请选择备份记录");
        store.deleteBackup(selection.id());
        access.audit(name, "删除数据库备份", selection.id(), "手动清理历史快照");
    }

    @ExceptionHandler({
        IllegalStateException.class,
        IllegalArgumentException.class,
        IOException.class
    })
    public org.springframework.http.ResponseEntity<Map<String, String>> failed(Exception e) {
        var status =
                e instanceof IllegalArgumentException
                        ? HttpStatus.BAD_REQUEST
                        : e instanceof IllegalStateException
                                ? HttpStatus.CONFLICT
                                : HttpStatus.SERVICE_UNAVAILABLE;
        return org.springframework.http.ResponseEntity.status(status)
                .body(Map.of("detail", MaintenanceStore.safeReason(e)));
    }
}
