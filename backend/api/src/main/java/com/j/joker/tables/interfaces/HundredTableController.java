package com.j.joker.tables.interfaces;

import com.j.joker.datasource.FlexStore;
import static com.j.joker.datasource.FlexStore.field;
import static com.j.joker.datasource.FlexStore.select;
import com.j.joker.interceptor.PlayerSessionRequired;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.j.joker.core.util.ConfigUtil;
import com.j.joker.game.hundred.infrastructure.HundredClient;
import com.j.joker.vo.response.Response;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.util.*;

@RestController
@RequestMapping("/hundredTable")
@RequiredArgsConstructor
@ConditionalOnProperty(name="JOKER_PURE_JAVA",havingValue="true")
@PlayerSessionRequired
public class HundredTableController {
    private static final int SYSTEM_BANKER_UID = 999_999_999;
    private final ObjectMapper json;
    private final FlexStore db;

    @ExceptionHandler(IOException.class)
    public ResponseEntity<Response> upstreamUnavailable() {
        var r = new Response();
        r.setReturnCode("503");
        r.setError("百人场服务暂时繁忙，请稍后重试");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(r);
    }

    @PostMapping("/{operation:state|apply|withdraw|bet|history}")
    public Response handle(@RequestParam("XYUid") int uid,@RequestParam int tid,@PathVariable String operation,
                           @RequestParam(defaultValue="") String round,@RequestParam(defaultValue="") String requestId,
                           @RequestParam(defaultValue="0") int area,@RequestParam(defaultValue="0") int chips) throws IOException {
        var result=new Response();
        try {
            var data=new HundredClient(ConfigUtil.get("game.ip"),Integer.parseInt(ConfigUtil.get("game.port")));
            int command=switch(operation) { case "state" -> 0; case "apply" -> 1; case "withdraw" -> 2; case "bet" -> 3; case "history" -> 5;
                default -> throw new IllegalArgumentException("未知操作"); };
            var state=json.readTree(data.execute(tid,uid,command,round,requestId,area,chips));
            if(state.has("error")) throw new IllegalArgumentException(state.get("error").asText());
            @SuppressWarnings("unchecked")
            Map<String, Object> payload = json.convertValue(state, java.util.Map.class);
            enrichNicknames(payload);
            result.setData(payload);
        } catch(IllegalArgumentException e) {
            result.setReturnCode("1"); result.setError(e.getMessage());
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private void enrichNicknames(Map<String, Object> payload) {
        if (payload == null) return;
        Set<Long> uids = new HashSet<>();
        for (String key : List.of("bankers", "ranking", "receipt")) {
            if (payload.get(key) instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> m && m.get("uid") instanceof Number n) {
                        long id = n.longValue();
                        if (id > 0 && id != SYSTEM_BANKER_UID) uids.add(id);
                    }
                }
            }
        }
        if (payload.get("queue") instanceof List<?> qList) {
            for (Object item : qList) {
                if (item instanceof Number n) {
                    long id = n.longValue();
                    if (id > 0 && id != SYSTEM_BANKER_UID) uids.add(id);
                }
            }
        }
        Map<Long, String> names = new HashMap<>();
        if (!uids.isEmpty()) {
            for (var row : db.rows(select("t_user", "userid", "nick_name").where(field("userid").in(uids)))) {
                Long id = row.getLong("userid");
                String nick = row.getString("nick_name");
                if (id != null && nick != null && !nick.isBlank()) names.put(id, nick.trim());
            }
        }
        for (String key : List.of("bankers", "ranking", "receipt")) {
            if (payload.get(key) instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> rawMap && rawMap.get("uid") instanceof Number n) {
                        long id = n.longValue();
                        ((Map<String, Object>) rawMap).put("nickName",
                                id == SYSTEM_BANKER_UID ? "系统庄家" : names.getOrDefault(id, "玩家" + id));
                    }
                }
            }
        }
        if (payload.get("queue") instanceof List<?> qList) {
            List<Map<String, Object>> queueProfiles = new ArrayList<>(qList.size());
            for (Object item : qList) {
                if (item instanceof Number n) {
                    long id = n.longValue();
                    queueProfiles.add(Map.of(
                            "uid", id,
                            "nickName", id == SYSTEM_BANKER_UID ? "系统庄家" : names.getOrDefault(id, "玩家" + id)));
                }
            }
            payload.put("queueProfiles", queueProfiles);
        }
    }
}
