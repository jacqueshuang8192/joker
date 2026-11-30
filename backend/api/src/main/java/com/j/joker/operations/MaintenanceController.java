package com.j.joker.operations;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.*;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
@RequestMapping("/ops/workbench/maintenance")
public class MaintenanceController {
    private final OperationsController access;
    private final MaintenanceStore store;
    private final AtomicBoolean creating = new AtomicBoolean(false);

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
        return Map.of("available", true, "state", store.state(), "creating", creating.get());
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
        try {
            access.audit(name, "备份数据库", "MySQL", "开始创建备份");
            Thread.startVirtualThread(
                    () -> {
                        try {
                            store.backup(name);
                        } catch (Exception e) {
                            org.slf4j.LoggerFactory.getLogger(MaintenanceController.class)
                                    .error("数据库备份失败：{}", MaintenanceStore.safeReason(e));
                        } finally {
                            creating.set(false);
                        }
                    });
        } catch (RuntimeException e) {
            creating.set(false);
            throw e;
        }
    }

    @PostMapping(value = "/restore", headers = "X-Joker-Ops=1", consumes = "application/json")
    public void queue(HttpServletRequest req, @RequestBody Selection selection) throws IOException {
        String name = actor(req);
        store.queue(selection.id(), selection.database(), name);
        access.audit(name, "登记数据库还原", selection.id(), "等待维护窗口");
    }

    @PostMapping(value = "/cancel", headers = "X-Joker-Ops=1", consumes = "application/json")
    public void cancel(HttpServletRequest req, @RequestBody Selection selection)
            throws IOException {
        String name = actor(req);
        store.cancel(selection.id());
        access.audit(name, "取消数据库还原", selection.id(), "");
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
