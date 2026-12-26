package com.j.joker.controller.common;

import com.j.joker.constants.Constants;
import com.j.joker.operations.PlayerIdentityStore;
import com.j.joker.service.common.UsernameService;
import com.j.joker.utils.InfServerException;
import com.j.joker.vo.response.Response;
import java.util.LinkedHashMap;
import java.util.Map;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/playerUser/username")
public class UsernameController {
    private final UsernameService usernames;
    private final PlayerIdentityStore identities;

    public UsernameController(UsernameService usernames, PlayerIdentityStore identities) {
        this.usernames = usernames;
        this.identities = identities;
    }

    public record Credentials(String username, String password, Integer device, boolean requestRecoveryCode) {}

    public record Change(String username, String oldPassword, String newPassword) {}
    public record Reset(String username, String recoveryCode, String newPassword) {}

    @ModelAttribute
    public void preventCaching(HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
    }

    private Response recovery(String code) {
        var reply = new Response();
        if (code != null) reply.setData(Map.of("recoveryCode",code));
        return reply;
    }

    @PostMapping(value = "/changePassword", consumes = "application/json")
    public Response change(@RequestBody Change input, jakarta.servlet.http.HttpServletRequest request) {
        if (input == null) throw new InfServerException(Constants.RETURN_CODE_FAIL, "参数不能为空");
        if (!com.j.joker.utils.RateLimiter.allow("uname:change", request, input.username(), 20, 8, 60_000L)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "操作过于频繁，请稍后再试");
        }
        return recovery(usernames.change(input.username(),input.oldPassword(),input.newPassword()));
    }

    @PostMapping(value = "/resetPassword", consumes = "application/json")
    public Response reset(@RequestBody Reset input, jakarta.servlet.http.HttpServletRequest request) {
        if (input == null) throw new InfServerException(Constants.RETURN_CODE_FAIL, "参数不能为空");
        if (!com.j.joker.utils.RateLimiter.allow("uname:reset", request, input.username(), 20, 8, 60_000L)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "操作过于频繁，请稍后再试");
        }
        return recovery(usernames.reset(input.username(),input.recoveryCode(),input.newPassword()));
    }

    @PostMapping(value = "/register", consumes = "application/json")
    public Response register(@RequestBody Credentials input, jakarta.servlet.http.HttpServletRequest request) {
        if (input == null) throw new InfServerException(Constants.RETURN_CODE_FAIL, "参数不能为空");
        if (!com.j.joker.utils.RateLimiter.allow("uname:reg", request, input.username(), 15, 5, 60_000L)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "注册过于频繁，请稍后再试");
        }
        return recovery(usernames.register(input.username(),input.password(),input.requestRecoveryCode()));
    }

    @PostMapping(value = "/login", consumes = "application/json")
    public Response login(@RequestBody Credentials input, jakarta.servlet.http.HttpServletRequest request) throws Exception {
        if (input == null) throw new InfServerException(Constants.RETURN_CODE_FAIL, "参数不能为空");
        if (!com.j.joker.utils.RateLimiter.allow("uname:login", request, input.username(), 30, 12, 60_000L)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "登录过于频繁，请稍后再试");
        }
        var login = usernames.login(input.username(),input.password(),input.device()==null ? 3 : input.device(),input.requestRecoveryCode());
        Response response = new Response();
        var data = new LinkedHashMap<String,Object>();
        long uid = login.session().getUserid();
        data.put("userId", uid);
        data.put("token", login.session().getToken());
        data.put("username", input.username().toLowerCase(java.util.Locale.ROOT));
        data.put("hasUsername", true);
        data.put("wechatBound", identities.hasWechatBinding(uid));
        if (login.recoveryCode()!=null) data.put("recoveryCode",login.recoveryCode());
        response.setData(data);
        return response;
    }

    @ExceptionHandler(InfServerException.class)
    public Response failure(InfServerException ex) {
        Response response = new Response();
        response.setReturnCode(Constants.RETURN_CODE_FAIL);
        response.setError(ex.getErrorMsg());
        return response;
    }
}
