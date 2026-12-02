package com.j.joker.operations;

import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import static org.springframework.http.HttpStatus.*;

import com.j.joker.datasource.FlexStore;
import com.j.joker.mapper.FriendTableMapper;
import com.mybatisflex.core.row.Row;
import com.mybatisflex.core.row.RowKey;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** 服务档案按 UID 取数。各分区继承原业务岗位权限，查询结果只含客服核实所需的字段。 */
@RestController
@RequestMapping("/ops/workbench/players/{uid}")
@RequiredArgsConstructor
public class PlayerServiceProfile {
    private static final int RECENT = 20;
    private final FlexStore db;
    private final OperationsController access;
    private final FriendTableMapper rooms;

    @ModelAttribute void noCache(HttpServletResponse res) { res.setHeader("Cache-Control","no-store"); }

    @GetMapping("/profile")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> profile(HttpServletRequest req, @PathVariable long uid) {
        access.permit(req,"players");
        var permissions=access.session(req).permissions();
        var user=db.list(select("t_user","t_user.userid","nick_name","state","create_date","last_login","t_username_credential.username")
                .leftJoin("t_username_credential").on(field("t_username_credential.user_id").eq(field("t_user.userid")))
                .where(field("t_user.userid").eq(uid)));
        if(user.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"找不到该玩家");
        var result=new LinkedHashMap<String,Object>();
        result.put("player",user.getFirst());
        if(permissions.contains("orders")) {
            var q=WorkbenchReports.joinVisibleOrders(select("ims_tporders","ims_tporders.orderid","ims_tporders.order_no",
                    "ims_tporders.price","joker_ops_order_edit.display_price","ims_tporders.ordersstatus","ims_tporders.create_at",
                    "ims_tporders.good_type","ims_tpcard.joker_order_id"))
                    .leftJoin("ims_tpcard").on(field("ims_tpcard.joker_order_id").eq(field("ims_tporders.orderid")))
                    .and(field("ims_tporders.player_id").eq(uid)).orderBy(field("ims_tporders.orderid").desc()).limit(RECENT);
            var orders=db.list(q);
            for(var row:orders) {
                boolean linked=row.remove("joker_order_id")!=null;
                String type=Objects.toString(row.remove("good_type"),"");
                row.put("card_receipt",linked?"已关联发卡流水":
                        "0".equals(type)||"3".equals(type)?"无关联发卡流水":"不适用");
            }
            result.put("orders",orders);
        }
        if(permissions.contains("issue")) result.put("issued",db.list(select("joker_ops_card_issue",
                "request_id","cards","balance_after","reason","operator_name","created_at")
                .where(field("uid").eq(uid)).and(field("kind").ne("stock")).and(field("balance_after").isNotNull()).orderBy(field("created_at").desc(),field("request_id").desc()).limit(RECENT)));
        if(permissions.contains("ledger")) result.put("gifts",db.list(select("t_gift_room_card",
                "id","user_id","to_user_id","roomcard_num","create_time")
                .where(field("user_id").eq(uid).or(field("to_user_id").eq(uid))).orderBy(field("id").desc()).limit(RECENT)));
        if(permissions.contains("tickets")) result.put("tickets",db.list(select("joker_ops_case",
                "id","category","state","assignee","created_at").where(field("uid").eq(uid)).orderBy(field("id").desc()).limit(RECENT)));
        if(permissions.contains("clubs")) result.put("clubs",db.list(select("t_player_group","t_player_group.group_id","t_group_player.group_name",
                "t_group_player.show_group_id","t_player_group.player_type","t_player_group.create_time").leftJoin("t_group_player")
                .on(field("t_group_player.group_id").eq(field("t_player_group.group_id")))
                .where(field("player_id").eq(uid)).orderBy(field("t_player_group.id").desc()).limit(RECENT)));
        if(permissions.contains("rooms")) {
            var until=LocalDateTime.now(ZoneOffset.UTC);
            result.put("rooms",uid>Integer.MAX_VALUE?List.of():rooms.supportRooms((int)uid,until.minusDays(30),until,0).stream().limit(RECENT).toList());
        }
        return result;
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping(value="/orders/{order}/case",headers="X-Joker-Ops=1",consumes="application/json")
    public Map<String,Long> orderCase(HttpServletRequest req,@PathVariable long uid,@PathVariable int order) {
        access.permit(req,"players");
        access.permit(req,"orders");
        String who=access.permit(req,"tickets");
        // 锁住对应玩家的可见原单，再以来源唯一键复用工单。重复点击不会重复开单。
        var original=db.rows(WorkbenchReports.joinVisibleOrders(select("ims_tporders","order_no"))
                .and(field("orderid").eq(order)).and(field("player_id").eq(uid)).forUpdate());
        if(original.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"没有查到该玩家的订单");
        var existing=db.rows(select("joker_ops_case","id").where(field("source_kind").eq("order")).and(field("source_id").eq(order)));
        if(!existing.isEmpty()) return Map.of("id",existing.getFirst().getLong("id"));
        String detail="核查订单 #"+order+"，商户单号 "+Objects.toString(original.getFirst().getString("order_no"),"未记录");
        var row=Row.ofKey(RowKey.AUTO).set("uid",uid).set("category","充值核查").set("description",detail)
                .set("opened_by",who).set("source_kind","order").set("source_id",order);
        db.insert("joker_ops_case",row);
        long id=row.getLong("id");
        SupportCases.event(db,id,"订单转工单",who,detail);
        access.audit(who,"订单转工单",String.valueOf(id),"订单 #"+order);
        return Map.of("id",id);
    }
}
