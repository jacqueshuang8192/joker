package com.j.joker.operations;

import com.j.joker.datasource.FlexStore;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 运营后台在线客服接待台 HTTP 接入层：
 * 统一执行 tickets 岗位权限校验，并将队列检索、实时回复、转派与转工单委托给 SupportChatService。
 */
@RestController
@RequestMapping("/ops/workbench/chat")
@RequiredArgsConstructor
public class SupportChatOpsController {
    private final OperationsController access;
    private final SupportChatService chatService;

    /** 禁用缓存，保证运营端轮询始终获取最新会话状态与消息。 */
    @ModelAttribute
    void noCache(HttpServletResponse res) {
        res.setHeader("Cache-Control", "no-store");
    }

    /** 客服回复消息请求体。 */
    public record ReplyInput(String content) {}

    /** 切换会话开关状态请求体（open / closed）。 */
    public record StatusInput(String status) {}

    /** 查询客服会话队列（支持按状态、归属范围、玩家 UID/昵称检索与未读统计）。 */
    @GetMapping("/sessions")
    public Map<String, Object> sessions(
            HttpServletRequest req,
            @RequestParam(defaultValue = "open") String status,
            @RequestParam(defaultValue = "all") String scope,
            @RequestParam(defaultValue = "") String key,
            @RequestParam(defaultValue = "50") int limit) {
        String who = access.permit(req, "tickets");
        return chatService.listOpsSessions(who, status, scope, key, limit);
    }

    /** 拉取单个客服会话的历史或增量消息（支持 beforeId 翻阅更早消息），并在客服阅读时清零客服未读数。 */
    @GetMapping("/sessions/{id}/messages")
    public Map<String, Object> messages(
            HttpServletRequest req,
            @PathVariable long id,
            @RequestParam(defaultValue = "0") long afterId,
            @RequestParam(defaultValue = "0") long beforeId,
            @RequestParam(defaultValue = "true") boolean markRead) {
        String who = access.permit(req, "tickets");
        return chatService.opsSessionMessages(who, id, afterId, beforeId, markRead);
    }

    /** 导出单个客服会话的完整聊天记录 CSV。 */
    @GetMapping("/sessions/{id}/transcript.csv")
    public void exportTranscript(HttpServletRequest req, HttpServletResponse res, @PathVariable long id) throws java.io.IOException {
        String who = access.permit(req, "tickets");
        chatService.exportSessionTranscript(who, id, res);
    }

    /** 客服在线回复玩家（未分配会话自动由当前客服认领，未读数累加到玩家端）。 */
    @PostMapping(value = "/sessions/{id}/reply", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Object> reply(HttpServletRequest req, @PathVariable long id, @RequestBody ReplyInput input) {
        String who = access.permit(req, "tickets");
        return chatService.staffReply(who, id, input == null ? null : input.content());
    }

    /** 认领或转派客服会话，复用工单同一套在用客服权限校验。 */
    @PostMapping(value = "/sessions/{id}/assignment", headers = "X-Joker-Ops=1", consumes = "application/json")
    public void assign(HttpServletRequest req, @PathVariable long id, @RequestBody SupportCases.Assignment change) {
        String who = access.permit(req, "tickets");
        chatService.assignSession(who, id, change);
    }

    /** 结束或重新开启在线客服会话。 */
    @PostMapping(value = "/sessions/{id}/status", headers = "X-Joker-Ops=1", consumes = "application/json")
    public void changeStatus(HttpServletRequest req, @PathVariable long id, @RequestBody StatusInput input) {
        String who = access.permit(req, "tickets");
        chatService.changeSessionStatus(who, id, input == null ? null : input.status());
    }

    /** 将在线客服会话一键转为正式工单，并在聊天窗同步告知玩家工单号。 */
    @PostMapping(value = "/sessions/{id}/to-case", headers = "X-Joker-Ops=1", consumes = "application/json")
    public Map<String, Long> convertToCase(
            HttpServletRequest req,
            @PathVariable long id,
            @RequestBody SupportChatService.ConvertCaseInput input) {
        String who = access.permit(req, "tickets");
        return chatService.convertSessionToCase(who, id, input);
    }

    /** 兼容运营账号管理处的静态调用：账号改名、停用、删除或撤权时同步移交进行中的客服会话。 */
    static void handoff(FlexStore db, String previous, String next) {
        SupportChatService.handoff(db, previous, next);
    }
}
