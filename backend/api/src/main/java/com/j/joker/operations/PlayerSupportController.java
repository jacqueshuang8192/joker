package com.j.joker.operations;

import com.j.joker.interceptor.PlayerSessionRequired;
import com.j.joker.vo.response.Response;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 玩家端在线客服与自助工单 HTTP 接入层：
 * 仅负责会话拦截、参数绑定与统一 Response 包装，核心业务由 SupportChatService 与 PlayerTicketService 承接。
 */
@RestController
@PlayerSessionRequired
@RequestMapping("/support")
@RequiredArgsConstructor
public class PlayerSupportController {
    private final SupportChatService chatService;
    private final PlayerTicketService ticketService;

    /** 禁止客户端与中间代理缓存客服实时对话与工单状态。 */
    @ModelAttribute
    void noCache(HttpServletResponse res) {
        res.setHeader("Cache-Control", "no-store");
    }

    /** 玩家发送在线咨询消息请求体。 */
    public record ChatSendRequest(String content, String clientMsgId) {}

    /** 玩家在待处理工单中补充说明请求体。 */
    public record TicketReplyRequest(String content) {}

    /** 将领域层结果统一转换为客户端约定的 Response 结构（returnCode="0" 成功，"1" 失败）。 */
    private static Response toResponse(SupportChatService.PlayerResult result) {
        Response r = new Response();
        if (result.error() != null) {
            r.setReturnCode("1");
            r.setError(result.error());
        } else {
            r.setData(result.data());
        }
        return r;
    }

    /** 客服中心概览：返回公开配置、常见问题与未读红点计数。 */
    @RequestMapping(value = "/summary", method = {RequestMethod.GET, RequestMethod.POST})
    public Response summary(@RequestParam("XYUid") long uid) {
        Response r = new Response();
        r.setData(ticketService.summary(uid));
        return r;
    }

    /** 拉取在线客服历史消息或按 afterId 增量轮询新消息。 */
    @RequestMapping(value = "/chat/messages", method = {RequestMethod.GET, RequestMethod.POST})
    public Response chatMessages(
            @RequestParam("XYUid") long uid,
            @RequestParam(defaultValue = "0") long afterId,
            @RequestParam(defaultValue = "true") boolean markRead) {
        return toResponse(chatService.playerMessages(uid, afterId, markRead));
    }

    /** 玩家发送在线客服消息（支持 clientMsgId 幂等防重）。 */
    @PostMapping(value = "/chat/send", consumes = "application/json")
    public Response chatSend(
            @RequestParam("XYUid") long uid,
            @RequestBody(required = false) ChatSendRequest input) {
        String content = input == null ? null : input.content();
        String clientMsgId = input == null ? null : input.clientMsgId();
        return toResponse(chatService.sendPlayerMessage(uid, content, clientMsgId));
    }

    /** 玩家自助提交工单（写入 joker_ops_case 并进入运营工单与值班待办队列）。 */
    @PostMapping(value = "/tickets/create", consumes = "application/json")
    public Response createTicket(
            @RequestParam("XYUid") long uid,
            @RequestBody(required = false) PlayerTicketService.TicketCreateRequest input) {
        return toResponse(ticketService.createTicket(uid, input));
    }

    /** 玩家查看自己提交与客服转单的工单分页列表。 */
    @RequestMapping(value = "/tickets", method = {RequestMethod.GET, RequestMethod.POST})
    public Response listTickets(
            @RequestParam("XYUid") long uid,
            @RequestParam(defaultValue = "all") String state,
            @RequestParam(defaultValue = "0") long before) {
        return toResponse(ticketService.listTickets(uid, state, before));
    }

    /** 玩家查看单条工单详情与公开回复进展，并清零该工单未读提醒。 */
    @RequestMapping(value = "/tickets/{id}", method = {RequestMethod.GET, RequestMethod.POST})
    public Response ticketDetail(@RequestParam("XYUid") long uid, @PathVariable long id) {
        return toResponse(ticketService.ticketDetail(uid, id));
    }

    /** 玩家在待处理工单中追加补充说明。 */
    @PostMapping(value = "/tickets/{id}/reply", consumes = "application/json")
    public Response replyTicket(
            @RequestParam("XYUid") long uid,
            @PathVariable long id,
            @RequestBody(required = false) TicketReplyRequest input) {
        return toResponse(ticketService.replyTicket(uid, id, input == null ? null : input.content()));
    }
}
