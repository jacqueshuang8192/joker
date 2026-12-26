package com.j.joker.service.common;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.j.joker.core.service.BaseService;
import com.j.joker.core.util.ConfigUtil;
import com.j.joker.core.util.RadomUtil;
import com.j.joker.core.util.StringUtil;
import com.j.joker.core.util.emojiFilter;
import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.*;
import com.j.joker.cache.model.*;
import com.j.joker.constants.Constants;
import com.j.joker.controller.playerGroup.ClubConstant;
import com.j.joker.impl.groupgame.GroupGameImpl;
import com.j.joker.interfaces.IGroupGame;
import com.j.joker.ioc.account.AccountOperationService;
import com.j.joker.mapper.*;
import com.j.joker.model.*;
import com.j.joker.service.idGenerate.GenerateIdService;
import com.j.joker.service.player.PlayerService;
import com.j.joker.service.playerGroup.TGroupGameconfigService;
import com.j.joker.service.playerGroup.TGroupPlayerService;
import com.j.joker.service.roomcard.RoomCardService;
import com.j.joker.utils.*;
import com.j.joker.vo.response.Response;
import com.j.joker.vo.response.user.AccountVo;
import com.j.joker.vo.response.user.LoginVo;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class UserService extends BaseService<TUser> {
    @org.springframework.beans.factory.annotation.Value("${JOKER_PURE_JAVA:false}")
    private boolean pureJavaHall;


    private static final String USER_HAS_PAYPASSWORD = "payPassword";
    private static final String GAME_TYPE_KEY = "USERPLAY_TYPE_";
    private static final String GAME_ROUND_KEY = "USERPLAY_ROUND_";
    private static final String GAME_TYPE = "winer_pay";
    private static final String GAME_ROUND = "round";
    private static final String PAY_TYPE = "pay_type";
    private static final String OTHERS = "others";
    private static final String CARD_COUND = "cardCount";
    private static final String GAME_ACTIVITY_KEY_PREFIX = "GAME_ACTIVITY_";

    static Random random = new Random();
    @Autowired
    private TUserMapper userMapper;
//    @Autowired
//    private UpdateByPrimaryKeyMapper<TUser> updateByPrimaryKeyMapper;
    @Autowired
    private CommonCacheController commonCacheController;
    @Autowired
    private LoginCacheController loginCacheController;
    @Autowired
    private PlayerCacheController playerCacheController;
    @Autowired
    private TActivityMapper activityMapper;
    @Autowired
    private TFreeGameActivityMapper freeGameActivityMapper;
    @Autowired
    private TActivityUserMapper activityUserMapper;
    @Autowired
    private TLoginHistoryMapper loginHistoryMapper;
    @Autowired
    private GenerateIdService idService;
    @Autowired
    private TSecUserMapper secUserMapper;
    @Autowired
    private GameCacheController gameCacheController;
    @Autowired
    private BaseCacheController baseCacheController;
    @Autowired
    private PlayerService playerService;
    @Autowired
    private UserCacheController userCacheController;
    @Autowired
    private RoomCardService roomCardService;
    @Autowired
    private FreeGameCacheController freeGameCacheController;
    @Autowired
    private TGiftPointMapper giftPointMapper;
    @Autowired
    private TGiftRoomCardMapper giftRoomCardMapper;
    @Autowired
    private TGroupPlayerService groupPlayerService;
    @Autowired
    private GroupPlayerCacheController groupPlayerCacheController;
    @Autowired
    private TGroupGameconfigService gameconfigService;
    @Autowired
    private TGroupPlayerMapper groupPlayerMapper;
    @Autowired
    private TGameMapper gameMapper;

    @Autowired
    private TPlayerGroupMapper playerGroupMapper;
    @Autowired(required = false)
    private com.j.joker.mapper.TPlayerMapper playerMapper;
    @Autowired
    private TFreeGameTotalMapper freeGameTotalMapper;

    private Map<String, CheckCodeInfo> codeMap = new HashMap<String, CheckCodeInfo>();

    private String generateSixCode() {
        ICache cache = CacheManager.getCache();
        try {
            String result = String.valueOf(100_000 + random.nextInt(900_000));

            int count = 0;
            while (!baseCacheController.insertFreeGameInviteCode(result, cache)) {
                if (count > 15) {
                    return "-1";
                }
                result = String.valueOf(100_000 + random.nextInt(900_000));
                count++;
            }

            return result;
        } catch (Exception e) {
            return "-1";
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public void releaseSixCode(String inviteCode) {
        ICache cache = CacheManager.getCache();
        try {
            baseCacheController.releaseFreeGameInviteCode(inviteCode, cache);
        } catch (Exception e) {

        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    private static final String DUMMY_PHONE_HASH = PhonePasswords.encode("dummy-phone-login-guard");

    /**
     * 用户登录
     *
     * @param phone
     * @param password
     * @return
     * @throws Exception
     */
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public LoginVo login(String phone, String password, String type, Integer device, String nickname,
                         String gender, String photo)
            throws Exception {
        // 先无锁查询并完成高开销 PBKDF2 口令校验，避免未认证请求在校验期间占用 FOR UPDATE 行锁与放大用户枚举
        Long candidateUid = userMapper.findAccountId(phone);
        TUser candidate = candidateUid == null ? null : userMapper.findById(candidateUid);
        String candidateHash = candidate == null ? null : candidate.getPassword();
        if (candidate == null || !PhonePasswords.matches(password, candidateHash)) {
            if (candidate == null || candidateHash == null || !candidateHash.startsWith("{pbkdf2-v1}")) {
                PhonePasswords.matches(password == null ? "" : password, DUMMY_PHONE_HASH);
            }
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "账号或密码错误！");
        }
        Long uid = userMapper.lockAccount(phone);
        TUser user = uid == null ? null : userMapper.findById(uid);
        if (user == null || !java.util.Objects.equals(candidateHash, user.getPassword())) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "账号或密码错误！");
        }
        return finishLogin(user, device, nickname, gender, photo);
    }

    public LoginVo finishLogin(TUser user, Integer device, String nickname, String gender, String photo)
            throws Exception {
        LoginVo vo = new LoginVo();
        ICache cache = null;
        try {
            if (user.getState() ==null || user.getState().equals("0")){
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您好,您的账号已经被封停了,请联系您的代理!!");
            } else if (!user.getState().equalsIgnoreCase(Constants.VALID)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "该用户账号已被封禁！");
            } else {
                cache = CacheManager.getCache();
                if (user.getPassword() == null) {
                    commonCacheController.addUserType(user.getUserid().toString(), user.getType(), cache);
                }

                Date nowDate = new Date();
                vo.setIsFirstLogin(user.getFirstLogin());

                user.setLastLogin(nowDate);
                user.setOnlineStatus(Constants.ON_LINE);
//                user.setFirstLogin(Constants.NO);
                if (StringUtils.isNotBlank(nickname)) {
                    nickname = emojiFilter.emojiChange(nickname);
                    nickname = CommonUtil.filterEmoji(nickname);
                    user.setNickName(nickname);
                }
                if (StringUtils.isNotBlank(gender)) {
                    user.setGender(gender);
                }
                if (StringUtils.isNotBlank(photo)) {
                    user.setSmallIcon(photo);
                }
                TUser update = new TUser();
                update.setUserid(user.getUserid());
                update.setLastLogin(nowDate);
                update.setOnlineStatus(Constants.ON_LINE);
                if (StringUtils.isNotBlank(nickname)) update.setNickName(nickname);
                if (StringUtils.isNotBlank(gender)) update.setGender(gender);
                if (StringUtils.isNotBlank(photo)) update.setSmallIcon(photo);
                userMapper.updateSelective(update);

                String token = loginCacheController.updateToken(user.getUserid()+"", cache);
                vo.setToken(token);
                vo.setUserid(user.getUserid());
                vo.setType(user.getType());
                vo.setReturnCode(Constants.RETURN_CODE_SUCCESS);

                //登录历史
                TLoginHistory loginHistory = new TLoginHistory();
                loginHistory.setId(idService.generateId(TLoginHistory.class.getName()));
                loginHistory.setUserId(user.getUserid());
                loginHistory.setName(user.getNickName());
                loginHistory.setTimestamp(nowDate);
                loginHistory.setDevice(device);
                loginHistoryMapper.insert(loginHistory);

                // 零新表采集最近登录 IP（复用既有 t_player.LastLogonIP / LastLogonDate 供风控同 IP 聚集分析）
                String clientIp = com.j.joker.utils.RateLimiter.currentRequestIp();
                if (playerMapper != null && clientIp != null && !clientIp.isBlank()) {
                    try {
                        com.j.joker.model.TPlayer ipPatch = new com.j.joker.model.TPlayer();
                        ipPatch.setPlayerId(user.getUserid());
                        ipPatch.setLastlogonip(clientIp);
                        ipPatch.setLastlogondate(nowDate);
                        playerMapper.updateSelective(ipPatch);
                    } catch (RuntimeException ignored) {
                        // t_player 扩展行缺失时不阻断正常登录
                    }
                }

//                if (vo.getIsFirstLogin() == 0) {
//                    this.roomCardService.firstLoginSendCard(user.getUserid());
//                    this.roomCardService.firstLoginSendGold(user.getUserid());
//                }

                if (StringUtils.isNotBlank(nickname)) {
                    playerCacheController.updatePlayerField(user.getUserid(), "nickName", nickname, cache);
                }
                if (StringUtils.isNotBlank(gender)) {
                    playerCacheController.updatePlayerField(user.getUserid(), "sex", gender, cache);
                }
                if (StringUtils.isNotBlank(photo)) {
                    playerCacheController.updatePlayerField(user.getUserid(), "photoUrl", photo, cache);
                }

            }
        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
        return vo;
    }


    public Response userFirstLoginSentCard(Long userId) throws Exception {
        ICache cache = null;
        Response response = null;
        try {
            response = new Response();
            cache = CacheManager.getCache();
            Integer isFirstLogin = userCacheController.getIsFirstLogin(userId, cache);
            if (isFirstLogin == 0) {
                String card =  roomCardService.firstLoginSendCard(userId);
//                String gold =  roomCardService.firstLoginSendGold(userId);
                String gold =  "0";
                userCacheController.setFirstLogin(userId,cache);
//                TUser tUser = new TUser();
//                tUser.setUserid(userId);
//                tUser.setFirstLogin(1);
//                userMapper.update(tUser, false);
                userMapper.updateUserFirstLoginStatus(userId);
                userMapper.insertTplayerShareGiftRecord(userId,card,gold,Constants.giftTypeFirstLogin);
                response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
                response.setData("领取成功!!");
                return response;
            }else {
                response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
                response.setData("您已经领取过了哦!!");
                return response;
            }

        }catch (Exception e) {
            System.out.println(e.getMessage());
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"领取失败!!");
        }finally {
            CacheManager.releaseCache(cache);
        }
    }

    public CacheUserProfile getUserInfo(Long userId, String type) throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            if (StringUtils.isBlank(type)) {
                type = commonCacheController.queryUserTypeByUserId(userId.toString(), cache);
            }
            if (type.equalsIgnoreCase(Constants.USER_TYPE_C)) {
//                return compereService.getCompereInfoById(userId.toString());
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "用户类型错误");
            } else if (type.equalsIgnoreCase(Constants.USER_TYPE_P)) {
                return playerService.getPlayerInfoById(userId.toString());
            } else {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "用户类型错误");
            }
        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    /**
     * 根据ID查找用户
     *
     * @param userid
     * @return
     */
    public TUser findUserById(Long userid) {
        return userMapper.findById(userid);
    }

    public String getRandomCode(String phone) throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            String code = RadomUtil.getCharAndNumr(6, Constants.RADOM_OUT_NUM).toUpperCase();
            SendSmsUtil.sendSms(phone, code);
            CheckCodeInfo checkCodeInfo = new CheckCodeInfo(System.currentTimeMillis(), code, phone);
            commonCacheController.setRandomCode(checkCodeInfo, cache);
            return code;
        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public TUser findUserByPhone(String phone) {
        TUser user = new TUser();
        user.setPhone(phone);
        return userMapper.selectOne(user);
    }

    /**
     * 更新用户密码
     *
     * @param phone
     * @param password
     * @return
     * @throws Exception
     */
    public boolean updateUserPassword(String phone, String password) throws Exception {
        TUser user = new TUser();
        user.setPhone(phone);
        user = userMapper.selectOne(user);
        if (user == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "用户不存在！");
        }
        user.setPassword(password);
//        int affectedRow = updateByPrimaryKeyMapper.update(user, false);
        int affectedRow = 0;
        if (affectedRow > 0) {
            return false;
        }
        return false;
    }


    /**
     * 校验code是否有效
     *
     * @param phone
     * @param code
     * @param minutes
     * @return
     */
    public boolean isCodeValid(String phone, String code, int minutes) throws Exception {
        ICache cache = CacheManager.getCache();
        try {
            CheckCodeInfo vo = commonCacheController.getRandomCode(phone, cache);
            if (vo == null) {
                return false;
            }
            if (!isCodeInTime(vo, minutes)) {
                return false;
            }
            if (!code.equalsIgnoreCase(vo.getCode())) {
                return false;
            }
            return true;
        } catch (Exception e) {
            throw e;
        } finally {
            CacheManager.releaseCache(cache);
        }

    }

    /**
     * 校验code是否超时
     *
     * @param vo
     * @param minutes
     * @return
     */
    private boolean isCodeInTime(CheckCodeInfo vo, int minutes) {
        long curTime = System.currentTimeMillis();
        long origineTime = vo.getTimestamp();
        int seconds = minutes * 60;
        int duration = (int) ((curTime - origineTime) / 1000);
        if (duration > seconds) {
            return false;
        }
        return true;
    }

    public Object createFreeGame(String userId, String phone, int coins, String gameId, int level, int minutes, String type,
                                 int oriCoins, String name) throws Exception {
        ICache cache = CacheManager.getCache();

        String inviteCode = null;
        try {
            TGame g = baseCacheController.queryGameById(Long.parseLong(gameId), cache);

            if (g == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "游戏不存在");
            }

            if (gameCacheController.isExistFreeGameCreatedByUserId(userId, cache)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局资源还未释放，请稍后再试");
            }
            TGroupGame gg = baseCacheController.queryGroupGameByGameIdAndLevel(Long.parseLong(gameId), level, cache);

            if (gg == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局配置异常");
            }

            inviteCode = generateSixCode();

            if ("-1".equals(inviteCode)) {
                throw new InfServerException(Constants.RETURN_CODE_OBJECT_NOT_FOUND_ERROR, "组局资源不足，请稍后再试");
            }

            TActivity t = new TActivity();
            t.setCreateDate(new Date());
            t.setStartDate(t.getCreateDate());
            t.setOwnerId(Long.parseLong(userId));
            t.setType("1");
            t.setActivityName(name);
            t.setStatus((short) 0);

            activityMapper.insertActivity(t);

            TFreeGameActivity m = new TFreeGameActivity();
            m.setActivityId(t.getActivityId());
            m.setCoins(coins);
            m.setGameId(Long.parseLong(gameId));
            m.setMinutes(minutes);
            m.setInviteCode(inviteCode);
            m.setLevel(level);

            freeGameActivityMapper.insert(m);

            TActivityUser u = new TActivityUser();
            u.setActivityId(t.getActivityId());
            u.setUserid(Long.parseLong(userId));
            u.setStatus((short) 1);
            activityUserMapper.insert(u);

            String chatRoomId = "";

            int tid = GameServerUtil.invokeCreateTable(Long.parseLong(userId), coins, oriCoins, "", "", inviteCode,
                    t.getActivityId() + "", minutes * 60, gg.getIp(), gg.getPort(), gg.getLevel(), gg.getLevel());

            if (tid >= 0) {
                return commonCacheController.createFreeGameActivity(m, t, g.getCode(), tid, inviteCode, oriCoins, type, chatRoomId,
                        cache);
            } else if (tid == -1) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "创建组局的筹码与请求的不符");
            } else if (tid == -2) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "创建桌子与此分配房间服务器level不同");
            } else if (tid == -3) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "兑换筹码失败");
            } else if (tid == -4) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "此用户已经创建桌子");
            } else {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "创建游戏桌失败");
            }
        } catch (Exception e) {
            if (inviteCode != null) {
                baseCacheController.releaseFreeGameInviteCode(inviteCode, cache);
            }

            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public void closeFreeGame(String inviteCode, String gameActivityId, String rounds) throws Exception {
        ICache cache = CacheManager.getCache();

        try {
            if (!StringUtils.isBlank(rounds) && !StringUtils.isBlank(gameActivityId)) {
                TFreeGameActivity ga = new TFreeGameActivity();
                ga.setActivityId(Long.parseLong(gameActivityId));
                ga.setCount(Integer.parseInt(rounds));

                freeGameActivityMapper.updateSelective(ga);
            }

            CacheGameActivity activity = commonCacheController.queryGameActivity(inviteCode, cache);

            if (activity == null) {
                return;
            }

            TGroupGame gg = baseCacheController.queryGroupGameByGameIdAndLevel(Long.parseLong(activity.getGameId()), activity.getLevel(), cache);

            if (gg == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局配置异常，请联系管理员");
            }

            Long activityId = Long.parseLong(activity.getGameActivityId());

            TActivity t = new TActivity();
            t.setActivityId(activityId);
            t.setStatus((short) 2);
            t.setEndDate(new Date());
            activityMapper.updateSelective(t);

            commonCacheController.closeFreeGame(inviteCode, cache);
            freeGameCacheController.delGroupGameStatus(Long.parseLong(activity.getCreatorId()), activityId, cache);
            String key = "GROUP_GAME_MAX_PLAYER_KEY_";
            cache.hdel(key,activityId.toString());
            releaseSixCode(inviteCode);
            freeGameCacheController.delWaitCloseGroup(activityId, cache);
        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public void startFreeGame(String inviteCode) throws Exception {
        ICache cache = CacheManager.getCache();

        try {
            String activityId = commonCacheController.startFreeGame(inviteCode, cache);

            TActivity t = new TActivity();
            t.setActivityId(Long.parseLong(activityId));
            t.setStatus((short) 1);

            activityMapper.updateSelective(t);
        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public Object joinFreeGame(String userId, String invitationCode, String activityId, Integer level,Integer configId,Integer isWatch) throws Exception {
        ICache cache = CacheManager.getCache();

        try {
            CacheGameActivity activity = commonCacheController.queryGameActivity(invitationCode, cache);
            if (activity == null) {
                throw new InfServerException(Constants.RETURN_CODE_OBJECT_NOT_FOUND_ERROR, "组局不存在");
            }

            if (activityId != null && !activityId.equals(activity.getGameActivityId())) {
                throw new InfServerException(Constants.RETURN_CODE_OBJECT_NOT_FOUND_ERROR, "组局不存在");
            }

            boolean niuniu = Integer.valueOf(302).equals(activity.getLevel());
            if (niuniu && !Integer.valueOf(1).equals(isWatch) && !Integer.valueOf(0).equals(isWatch)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "入房身份无效");
            }
            //非群内会员不允许加入
            String groupId = cache.hget(GAME_ROUND_KEY + activity.getGameActivityId(), "groupId");
            boolean flag = true;
            String feiqunchengyuanjiaru = ConfigUtil.get("feiqunchengyuanjiaru");
            if  (StringUtil.isNotEmpty(groupId) && "1".equals(feiqunchengyuanjiaru)) {
//                JSONObject jsonObject = groupPlayerService.selectGroupPlayer(Integer.parseInt(groupId), null);
//                JSONArray players = jsonObject.getJSONArray("players");
//                for (int i = 0 ; i < players.size() ; i++) {
//                    JSONObject jsonObject1 = players.getJSONObject(i);
//                    if (userId.equals(jsonObject1.getString("userId"))) {
//                        flag = false;
//                        break;
//                    }
//                }
                TPlayerGroup tpg = playerGroupMapper.selectByPlayerIdAndGroupId(Integer.parseInt(userId), Integer.parseInt(groupId));
                if (tpg != null) {
                    flag = false;
                }
            }
            if (StringUtil.isNotEmpty(groupId) && flag  && "1".equals(feiqunchengyuanjiaru)) {
                throw new InfServerException(Constants.RETURN_CODE_OBJECT_NOT_FOUND_ERROR, "您不是联盟的会员,不可加入房间,请先加入联盟!!");
            }

            //积分不足,不能加入桌子
            if (StringUtil.isNotEmpty(groupId)) {
                TActivity tActivity = activityMapper.findById(Long.parseLong(activity.getGameActivityId()));

                if (!StringUtil.isEmpty(tActivity) && "1".equals(isWatch+"")) {
                    Long gid = tActivity.getGameId() != null
                            ? tActivity.getGameId()
                            : Long.parseLong(tActivity.getLevel() + "");
                    TGame g = baseCacheController.queryGameById(gid, cache);
                    if (g == null && tActivity.getLevel() != null) {
                        g = gameMapper.selectGameByLevel(tActivity.getLevel());
                    }
                    if (g == null) {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局游戏配置异常...");
                    }
                    String gameConfig = tActivity.getGameJson();
                    JSONObject gameConfigJson = JSONObject.parseObject(gameConfig);
                    if (!StringUtil.isEmpty(gameConfigJson) && g.getIsGold() == Constants.CLUD_ROOM) {
                        String json = gameConfigJson.getString("json");
                        JSONObject gameJ = JSONObject.parseObject(json);
                        if (!StringUtil.isEmpty(gameJ)) {
                            Integer joinGamePoint = gameJ.getInteger("joinGamePoint");
                            if (!StringUtil.isEmpty(joinGamePoint)) {
                                Double playerCoins = groupPlayerCacheController.queryClubPoint(Integer.parseInt(groupId), Integer.parseInt(userId), null);
                                if (joinGamePoint > playerCoins ) {
                                    throw new InfServerException(Constants.RETURN_CODE_OBJECT_NOT_FOUND_ERROR, "积分不足，请联系群主！！");
                                }
                            }
                        }
                    }
                }
            }

            //预警分受限
            if (!StringUtil.isEmpty(groupId) ) {
                boolean isNotOk = groupPlayerCacheController.isSurpassThresholdValue(cache, Integer.parseInt(groupId), Integer.parseInt(userId));
                if (isNotOk ) {
                    throw new InfServerException(Constants.RETURN_CODE_OBJECT_NOT_FOUND_ERROR, "请联系上级,池子不足...");
                }
            }

            String paytype = cache.hget(GAME_ROUND_KEY + activity.getGameActivityId(), PAY_TYPE);
            String others = cache.hget(GAME_ROUND_KEY + activity.getGameActivityId(), OTHERS);
            String creatorId = cache.hget(GAME_ACTIVITY_KEY_PREFIX + invitationCode, "creatorId");
            if (paytype!=null && paytype.equals("AA")) {
                Integer cardCounts = baseCacheController.queryPlayerRoomCard(Long.parseLong(userId));
                String cardsRaw = cache.hget(GAME_ROUND_KEY + activity.getGameActivityId(), CARD_COUND);
                int requiredCards = 0;
                if (cardsRaw != null && !cardsRaw.isBlank()) {
                    try {
                        requiredCards = Integer.parseInt(cardsRaw.trim());
                    } catch (NumberFormatException ignored) {
                        requiredCards = 0;
                    }
                }
                if (!userId.equals(creatorId)) {
                    if (cardCounts < requiredCards) {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "房卡不足,无法加入");
                    }
                }else if ("0".equals(others)) {
                    if (cardCounts < requiredCards) {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "房卡不足,无法加入");
                    }
                }
			}

			String discription = freeGameCacheController.queryFreeGameActivityDiscription(Long.parseLong(activity.getGameActivityId()), cache);


            activity.setActivityDiscription(discription);
            activity.setLevel(activity.getLevel());
            activity.setPassWord(null);
            if (niuniu) {
                String session = "TOKEN_" + userId;
                String mode = "douniuWatch:" + activity.getGameActivityId();
                if (Integer.valueOf(0).equals(isWatch)) {
                    Integer club = activityMapper.watchingClub(Long.valueOf(userId), Long.valueOf(activity.getGameActivityId()));
                    if (club == null || club <= 0) {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "只有本联盟的盟主可以观战");
                    }
                    cache.hset(session, mode, club.toString());
                } else {
                    cache.hdel(session, mode);
                }
                if (pureJavaHall) {
                    String token = cache.hget(session, "token");
                    if (token != null) cache.hset(session, "douniuJoin:" + activity.getGameActivityId(),
                            token + ":" + activity.getTableId());
                }
            }
            activity.setIsWatch(isWatch);
            return activity;
        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public void exitFreeGame(String userId, String type, String inviteCode) throws Exception {
        ICache cache = CacheManager.getCache();
        try {
            CacheGameActivity activity = commonCacheController.queryGameActivity(inviteCode, cache);

            if (activity == null) {
                return;
            }

            CacheUserProfile userProfile;

            if ("C".equals(type)) {
            } else {
                userProfile = playerCacheController.queryPlayerDetail(Long.parseLong(userId), cache, false, false);
            }

            TActivityUser u = new TActivityUser();
            u.setActivityId(Long.parseLong(activity.getGameActivityId()));
            u.setUserid(Long.parseLong(userId));
            u.setStatus((short) 0);
            activityUserMapper.updateSelective(u);

        } catch (Exception e) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "退出异常");
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public void exitFreeGameByDbDateAndGame(Integer table_id,String userId,String activityId) throws Exception {
        ICache cache = CacheManager.getCache();
        try {

            //通知游戏服已经踢了某个人了
            TActivity t = new TActivity();
            t.setActivityId(Long.parseLong(activityId));
            t = activityMapper.selectOne(t);
            if (t == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局不存在");
            }
            if (t.getGameId() == null || t.getLevel() == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局配置错误");
            }
            TGroupGame gg = baseCacheController.queryGroupGameByGameIdAndLevel(t.getGameId(), t.getLevel(), cache);

            if (gg == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局配置异常");
            }

            TActivityUser u = new TActivityUser();
            u.setActivityId(Long.parseLong(activityId));
            u.setUserid(Long.parseLong(userId));
            u.setStatus((short) 0);
            activityUserMapper.updateSelective(u);



            byte[] protocolNo = new byte[2];
            protocolNo[0] = (byte) 0x12;
            protocolNo[1] = (byte) 0x0A;



            IGroupGame gameService = new GroupGameImpl(gg.getIp(), gg.getPort(), protocolNo);
            int result = gameService.exitFreeGameByDbDateAndGame(table_id,userId, activityId);
            String key = "FREE_GAME_ACTIVITY_PLAYER_COUNT";
            String count = cache.hget(key, activityId);
            cache.hset(key,activityId,(Integer.parseInt(count)-1)+"");
            if (result != 0) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "踢人或者中途退出失败");
            }

        } catch (Exception e) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "退出异常");
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public void invitePlayerForFreeGame(String invitationCode, List<String> phones) throws Exception {
        ICache cache = CacheManager.getCache();

        try {
            CacheGameActivity activity = commonCacheController.queryGameActivity(invitationCode, cache);

            if (activity == null) {
                throw new InfServerException();
            }

        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public AccountVo viewAccount(String userId) throws Exception {
        AccountVo accountVo = new AccountVo();
        String json = new AccountOperationService().invokeQuery(Long.parseLong(userId));

        if (StringUtils.isEmpty(json)) {
            throw new InfServerException(Constants.RETURN_CODE_ACCOUNT_ERROR, "接口返回为空");
        }

        JSONObject obj = JSONObject.parseObject(json);

        if (obj != null) {
            if (obj.containsKey("coinAmount") && StringUtils.isNotBlank(obj.getString("coinAmount"))) {
                accountVo.setCoinAmount(Long.parseLong(obj.getString("coinAmount")));
            } else {
                throw new InfServerException(Constants.RETURN_CODE_ACCOUNT_ERROR, "接口返回宝贝币为空");
            }

            if (obj.containsKey("jewelAmount") && StringUtils.isNotBlank(obj.getString("jewelAmount"))) {
                accountVo.setJewelAmount(Long.parseLong(obj.getString("jewelAmount")));
            } else {
                throw new InfServerException(Constants.RETURN_CODE_ACCOUNT_ERROR, "接口返回房卡为空");
            }
        }
        return accountVo;
    }

    /**
     * 兑换房卡
     *
     * @throws Exception
     */
    public AccountVo exchangeDiamond(String userId, Long coinAmount, Long jewelAmount) throws Exception {
        if (coinAmount == null || jewelAmount == null || coinAmount <= 0 || jewelAmount <= 0
                || coinAmount > Integer.MAX_VALUE || jewelAmount > Integer.MAX_VALUE) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "兑换参数必须为正整数");
        }
        ICache cache = null;
        try {
            AccountVo accountVo = new AccountVo();
            int coinAmountRemain = 0;
            int jewelAmountRemain = 0;

            String json = GameServerUtil.invokeQuery(Long.parseLong(userId));

            if (StringUtils.isEmpty(json)) {
                throw new InfServerException(Constants.RETURN_CODE_ACCOUNT_ERROR, "接口返回为空");
            }

            JSONObject obj = JSONObject.parseObject(json);

            if (obj != null) {
                if (obj.containsKey("coinAmount") && StringUtils.isNotBlank(obj.getString("coinAmount"))) {
                    coinAmountRemain = Integer.parseInt(obj.getString("coinAmount"));
                } else {
                    throw new InfServerException(Constants.RETURN_CODE_ACCOUNT_ERROR, "接口返回宝贝币为空");
                }

                if (obj.containsKey("jewelAmount") && StringUtils.isNotBlank(obj.getString("jewelAmount"))) {
                    jewelAmountRemain = Integer.parseInt(obj.getString("jewelAmount"));
                } else {
                    throw new InfServerException(Constants.RETURN_CODE_ACCOUNT_ERROR, "接口返回房卡为空");
                }
            }

            if (coinAmountRemain >= coinAmount) {
                /**
                 * 验证兑换比例
                 */
                cache = CacheManager.getCache();
                String coinExchangeRatio = baseCacheController.queryConfig(Constants.COIN_EXCHANGE_RATIO, cache);
                if (StringUtils.isNotBlank(coinExchangeRatio)) {
                    long ratio = Long.parseLong(coinExchangeRatio.trim());
                    if (ratio <= 0 || coinAmount % jewelAmount != 0 || coinAmount / jewelAmount != ratio) {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "宝贝币兑换房卡比例错误");
                    }
                }
                Long uId = Long.parseLong(userId);

                // 更新宝贝币
                if (GameServerUtil.invokeUpdateCoin(uId, -coinAmount.intValue())) {
                    // 更新房卡
                    if (GameServerUtil.invokeUpdateJewel(uId, +jewelAmount.intValue())) {
                        accountVo.setCoinAmount(coinAmountRemain - coinAmount);
                        accountVo.setJewelAmount(jewelAmountRemain + jewelAmount);

                    } else {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "更新账户房卡失败");
                    }
                } else {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "更新账户宝贝币失败");
                }
            } else {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "账户宝贝币余额不足");
            }

            return accountVo;
        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    /**
     * 根据用户ID查询游戏段位
     *
     * @param userId
     * @return
     */

    public List<FreeGameActivityInfo> viewReganizeGames(String userId) throws Exception {
        ICache cache = CacheManager.getCache();
        List<FreeGameActivityInfo> infos = null;
        try {

            //String hget = cache.hget(Constants.USER_GAME_STATES, userId);
            //if (hget == null || "".equals(hget)) {
                infos = freeGameActivityMapper.queryFreeGameRecord(Long.parseLong(userId));
                return infos;
            //}else {
            //    //房卡场的返回方式
            //    String[] sp = hget.split("_");
            //    FreeGameActivityInfo fga = new FreeGameActivityInfo();
            //    fga.setUserId(Long.parseLong(userId));
            //    fga.setLevel(Integer.parseInt(sp[0]));
            //    fga.setTid(Long.parseLong(sp[1]));
            //    infos = new ArrayList<FreeGameActivityInfo>();
            //    infos.add(fga);
            //    return infos;
            //}
        }catch(Exception e) {
            throw e;
        } finally {
            CacheManager.releaseCache(cache);
        }
    }

    /**
     * 俱乐部里面的东西 uid_level_tid_activityId
     * @param playerId
     * @return
     * @throws Exception
     */
    public Map<String,String> queryUserGameStatus(String playerId) throws Exception {
        ICache cache = null;

        Map<String,String> map = new HashMap<String, String>();
        try {
            cache = CacheManager.getCache();
            String hget = cache.hget(Constants.USER_GAME_STATUS, playerId);
            if (hget == null || "".equals(hget)) {
                return map;
            }else {
                //房卡场的返回方式

                String[] sp = hget.split("_");
                if (sp.length < 2) {
                    return map;
                }
                map.put("userId",playerId);
                map.put("level",sp[0]);
                map.put("tid",sp[1]);
                //如果有第三个才添加
                if(sp.length == 3) {
                    TActivity activity = activityMapper.findById(Long.parseLong(sp[2]));
                    if (!StringUtil.isEmpty(activity)) {
                        Integer groupId = activity.getGroupId();
                        map.put("groupId",groupId+"");
                        map.put("activityId",activity.getActivityId()+"");

                        if (!StringUtil.isEmpty(groupId)) {
                            TGroupPlayer tGroupPlayer = groupPlayerMapper.findById(groupId);
                            if (!StringUtil.isEmpty(tGroupPlayer) && !StringUtil.isEmpty(tGroupPlayer.getConfig())) {
                                try {
                                    JSONObject jsonObject = JSONObject.parseObject(tGroupPlayer.getConfig());
                                    if (jsonObject != null) {
                                        map.put(ClubConstant.is_chat, jsonObject.getString(ClubConstant.is_chat));
                                    }
                                } catch (Exception ignored) {
                                }
                            }
                        }
                    }
                }

            }

            //String hget = cache.hget(Constants.USER_GAME_STATES, userId);
            //if (hget == null || "".equals(hget)) {
            //}else {
            //    //房卡场的返回方式
            //    String[] sp = hget.split("_");
            //    FreeGameActivityInfo fga = new FreeGameActivityInfo();
            //    fga.setUserId(Long.parseLong(userId));
            //    fga.setLevel(Integer.parseInt(sp[0]));
            //    fga.setTid(Long.parseLong(sp[1]));
            //    infos = new ArrayList<FreeGameActivityInfo>();
            //    infos.add(fga);
            //    return infos;
            //
        }catch (Exception e ) {
            throw e;
        }finally {
            CacheManager.releaseCache(cache);
        }
        return map;
    }

    public List<FreeGameActivityInfo> viewOwnReganizeGames(String userId) throws Exception {
        return freeGameActivityMapper.queryOwnFreeGameRecord(Long.parseLong(userId));
    }

    public List<CacheGameActivityPlayer> viewReganizeGameUsers(String activityId) throws Exception {
        return activityUserMapper.queryFreeGamePlayers(Long.parseLong(activityId));
    }

    public String varifyPhones(String phones) throws Exception {
        ICache cache = CacheManager.getCache();

        try {
            return commonCacheController.varifyPhones(phones, cache);
        } catch (Exception e) {
            throw e;
        } finally {
            CacheManager.releaseCache(cache);
        }
    }

    public void varifyIdentity(String userId,String name,String identity) throws Exception {
        ICache cache = CacheManager.getCache();

        try {
        	String identityNumber = userMapper.selectIdentity(userId);
        	if (identityNumber!=null) {
        		throw new InfServerException(Constants.RETURN_CODE_FAIL, "该用户已认证");
			}else{
				boolean mark = IDCardUtil.isIDCard(identity);
				if (mark) {
					boolean names = IDCardUtil.isChineseName(name);
					if (names) {
						userMapper.updateIdentity(userId,name,identity);
					}else{
						throw new InfServerException(Constants.RETURN_CODE_FAIL, "请输入正确的姓名");
					}

				}else {
					throw new InfServerException(Constants.RETURN_CODE_FAIL, "请输入正确的身份证");
				}
			}

        } catch (Exception e) {
            throw e;
        } finally {
            CacheManager.releaseCache(cache);
        }
    }

    public boolean isPhoneExist(String phone) throws Exception {
        return UserUtil.isUserExistedInDatabase(userMapper, phone);
    }


    /**
     * 通过用户id获取用户任务列表
     *
     * @param userId
     * @return
     * @throws Exception
     */

    /**
     * 通过主播ID找到主播对应的运营商
     *
     * @throws Exception
     */
    public TSecUser findOperatorByAgent(TSecUser agent) throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            while (agent.getParentId() != null && !agent.getUserid().equals(agent.getParentId())) {
                Long parentId = agent.getParentId();
                agent = secUserMapper.findById(parentId);
            }
            return agent;
        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    /**
     * 上传图片视频文字
     *
     * @param userId
     * @param text
     * @param photos
     */

    /**
     * 设置支付密码
     *
     * @param userId
     */
//    public void setPayPassword(Long userId, String payPassword, String userType) throws Exception {
//        TUser user = new TUser();
//        user.setUserid(userId);
//        user.setPayPassword(payPassword);
//        if (userMapper.updateSelective(user) > 0) {
//            if (userType.equalsIgnoreCase(Constants.USER_TYPE_P)) {
//                ICache cache = null;
//                try {
//                    cache = CacheManager.getCache();
//                    CachePlayerProfile playerProfile = playerCacheController.queryPlayerDetail(userId, cache, false, false);
//                    playerProfile.setHasPayPassword(true);
//                    playerCacheController.updatePlayerDetail(playerProfile, cache);
//                } catch (Exception e) {
//                    throw e;
//                } finally {
//                    if (cache != null) {
//                        CacheManager.releaseCache(cache);
//                    }
//                }
//
//            } else {
//                ICache cache = null;
//                try {
//                    cache = CacheManager.getCache();
////                    compereCacheController.updateCompereDetailField(userId, USER_HAS_PAYPASSWORD, "true", cache);
//                } catch (Exception e) {
//                    throw e;
//                } finally {
//                    if (cache != null) {
//                        CacheManager.releaseCache(cache);
//                    }
//                }
//            }
//        }
//    }
//
//    /**
//     * 修改支付密码
//     *
//     * @param userId
//     * @param oldPayPassword
//     * @throws Exception
//     */
//    public void modifyPayPassword(Long userId, String oldPayPassword) throws Exception {
//        TUser user = userMapper.findById(userId);
//        if (user == null) {
//            throw new InfServerException(Constants.RETURN_CODE_FAIL, "用户不存在！");
//        }
//        if (!oldPayPassword.equals(user.getPayPassword())) {
//            throw new InfServerException(Constants.RETURN_CODE_FAIL, "支付密码错误！");
//        }
//    }


    public Integer increaseJewel(Long userId, Integer amount) throws Exception {
        if (userId == null || amount == null || amount == 0) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "房卡变更参数无效");
        }
        if (amount < 0) {
            AccountVo vo = viewAccount(userId.toString());
            long jewelAmount = vo == null || vo.getJewelAmount() == null ? 0L : vo.getJewelAmount();
            if (jewelAmount < -(long) amount) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "余额不足");
            }
        }
        GameServerUtil.invokeUpdateJewel(userId, amount);
        return GameServerUtil.queryJewelAmount(userId);
    }

    public Map<String, CheckCodeInfo> getCodeMap() {
        return codeMap;
    }

    public void setCodeMap(Map<String, CheckCodeInfo> codeMap) {
        this.codeMap = codeMap;
    }

    /**
     * 验证房卡server是否有该用户的信息并做处理
     *
     * @param userId 用户ID
     */

    /**
     * 查找用户
     *
     * @param condition
     * @return
     */
    public List<CacheUserListProfile> findUser(String condition) {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            List<CacheUserListProfile> users = userMapper.queryUserByPhoneOrNickName(condition);
            for (CacheUserListProfile user : users) {
                if (user.getType().equalsIgnoreCase(Constants.USER_TYPE_C)) {
//                    CacheCompereProfile compere = compereCacheController.getCompereDetail(user.getUserId(), cache, false, false);
//                    user.setCityId(compere.getCityId());
//                    user.setCity(compere.getCity());
                } else if (user.getType().equalsIgnoreCase(Constants.USER_TYPE_P)) {
                    CachePlayerProfile player = playerCacheController.queryPlayerDetail(Long.parseLong(user.getUserId()), cache, false, false);
                    user.setCityId(player.getCityId());
                    user.setCity(player.getCity());
                }
            }
            return users;
        } catch (Exception e) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, e.getMessage());
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public String queryToken(String phone, String oldToken) throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            return loginCacheController.queryToken(phone, oldToken, cache);
        } catch (InfServerException ie) {
            throw ie;
        } catch (Exception e) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, e.getMessage());
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public JSONObject isFirstCharged(Long userId) throws Exception {
        ICache cache = null;
        JSONObject result = new JSONObject();
        try {
            cache = CacheManager.getCache();
            Integer isFirstCharged = userCacheController.isFirstCharged(userId, cache);
            result.put("isFirstCharged", isFirstCharged);
            return result;
        } catch (InfServerException ie) {
            throw ie;
        } catch (Exception e) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, e.getMessage());
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    /**
     * 查看积分是否足够（合并主账本 t_free_game_total 与待迁移旧字段 t_user.point）
     * @param userId
     * @param point
     */
    public void isHavingPoint(Long userId, Integer point) {
        if (userId == null || userId <= 0 || point == null || point < 0) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "请输入有效的积分参数");
        }
        TUser user = userMapper.findById(userId);
        long legacy = (user == null || user.getPoint() == null) ? 0L : Math.max(0, user.getPoint());
        TFreeGameTotal total = freeGameTotalMapper.querytotal(userId);
        long ledger = total == null ? 0L : Math.max(0, total.getTotal());
        if (legacy + ledger < point) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"您的积分不够哦");
        }
    }

    /** 在已持有 t_user 行锁的事务内将旧字段 t_user.point 一次性并入 t_free_game_total 并清零。 */
    private int ensurePointLedgerMigrated(TUser lockedUser) {
        long uid = lockedUser.getUserid();
        TFreeGameTotal row = freeGameTotalMapper.querytotal(uid);
        int legacy = lockedUser.getPoint() == null ? 0 : Math.max(0, lockedUser.getPoint());
        if (legacy > 0) {
            if (row == null) {
                TFreeGameTotal created = new TFreeGameTotal();
                created.setUserId(uid);
                created.setWin(0);
                created.setScore(0);
                created.setDraw(0);
                created.setLose(0);
                created.setTotal(legacy);
                freeGameTotalMapper.insert(created);
            } else {
                freeGameTotalMapper.updateTotal(0, 0, 0, legacy, uid);
            }
            TUser zero = new TUser();
            zero.setUserid(uid);
            zero.setPoint(0);
            userMapper.updateSelective(zero);
            row = freeGameTotalMapper.querytotal(uid);
        }
        return row == null ? 0 : row.getTotal();
    }

    public void isHavingRoomCard(Long userId, Integer roomCard) {
        if (userId == null || userId <= 0 || roomCard == null || roomCard < 0) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "请输入有效的房卡参数");
        }
        Integer cards = baseCacheController.queryPlayerRoomCard(userId);
        int current = cards == null ? 0 : cards;
        if (current < roomCard) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"您的房卡不够哦");
        }
    }

    /**
     * 积分足够,进行积分赠送操作（统一基于 t_free_game_total 账本原子划转，杜绝旧字段双花）
     * @param userId
     * @param toUserId
     * @param point
     * @return 是否积分赠送成功
     */
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public Integer changePoints(Long userId, Long toUserId, Integer point) throws Exception {
        if (userId == null || toUserId == null || userId <= 0 || toUserId <= 0
                || point == null || point <= 0 || Objects.equals(userId, toUserId)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "请输入有效的积分赠送参数");
        }
        Long lockedFirst = userMapper.lockUser(Math.min(userId, toUserId));
        Long lockedSecond = userMapper.lockUser(Math.max(userId, toUserId));
        if (lockedFirst == null || lockedSecond == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"您输入的用户不存在");
        }
        TUser user1 = userMapper.findById(userId);
        TUser user2 = userMapper.findById(toUserId);
        if (user1 == null || user2 == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"您输入的用户不存在");
        }
        List<FreeGameActivityInfo> list = this.viewReganizeGames(userId.toString());
        if (list != null && !list.isEmpty()) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"该用户正在游戏中,请在游戏结束后再进行兑换!!");
        }
        int senderPoints = ensurePointLedgerMigrated(user1);
        int receiverPoints = ensurePointLedgerMigrated(user2);
        if (senderPoints < point) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"您的积分不够哦");
        }
        int currentPoint = Math.subtractExact(senderPoints, point);
        int currentPonint2 = Math.addExact(receiverPoints, point);
        if (freeGameTotalMapper.spend(userId, point) != 1) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"您的积分不够哦");
        }
        TFreeGameTotal receiverRow = freeGameTotalMapper.querytotal(toUserId);
        if (receiverRow == null) {
            TFreeGameTotal created = new TFreeGameTotal();
            created.setUserId(toUserId);
            created.setWin(0);
            created.setScore(0);
            created.setDraw(0);
            created.setLose(0);
            created.setTotal(point);
            freeGameTotalMapper.insert(created);
        } else {
            freeGameTotalMapper.updateTotal(0, 0, 0, point, toUserId);
        }

        //保存到赠送数据到数据库
        TGiftPoint tGiftPoint = new TGiftPoint();
        tGiftPoint.setUserId(userId);
        tGiftPoint.setToUserId(toUserId);
        tGiftPoint.setPoint(point);
        tGiftPoint.setUserPoint(currentPoint);
        tGiftPoint.setToUserPoint(currentPonint2);
        giftPointMapper.insert(tGiftPoint);
        return currentPoint;
    }

    /**
     * 赠送房卡
     * @param userId
     * @param toUserId
     * @param roomCard
     * @return
     */

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public Integer changeRoomcard(Long userId, Long toUserId, Integer roomCard) {
        if (userId == null || toUserId == null || userId <= 0 || toUserId <= 0
                || roomCard == null || roomCard <= 0 || Objects.equals(userId, toUserId)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "请输入有效的房卡赠送数量");
        }
        Long lockedFirst = userMapper.lockUser(Math.min(userId, toUserId));
        Long lockedSecond = userMapper.lockUser(Math.max(userId, toUserId));
        if (lockedFirst == null || lockedSecond == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"您输入的用户不存在");
        }
        TUser user1 = userMapper.findById(userId);
        TUser user2 = userMapper.findById(toUserId);
        if (user1 == null || user2 == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"您输入的用户不存在");
        }
        int[] after = baseCacheController.transferRoomCard(userId, toUserId, roomCard);
        int currentPoint = after[0];
        int currentPonint2 = after[1];

        //保存到赠送数据到数据库
        TGiftRoomCard tGiftPoint = new TGiftRoomCard();
        tGiftPoint.setUserId(userId);
        tGiftPoint.setToUserId(toUserId);
        tGiftPoint.setRoomcardNum(roomCard);
        tGiftPoint.setUserRoomcardNum(currentPoint);
        tGiftPoint.setToUserRoomcardNum(currentPonint2);
        tGiftPoint.setType(Constants.GIFT_ROOM_CARD);
        giftRoomCardMapper.insert(tGiftPoint);
        return currentPoint;
    }

    public String statusByUserId(String userId) throws Exception {
        if (StringUtil.isEmpty(userId)) {
            return null;
        }
        // 直接按主键读取数据库权威账号状态，杜绝封禁/解封后 PLAYER_<uid>.status 缓存陈旧导致状态不同步
        TUser found = userMapper.findById(Long.parseLong(userId.trim()));
        return found == null ? null : found.getState();
    }
}
