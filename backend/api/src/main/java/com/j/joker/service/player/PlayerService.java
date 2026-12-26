package com.j.joker.service.player;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.j.joker.core.rfUtil.Md5;
import com.j.joker.core.util.*;
import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.*;
import com.j.joker.cache.model.CachePlayerProfile;
import com.j.joker.constants.AnnounceConstants;
import com.j.joker.constants.Constants;
import com.j.joker.mapper.*;
import com.j.joker.model.*;
import com.j.joker.service.Gold.GoldService;
import com.j.joker.service.charge.BaseChargeService;
import com.j.joker.service.common.AccountChargeService;
import com.j.joker.service.common.BaseDataService;
import com.j.joker.service.common.GameService;
import com.j.joker.service.inviteCodeGen.InviteCodeGen;
import com.j.joker.service.roomcard.RoomCardService;
import com.j.joker.utils.*;
import com.j.joker.utils.yeepay.HttpClientUtil;
import com.j.joker.utils.yeepay.RandomUtil;
import com.j.joker.vo.request.common.MapVo;
import com.j.joker.vo.response.Response;
import com.j.joker.vo.response.user.OAuthVo;
import org.springframework.util.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.logging.Logger;

@Service
public class PlayerService {
    @org.springframework.beans.factory.annotation.Value("${JOKER_PURE_JAVA:false}") private boolean pureWallet;
    @org.springframework.beans.factory.annotation.Value("${JOKER_PURE_JAVA:false}")
    private boolean pureJavaHall;

    @Autowired
    private TUserMapper userMapper;
    @Autowired(required = false)
    private redis.clients.jedis.JedisPool jedisPool;
    @Autowired
    private RegistrationAssets registrationAssets;
    @Autowired
    private AgentRegistration agentRegistration;
    @Autowired
    private TPlayerMapper playerMapper;
    @Autowired
    private BullFightGameInfoMapper bullFightGameInfoMapper;
    @Autowired
    private PlayerCacheController playerCacheController;
    @Autowired
    private CommonCacheController commonCacheController;
    @Autowired
    private GameService gameService;
    @Autowired
    private AccountChargeService accountChargeService;
    @Autowired
    private InviteCodeGen codeGen;
    @Autowired
    private UserCacheController userCacheController;
    @Autowired
    private RoomCardService roomCardService;
    @Autowired
    private TConfigMapper configMapper;
    @Autowired
    private TSecUserMapper secUserMapper;
    @Autowired
    private TAgentIdMapper agentIdMapper;
    @Autowired
    private TYaoQingBangDingMapper tYaoQingBangDingMapper;
    @Autowired
    private BaseCacheController baseCacheController;
    @Autowired
    private BaseChargeService baseChargeService;
    @Autowired
    private GoldService goldService;
    @Autowired
    private TGiftRoomCardMapper giftRoomCardMapper;
    @Autowired
    private ImsMsgService msgService;
    @Autowired
    private TFreeGameResultMapper freeGameResultMapper;
    @Autowired
    private com.j.joker.mapper.TFreeGameTotalMapper freeGameTotalMapper;
    @Autowired
    private com.j.joker.service.common.UserService userService;
    @Autowired
    private com.j.joker.wallet.HallWalletClient hallWalletClient;
    @Autowired
    private BaseDataService baseDataService;
    @Autowired(required = false)
    private org.springframework.transaction.support.TransactionTemplate transactionTemplate;

    private <T> T inTx(PhoneTask<T> task) throws Exception {
        if (transactionTemplate == null) {
            return task.run();
        }
        try {
            return transactionTemplate.execute(status -> {
                try {
                    return task.run();
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new WrappedCheckedException(e);
                }
            });
        } catch (WrappedCheckedException wrapped) {
            throw wrapped.checked;
        }
    }

    private static final class WrappedCheckedException extends RuntimeException {
        final Exception checked;
        WrappedCheckedException(Exception checked) {
            super(checked);
            this.checked = checked;
        }
    }
    
    //填写邀请人领取房卡
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void getRoomcard(Long userId) throws Exception {
        ICache cache = null;
        try {
            if (userId == null || userMapper.lockUser(userId) == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "领取失败");
            }
            cache = CacheManager.getCache();
            TYaoQingBangDing query = new TYaoQingBangDing();
            query.setUserId(userId);
            TYaoQingBangDing tYaoQingBangDing = tYaoQingBangDingMapper.selectOne(query);
            if (tYaoQingBangDing == null || tYaoQingBangDing.getPromoterId() == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "领取失败");
            }
            Integer isGet = tYaoQingBangDing.getIsGetRoomcards();
            Long promoterId = tYaoQingBangDing.getPromoterId();
            if (Integer.valueOf(0).equals(isGet)) {
                userMapper.lockUser(promoterId);
                tYaoQingBangDingMapper.updateIsGet(userId);
                TConfig config = new TConfig();
                config.setK("bindPromoterSendCard");
                config = configMapper.selectOne(config);
                int count = 0;
                if (config != null && StringUtil.isNotEmpty(config.getV())) {
                    count = Math.max(0, Integer.parseInt(config.getV().trim()));
                }
                if (count > 0) {
                    userMapper.increaseYaoqingRoomCard(promoterId, count);
                    baseCacheController.updateRoomCard(promoterId, count);
                }
            } else {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "奖励已领取或不可领取");
            }
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }


    /*
     * 邀清
     */

    //用户绑定推荐人
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void userBindingPromoter(Long userId, Long promoterId) throws Exception {
        if (userId == null || promoterId == null || Objects.equals(userId, promoterId)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "推荐人无效");
        }
        ICache cache = CacheManager.getCache();
        try {
            TUser user = userMapper.lockUser(userId) == null ? null : userMapper.findById(userId);
            if (user != null) {
                Integer isYaoqing = user.getIsYaoqing();
                if (!Integer.valueOf(1).equals(isYaoqing)) {
                    TUser user1 = userMapper.findById(promoterId);
                    if (user1 != null) {
                        userMapper.updateIsYaoqing(userId);
                        TConfig config = new TConfig();
                        config.setK("bindPromoterSendCard");
                        config = configMapper.selectOne(config);
                        TYaoQingBangDing tYaoQingBangDing = new TYaoQingBangDing();
                        tYaoQingBangDing.setPromoterId(promoterId);
                        String userName = userMapper.selectNickNameByUSerId(userId);
                        String promoterName = userMapper.selectNickNameByUSerId(promoterId);
                        tYaoQingBangDing.setUserName(userName);
                        tYaoQingBangDing.setUserId(userId);
                        tYaoQingBangDing.setDate(new Date());
                        tYaoQingBangDing.setPromoterName(promoterName);
                        tYaoQingBangDing.setIsGetRoomcards(0);
                        tYaoQingBangDing.setYaoqingRoomcards(0);
                        tYaoQingBangDingMapper.insert(tYaoQingBangDing);

                        this.playerCacheController.updatePlayerField(userId, "promoterId", String.valueOf(promoterId), cache);
                        this.playerCacheController.updatePlayerField(userId, "promoterName", Objects.toString(promoterName, ""), cache);

                        int count = 0;
                        if (config != null && StringUtil.isNotEmpty(config.getV())) {
                            count = Math.max(0, Integer.parseInt(config.getV().trim()));
                        }
                        if (count > 0) {
                            baseCacheController.updateRoomCard(userId, count);
                        }
                    } else {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "该玩家不存在");
                    }
                } else {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "该用户已绑定推荐人");
                }
            } else {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "该用户不存在");
            }
        } finally {
            CacheManager.releaseCache(cache);
        }
    }
    
    /**
     * 注册用户，插入数据库，调用环信接口
     *
     * @param player
     * @param user
     * @return
     */
    public void register(TPlayer player, TUser user, String invitationCode) {
        if (UserUtil.isUserExistedInDatabase(userMapper, user.getPhone())) {
            throw new InfServerException(Constants.RETURN_CODE_PHONE_ALREADY_EXISTED, "账户已存在");
        }
        String pwd = user.getPassword();
        ICache cache = null;
        try {
            cache = CacheManager.getCache();

            Date nowDate = new Date();
            userMapper.insert(user);
            TUser newUser = new TUser();
            newUser.setPhone(user.getPhone());
            user = userMapper.selectOne(newUser);
            player.setPlayerId(user.getUserid());

            String temp = "000000000" + user.getUserid();
            player.setPromoCode(codeGen.getCode());
            initPlayer(player, cache);
            playerMapper.insert(player);

            //用户类型
            commonCacheController.addUserType(user.getUserid().toString(), Constants.USER_TYPE_P, cache);

            BullfightGameinfo gameInfo = new BullfightGameinfo();
            gameInfo.setMid(user.getUserid().intValue());
            bullFightGameInfoMapper.createUser(gameInfo);

        } catch (Exception e) {
            e.printStackTrace();
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "注册失败");
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public OAuthVo quickRegister(String nickname, String code, String password, String photo, String sex, String qq, String wechat, String weibo, Integer isRobot) throws Exception {
        ICache cache = null;
        try {
            if (StringUtils.isNotBlank(wechat) && isOAuthCodeExist(Constants.OAUTH_WECHAT, wechat)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "网络错误，请重试");
            }
            if (StringUtils.isBlank(password)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "密码不可为空");
            }
            nickname = CommonUtil.filterEmoji(nickname);

            cache = CacheManager.getCache();
            TPlayer player = new TPlayer();
            TUser user = new TUser();

            OAuthVo vo = new OAuthVo();

            user.setPhone(code);
            user.setAccount(code);
            user.setPassword(com.j.joker.service.common.PhonePasswords.encode(password));
            user.setNickName(nickname);
            user.setType(Constants.USER_TYPE_P);
            user.setState(Constants.VALID);
            if (StringUtils.isNotBlank(sex)) {
                user.setGender(sex);
            } else {
                int ran = ThreadLocalRandom.current().nextInt(2);
                if (ran == 0) {
                    user.setGender(Constants.USER_GENDER_MALE);
                } else {
                    user.setGender(Constants.USER_GENDER_FEMALE);
                }
            }
            if (StringUtils.isBlank(photo)) {
                photo = commonCacheController.queryRandomPhoto(cache).getPhoto();
            }
            user.setSmallIcon(photo);
            user.setQq(qq);
            user.setWechat(wechat);
            user.setWeibo(weibo);
            user.setGrade(0F);
            user.setCreateDate(new Date());
            user.setDeprecated(Constants.USER_NOT_DEPRECATED);
            var assets = registrationAssets.current();
            assets.apply(user);
            user.setClubLimit(1);
            userMapper.insertUser(user);

            Long userId = user.getUserid();

            player.setPromoCode(code);
            player.setPlayerId(userId);
            initPlayer(player, cache);
            playerMapper.insert(player);

            BullfightGameinfo gameInfo = new BullfightGameinfo();
            gameInfo.setMid(userId.intValue());
            gameInfo.setMoney(assets.coins());
            bullFightGameInfoMapper.createUser(gameInfo);

            // 初始积分已通过 assets.apply(user) 写入 t_user.point，首次访问钱包/商城兑换时由现有事务迁移逻辑单次结转至 t_free_game_total，避免双倍发放与 uq_user_id 冲突
            final int initialCards = assets.roomCards();
            TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    commonCacheController.addUserType(userId.toString(), Constants.USER_TYPE_P, postCache);
                    if (!pureWallet) baseCacheController.updateRoomCard(userId, initialCards);
                } catch (Exception ignored) {
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });

            vo.setPhone(code);
            vo.setPassword(password);
            vo.setPhoto(photo);
            return vo;
        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    @FunctionalInterface
    private interface PhoneTask<T> {
        T run() throws Exception;
    }

    /** 基于 Redis 手机号级分布式互斥锁串行化同手机号注册、发码与绑定，防止非唯一索引竞态产生重复手机号账号。 */
    private <T> T withPhoneLock(String phone, PhoneTask<T> task) throws Exception {
        if (jedisPool == null || StringUtils.isBlank(phone)) {
            return task.run();
        }
        String lockKey = "JOKER_PHONE_LOCK:" + phone.trim();
        String owner = UUID.randomUUID().toString();
        boolean acquired = false;
        try (var jedis = jedisPool.getResource()) {
            acquired = "OK".equals(jedis.set(lockKey, owner, redis.clients.jedis.params.SetParams.setParams().nx().ex(15L)));
        }
        if (!acquired) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "该手机号正在处理中，请稍后再试");
        }
        try {
            return task.run();
        } finally {
            try (var jedis = jedisPool.getResource()) {
                jedis.eval("if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end return 0",
                        List.of(lockKey), List.of(owner));
            } catch (RuntimeException ignored) {
                // 锁自带 15 秒过期兜底
            }
        }
    }

    /** 检查该条短信验证码是否已达失败上限（与 ImsMsgService.markUsed 独立事务互为双保险）。 */
    private boolean isSmsLockedOut(Integer msgId) {
        if (msgId == null || jedisPool == null) return false;
        try (var jedis = jedisPool.getResource()) {
            String raw = jedis.get("JOKER_SMS_FAIL:" + msgId);
            return raw != null && Long.parseLong(raw) >= 5L;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /** 记录短信验证码失败次数，连续错误 5 次立即作废该条验证码以阻断 6 位验证码爆破。 */
    private void recordSmsFailure(Integer msgId) {
        if (msgId == null || jedisPool == null) return;
        String failKey = "JOKER_SMS_FAIL:" + msgId;
        try (var jedis = jedisPool.getResource()) {
            Long fails = jedis.incr(failKey);
            if (fails != null && fails == 1L) {
                jedis.expire(failKey, 300L);
            }
            if (fails != null && fails >= 5L) {
                msgService.markUsed(msgId);
            }
        } catch (RuntimeException ignored) {
            // Redis 临时不可用时不覆盖原校验错误提示
        }
    }

    public OAuthVo quickRegisterByPhone(String phone,String nickname,String password,String photo,String sex) throws Exception {
        boolean isPhone = IDCardUtil.isChinaPhoneLegal(phone);
        if (!isPhone ) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "手机号码异常...");
        }
        return withPhoneLock(phone, () -> inTx(() -> quickRegisterByPhoneLocked(phone, nickname, password, photo, sex)));
    }

    private OAuthVo quickRegisterByPhoneLocked(String phone,String nickname,String password,String photo,String sex) throws Exception {
        ICache cache = null;
        try {
            boolean isExist = UserUtil.isUserExistedInDatabase(userMapper, phone);
            if (isExist ) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "账号已经存在,请直接登录...");
            }
            nickname = CommonUtil.filterEmoji(nickname);
            if (StringUtil.isEmpty(nickname) || StringUtil.isEmpty(nickname.trim()) || nickname.length() > 8) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "昵称不可为空,并且不可超过8个字符...");
            }
            if (StringUtil.isEmpty(password) || StringUtil.isEmpty(password.trim()) || password.length() <= 5) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "密码不可为空,并且要大于5个字符...");
            }

            cache = CacheManager.getCache();
            TPlayer player = new TPlayer();
            TUser user = new TUser();

            OAuthVo vo = new OAuthVo();

            user.setPhone(phone);
            user.setAccount(phone);
            user.setPassword(com.j.joker.service.common.PhonePasswords.encode(password));
            user.setNickName(nickname);
            user.setType(Constants.USER_TYPE_P);
            user.setState(Constants.VALID);
            user.setGender(sex);
            if (StringUtil.isEmpty(sex) || (!"1".equals(sex) && !"2".equals(sex))) {
                sex = "1";
                user.setGender(sex);
            }

            if (StringUtils.isBlank(photo) || !(photo.startsWith("http://") || photo.startsWith("https://"))) {
                if ("1".equals(sex) ) {
                    //用的是讯游的OSS
                    photo = "http://xylm1.oss-cn-shenzhen.aliyuncs.com/common_photo/man1.png";
                }else {
                    photo = "http://xylm1.oss-cn-shenzhen.aliyuncs.com/common_photo/girl2.png";
                }
            }
            user.setSmallIcon(photo);
            long userId = insertRegisteredPlayer(user, player);
            final int initCardCount = user.getCardCount() == null ? 0 : user.getCardCount();
            TxSync.afterCommit(() -> {
                ICache postCache = null;
                try {
                    postCache = CacheManager.getCache();
                    commonCacheController.addUserType(Long.toString(userId), Constants.USER_TYPE_P, postCache);
                    if (!pureWallet) baseCacheController.updateRoomCard(userId, initCardCount);
                } catch (Exception ignored) {
                } finally {
                    if (postCache != null) CacheManager.releaseCache(postCache);
                }
            });

            vo.setPhone(phone);
            vo.setPhoto(photo);
            return vo;
        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public long createWechatPlayer() {
        TUser user = new TUser();
        user.setAccount("wx:" + java.util.UUID.randomUUID());
        user.setNickName("微信玩家");
        user.setType(Constants.USER_TYPE_P);
        user.setState(Constants.VALID);
        user.setGender("1");
        user.setSmallIcon("");
        return insertRegisteredPlayer(user,new TPlayer());
    }

    public long createUsernamePlayer(String username) {
        TUser user = new TUser();
        user.setAccount("username:" + username);
        user.setNickName(username);
        user.setType(Constants.USER_TYPE_P);
        user.setState(Constants.VALID);
        user.setGender("1");
        user.setSmallIcon("");
        return insertRegisteredPlayer(user, new TPlayer());
    }

    private long insertRegisteredPlayer(TUser user, TPlayer player) {
        Date now = new Date();
        user.setGrade(0F);
        user.setCreateDate(now);
        user.setDeprecated(Constants.USER_NOT_DEPRECATED);
        var assets = registrationAssets.current();
        assets.apply(user);
        user.setClubLimit(1);
        userMapper.insertUser(user);

        Long userId = user.getUserid();

        player.setPromoCode(user.getAccount());
        player.setPlayerId(userId);
        player.setRegisterdate(now);
        player.setLastlogondate(now);
        String clientIp = com.j.joker.utils.RateLimiter.currentRequestIp();
        if (clientIp != null && !clientIp.isBlank()) {
            player.setRegisterip(clientIp);
            player.setLastlogonip(clientIp);
        }
        playerMapper.insert(player);

        BullfightGameinfo gameInfo = new BullfightGameinfo();
        gameInfo.setMid(userId.intValue());
        gameInfo.setMoney(assets.coins());
        bullFightGameInfoMapper.createUser(gameInfo);

        // 初始积分已通过 assets.apply(user) 写入 t_user.point，由钱包/商城首次使用时事务性结转至 t_free_game_total，杜绝新号双倍积分与唯一键冲突
        return userId;
    }

    private Integer queryOldUser(String nickname, String photo) {
        boolean isIOS = isIOS(photo);
        TUser user    = new TUser();
        user.setNickName(nickname);
        List<TUser> list = userMapper.select(user);
        int maxCardCount = 0;
        for (TUser u : list) {
            if (isIOS(u.getSmallIcon()) == isIOS && u.getCardCount() > maxCardCount) {
                maxCardCount = u.getCardCount();
            }
        }
        return maxCardCount;
    }

    private boolean isIOS(String photo) {
        if (photo.contains("oss-cn")) {
            return true;
        }
        return false;
    }

    private void ensurePhoneAvailable(String phone, Long currentUserId) {
        TUser byPhone = new TUser();
        byPhone.setPhone(phone);
        for (TUser u : userMapper.select(byPhone)) {
            if (!Objects.equals(u.getUserid(), currentUserId)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "该手机号码已被其他账号绑定");
            }
        }
        TUser byAccount = new TUser();
        byAccount.setAccount(phone);
        for (TUser u : userMapper.select(byAccount)) {
            if (!Objects.equals(u.getUserid(), currentUserId)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "该手机号码已被其他账号注册");
            }
        }
    }

    public String bindPhone(Long userId, String phone) throws Exception {
        return bindPhone(userId, phone, null);
    }

    public String bindPhone(Long userId, String phone, String code) throws Exception {
        boolean chinaPhoneLegal = IDCardUtil.isChinaPhoneLegal(phone);
        if (!chinaPhoneLegal) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "请输入正确的手机号码");
        }
        return withPhoneLock(phone, () -> inTx(() -> {
            ICache cache = null;
            try {
                cache = CacheManager.getCache();
                TUser locked = (userId == null || userMapper.lockUser(userId) == null) ? null : userMapper.findById(userId);
                if (locked == null) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "该玩家不存在");
                }
                String existingPhone = locked.getPhone();
                if (existingPhone != null && existingPhone.length() == 11) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "您已经绑定过手机号码了!!");
                }
                if (code == null || code.isBlank()) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "请先输入短信验证码");
                }
                ImsMsg imsMsg = msgService.selectByPhone(phone);
                boolean smsMatched = false;
                boolean usedImsMsg = false;
                boolean usedLegacyCode = false;
                if (imsMsg != null && imsMsg.getAddtime() != null
                        && (imsMsg.getStatus() == null || imsMsg.getStatus() == 0)
                        && !isSmsLockedOut(imsMsg.getId())
                        && (imsMsg.getType() == null || imsMsg.getType() == 1)
                        && (imsMsg.getAgentid() == null || Objects.equals(imsMsg.getAgentid().longValue(), userId))
                        && (System.currentTimeMillis() - Long.parseLong(imsMsg.getAddtime())) <= 180000) {
                    if (code.trim().equals(imsMsg.getContent())) {
                        smsMatched = true;
                        usedImsMsg = true;
                    } else {
                        recordSmsFailure(imsMsg.getId());
                    }
                }
                if (!smsMatched && userService.isCodeValid(phone, code.trim(), 5)) {
                    smsMatched = true;
                    usedLegacyCode = true;
                }
                if (!smsMatched) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "验证码错误或已过期，请重新获取");
                }
                ensurePhoneAvailable(phone, userId);
                if (usedImsMsg && !msgService.consumeIfUnused(imsMsg.getId())) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "验证码已使用,请重新获取!!");
                }
                TUser user = new TUser();
                user.setUserid(userId);
                user.setPhone(phone);
                if (StringUtils.isBlank(locked.getAccount())) {
                    user.setAccount(phone);
                }
                boolean updated = userMapper.updateSelective(user) > 0;
                //绑定送卡
                String bindPhoneSendCard = baseCacheController.queryConfig("bindPhoneSendCard", cache);
                int cardGift = 0;
                if (StringUtil.isNotEmpty(bindPhoneSendCard)) {
                    cardGift = Math.max(0, Integer.parseInt(bindPhoneSendCard.trim()));
                    if (cardGift > 0) {
                        if (pureWallet) {
                            baseCacheController.updateRoomCard(userId, cardGift);
                        }
                        userMapper.insertTplayerShareGiftRecord(userId, String.valueOf(cardGift), "0", Constants.bindPhone);
                    }
                }
                final boolean clearLegacy = usedLegacyCode;
                final String updatedAccount = user.getAccount();
                final int legacyCardGift = !pureWallet ? cardGift : 0;
                TxSync.afterCommit(() -> {
                    ICache postCache = null;
                    try {
                        postCache = CacheManager.getCache();
                        if (clearLegacy) commonCacheController.delRandomCode(phone, postCache);
                        if (updated) {
                            playerCacheController.updatePlayerField(userId, "phone", phone, postCache);
                            if (updatedAccount != null) {
                                playerCacheController.updatePlayerField(userId, "account", updatedAccount, postCache);
                            }
                        }
                        if (legacyCardGift > 0) baseCacheController.updateRoomCard(userId, legacyCardGift);
                    } catch (Exception ignored) {
                    } finally {
                        if (postCache != null) CacheManager.releaseCache(postCache);
                    }
                });
                return bindPhoneSendCard;
            } finally {
                if (cache != null) {
                    CacheManager.releaseCache(cache);
                }
            }
        }));
    }

    public String queryPhoneByUid(Long userId) {
        if (userId == null || userId <= 0) {
            return "";
        }
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            String phone = cache.hget(Constants.PLAYER_ + userId, "phone");
            if (phone == null) {
                TUser user = userMapper.findById(userId);
                phone = user == null ? null : user.getPhone();
            }
            if (phone == null || phone.trim().length() != 11) {
                return "";
            }
            return phone.trim();
        } catch (Exception e) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "网络出错,请稍后再试!!");
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    /**
     * 根据用户ID查找玩家
     *
     * @param userid
     * @return
     * @throws Exception
     */
    public CachePlayerProfile getPlayerInfoById(String userid)
            throws Exception {
        CachePlayerProfile playerDetail = null;
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            playerDetail = playerCacheController
                    .queryPlayerDetail(Long.parseLong(userid), cache, true, true);
            if (playerDetail == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "玩家不存在！");
            }
            String rawPhone = playerDetail.getPhone();
            if (StringUtils.isBlank(rawPhone)) {
                playerDetail.setHasBindPhone(false);
            } else if (IDCardUtil.isChinaPhoneLegal(rawPhone.trim())) {
                // 已绑定或通过11位手机号注册的玩家保留真实手机号，避免被 wx:/username: 账号标识覆盖
                playerDetail.setHasBindPhone(true);
                playerDetail.setPhone(rawPhone.trim());
            } else {
                playerDetail.setHasBindPhone(!rawPhone.equals(playerDetail.getAccount()));
                playerDetail.setPhone(playerDetail.getAccount());
            }
            playerDetail.setCardCount(roomCardService.queryRoomCardCount(Long.parseLong(userid)));

        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
        return playerDetail;
    }

    public GameServerAuthInfo getPlayerInfo4GameServer(String userId, HttpServletRequest request)
            throws Exception {
        GameServerAuthInfo authInfo = new GameServerAuthInfo();
        CachePlayerProfile profile = getPlayerInfoById(userId);
        profile.setMyIp(HttpUtil.getIPAddress(request));
        authInfo.setPlayerProfile(profile);
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            TGameServer server = gameService.queryGameServer(userId);
//            TUser player = userMapper.findById(Long.parseLong(userId));
            Integer isFirstLogin = userCacheController.getIsFirstLogin(Long.parseLong(userId), cache);
//            Integer isFirstLogin = userCacheController.getIsFirstLogin(Long.parseLong(userId),cache);
//            Date lastLogin = player.getLastLogin();
//            Integer everydaySendCardCount= roomCardService.everydayLoginSendCard(Long.parseLong(userId), lastLogin);
            authInfo.setIsFirstLogin(isFirstLogin);
//            authInfo.setEverydayLoginSendCard(everydaySendCardCount);

            TUser user = new TUser();
            user.setUserid(Long.parseLong(userId));
            user.setLastLogin(new Date());
//            user.setFirstLogin(0);
            userMapper.updateSelective(user);
            authInfo.setHall(server);
            String sessionToken = request.getParameter("XYToken");
            if (sessionToken != null && !sessionToken.isBlank()) {
                var hash = java.security.MessageDigest.getInstance("SHA-256");
                byte[] key = ("joker/douniu/" + userId + "/" + sessionToken)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                authInfo.setPureJavaHall(pureJavaHall);
                authInfo.setDouniuKey(java.util.HexFormat.of().formatHex(hash.digest(key)));
            }
            authInfo.setMtKey(ConfigUtil.get("protocol.mtKey"));
            authInfo.setAnnouncement(baseDataService.queryAnnouncementByType(AnnounceConstants.ANNOUNCE_TYPE_ZOUMADENG));


//            if (isFirstLogin.equals(0)) {
//                TUser user = new TUser();
//                user.setUserid(Long.parseLong(userId));
//                user.setFirstLogin(1);
//                if (userMapper.updateSelective(user) > 0) {
//                    userCacheController.setFirstLogin(Long.parseLong(userId), cache);
//                }
//            }
        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
        return authInfo;
    }

    /**
     * 根据ID查找玩家信息
     *
     * @param userid
     * @return
     * @throws Exception
     */
    public TPlayer getPlayerById(String userid) throws Exception {
        TPlayer player = playerMapper.findById(Long.parseLong(userid));
        if (player != null) {
            TUser user = userMapper.findById(Long.parseLong(userid));
            if (user != null) {
                player.setUser(user);
            } else {
                throw new InfServerException(
                        Constants.RETURN_CODE_OBJECT_NOT_FOUND_ERROR,
                        "没有查询到相关账号");
            }
        } else {
            throw new InfServerException(
                    Constants.RETURN_CODE_OBJECT_NOT_FOUND_ERROR, "没有查询到相关账号");
        }
        return player;
    }

    /**
     * 更新用户
     *
     * @throws Exception
     */
    public void updatePlayer(TPlayer player) throws Exception {
        playerMapper.updateSelective(player);
        userMapper.updateSelective(player.getUser());
        // 更新Redis
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            playerCacheController.updateCachePlayer(player, cache);
        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    //用户绑定代理
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void userBindingAgent(Long userId, Long agentId) throws Exception {
        if (agentId == null || agentId <= 1L || Objects.equals(userId, agentId)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "无效的代理编号");
        }
        ICache cache = CacheManager.getCache();
        try {
            TUser user = (userId == null || userMapper.lockUser(userId) == null) ? null : userMapper.findById(userId);
            if (user != null) {
                Long secuserId = user.getAgentId();
                if (secuserId == null) {
                    TSecUser secUser = secUserMapper.findById(agentId);
                    if (secUser != null && "2".equals(secUser.getUsertype())
                            && (secUser.getStatus() == null || secUser.getStatus() == (short) 1)) {
                        userMapper.userBindingAgent(userId, agentId);
                        String nickNme = Objects.toString(secUser.getFullname(), "");
                        String bindAgentSendCard = baseCacheController.queryConfig("bindAgentSendCard", cache);
                        int cardReward = 0;
                        if (StringUtil.isNotEmpty(bindAgentSendCard)) {
                            cardReward = Math.max(0, Integer.parseInt(bindAgentSendCard.trim()));
                            if (cardReward > 0 && pureWallet) {
                                baseCacheController.updateRoomCard(userId, cardReward);
                            }
                        }
                        final int legacyReward = !pureWallet ? cardReward : 0;
                        TxSync.afterCommit(() -> {
                            ICache postCache = null;
                            try {
                                postCache = CacheManager.getCache();
                                this.playerCacheController.updatePlayerField(userId, "agentId", String.valueOf(agentId), postCache);
                                this.playerCacheController.updatePlayerField(userId, "agentName", nickNme, postCache);
                                postCache.hdel(Constants.SANJIFENXIAO, String.valueOf(userId));
                                if (legacyReward > 0) baseCacheController.updateRoomCard(userId, legacyReward);
                            } catch (Exception ignored) {
                            } finally {
                                if (postCache != null) CacheManager.releaseCache(postCache);
                            }
                        });
                    } else {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "该代理不存在或未启用");
                    }
                } else {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "该用户已绑定代理");
                }
            } else {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "该用户不存在");
            }
        } finally {
            CacheManager.releaseCache(cache);
        }
    }

    public OAuthVo OAuthCheck(String type, String code) throws Exception {
        if (StringUtils.isBlank(code)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "第三方账号不存在！");
        }
        TUser user = new TUser();
        user.setDeprecated(Constants.USER_NOT_DEPRECATED);
        if (type.equalsIgnoreCase(Constants.OAUTH_QQ)) {
            user.setQq(code);
        } else if (type.equalsIgnoreCase(Constants.OAUTH_WECHAT)) {
            user.setWechat(code);
        } else if (type.equalsIgnoreCase(Constants.OAUTH_WEIBO)) {
            user.setWeibo(code);
        } else {
            user.setQq(code);
        }
        List<TUser> list = userMapper.select(user);
        if (!CollectionUtils.isEmpty(list)) {
            OAuthVo vo = new OAuthVo();
            vo.setPhone(list.get(0).getAccount());
            // 禁止在未校验凭据的响应中返回密码哈希或明文
            return vo;
        } else {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "第三方账号不存在！");
        }
    }

    public boolean isOAuthCodeExist(String type, String code)
    {
        if (StringUtils.isBlank(code)) {
            return false;
        }
        String fieldName;
        if (Constants.OAUTH_QQ.equalsIgnoreCase(type)) {
            fieldName = "qq";
        } else if (Constants.OAUTH_WECHAT.equalsIgnoreCase(type)) {
            fieldName = "wechat";
        } else if (Constants.OAUTH_WEIBO.equalsIgnoreCase(type)) {
            fieldName = "weibo";
        } else {
            fieldName = "qq";
        }
        var q = com.mybatisflex.core.query.QueryWrapper.create()
                .where(com.mybatisflex.core.query.QueryMethods.column("deprecated").eq(Constants.USER_NOT_DEPRECATED))
                .and(com.mybatisflex.core.query.QueryMethods.column(fieldName).eq(code))
                .limit(1);
        return !CollectionUtils.isEmpty(userMapper.selectListByQuery(q));
    }

    private void initPlayer(TPlayer player, ICache cache) throws Exception {
    }


    public void validateAppStoreCharge(Long userId, Integer payAmount, Integer coinAmount, String receipt) throws Exception {
        if (validateLiveCharge(receipt) || validateSandboxCharge(receipt)) {//验证生产环境
            Integer disCountedPayAmount = new Double(Math.floor(new Double(payAmount * 0.7).intValue())).intValue();
            TAccountCharge accountCharge = new TAccountCharge();
            accountCharge.setUserId(userId);
            accountCharge.setStatus(Constants.PAY_TO_BE_CONFIRMED);
            accountCharge.setChannel("1"); //平台直充
            accountCharge.setPayType("I");//ios应用内支付
            accountCharge.setChargeDate(new Date());
            accountCharge.setCoinAmount(coinAmount);
            accountCharge.setRmbAmount(payAmount);
            accountCharge.setDiscountedRmbAmount(disCountedPayAmount);
            accountCharge.setChargeOrder(receipt);
            if (validateSandboxCharge(receipt)) {
                accountCharge.setRemark("sandbox");
                accountChargeService.save(accountCharge);
                throw new ChargeException(Constants.RETURN_CODE_CHARGE_TYPE_SANDBOX, "充值成功[Sandbox]");
            } else {
                accountChargeService.save(accountCharge);
                accountChargeService.updateAccountChargeByPingPPOrderId(receipt, "");
            }
            return;
        } else {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "IOS支付凭证验证失败");
        }
    }

    private boolean validateLiveCharge(String receipt) {
        String url = "https://buy.itunes.apple.com/verifyReceipt";
        String param = String.format(Locale.CHINA,"{\"receipt-data\":\"" + receipt+"\"}");
        String response = HttpUtil.sendPost(url, param);
        JSONObject result = JSONObject.parseObject(response);
        Integer status = result.getInteger("status");
        if (status == 0) {//验证生产链接
            return true;
        } else {//验证测试链接
            return false;
        }
    }

    private boolean validateSandboxCharge(String receipt) {
        String url = "https://sandbox.itunes.apple.com/verifyReceipt";
        String param = String.format(Locale.CHINA,"{\"receipt-data\":\"" + receipt+"\"}");
        String response = HttpUtil.sendPost(url, param);
        //Deserialize response
        JSONObject result = JSONObject.parseObject(response);
        Integer status = result.getInteger("status");
        if (status == 0) {//验证生产链接
            return true;
        } else {//验证测试链接
            return false;
        }
    }

    public String generateNickname() throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            return playerCacheController.generateNickname(cache);
        } catch (Exception e) {
            throw  e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public TSecUser applyAgent(String phone, String name) throws Exception {
        TSecUser secUser = new TSecUser();
        secUser.setUsername(phone);
        secUser = secUserMapper.selectOne(secUser);
        if (secUser != null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "该手机号的代理已存在");
        }
        String password = ConfigUtil.get("agent.initialPassword");
        secUser = new TSecUser();
        Long agentId = getAgentId();
        secUser.setUserid(agentId);
        secUser.setFullname(name);
        secUser.setPassword(EncryptUtils.encodeMD5String(password));
        secUser.setUsername(phone);
        secUser.setUsertype("2");//2 means agent
        secUser.setCreateDate(new Date());
        secUser.setStatus((short)0);
        secUser.setParentId(0L);
        secUser.setGrandfatherId(0L);
        secUser.setRoomCardNum(0);
        insertAgent(secUser);
        return secUser;
    }

    public void insertAgent(TSecUser secUser) {
        if (secUserMapper.insert(secUser) <= 0) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "代理新增失败");
        }
    }

    private Long getAgentId() {
        Long agentId = agentIdMapper.selectUnusedId();
        if (agentId != null) {
            TAgentId tAgentId = new TAgentId();
            tAgentId.setAgentId(agentId);
            tAgentId.setUsedFlag("1");
            agentIdMapper.updateSelective(tAgentId);
        }
        return agentId;
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public Response userBindingAgentByGold(long userId, long agentId) throws Exception {
        if (agentId <= 1L || userId == agentId) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "无效的代理编号!!");
        }
        Response response = new Response();
        ICache cache = null;
        try {
            TUser user = userMapper.lockUser(userId) == null ? null : userMapper.findById(userId);
            if (user == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "玩家不存在!!");
            } else if (StringUtil.isNotEmpty(user.getAgentId())) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "您已经绑定过代理了!!");
            } else {
                Long agent = userMapper.selectAgentIsExit(agentId);
                if (StringUtil.isEmpty(agent) || agent == 1L) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "代理不存在!!");
                }
                MapVo map = userMapper.selectImsTpUserByIsBind(agent);
                userMapper.updateAgentId(userId, agent);
                cache = CacheManager.getCache();
                int legacyCardReward = 0;
                if (StringUtil.isNotEmpty(map) && "1".equals(map.getMapValue())) {
                    String bindAgentSendCard = baseCacheController.queryConfig("bindAgentSendCard", cache);
                    String bindAgentSendGold = baseCacheController.queryConfig("bindAgentSendGold", cache);
                    int cardReward = 0;
                    if (StringUtil.isEmpty(bindAgentSendCard) || "0".equals(bindAgentSendCard)) {
                        bindAgentSendCard = "0";
                    } else {
                        cardReward = Math.max(0, Integer.parseInt(bindAgentSendCard.trim()));
                        if (cardReward > 0) {
                            if (pureWallet) {
                                baseCacheController.updateRoomCard(userId, cardReward);
                            } else {
                                legacyCardReward = cardReward;
                            }
                        }
                    }
                    int goldReward = 0;
                    if (StringUtil.isEmpty(bindAgentSendGold) || "0".equals(bindAgentSendGold)) {
                        bindAgentSendGold = "0";
                    } else {
                        goldReward = Math.max(0, Integer.parseInt(bindAgentSendGold.trim()));
                    }
                    // 先完成全部本地数据库写入，最后再执行跨进程幂等金币入账，避免本地 SQL 失败回滚而金币已永久到账
                    userMapper.increaseUseGoldbind(agent, bindAgentSendGold);
                    userMapper.insertTplayerShareGiftRecord2AgentId(userId, bindAgentSendCard, bindAgentSendGold, Constants.giftPlayerBindAgent, agent);
                    if (goldReward > 0) {
                        if (pureWallet) {
                            Response creditResp = hallWalletClient.execute(Math.toIntExact(userId), 9, goldReward, 0, "bind_agent_" + userId);
                            if (!"0".equals(creditResp.getReturnCode()) && creditResp.getReturnCode() != null) {
                                throw new InfServerException(Constants.RETURN_CODE_FAIL,
                                        creditResp.getError() != null ? creditResp.getError() : "赠送金币入账失败");
                            }
                        } else {
                            baseChargeService.playerGoldRecharge(1, userId, goldReward);
                        }
                    }
                }
                final Long boundAgent = agent;
                final int postCardReward = legacyCardReward;
                TxSync.afterCommit(() -> {
                    ICache postCache = null;
                    try {
                        postCache = CacheManager.getCache();
                        if (postCache.exist(Constants.PLAYER_ + userId)) {
                            postCache.hset(Constants.PLAYER_ + userId, "agentId", boundAgent + "");
                        }
                        postCache.hdel(Constants.SANJIFENXIAO, String.valueOf(userId));
                        if (postCardReward > 0) {
                            baseCacheController.updateRoomCard(userId, postCardReward);
                        }
                    } catch (Exception ignored) {
                    } finally {
                        if (postCache != null) CacheManager.releaseCache(postCache);
                    }
                });
                response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
            }
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
        return response;
    }

    public Response queryUseBiqiHistory(Long playerId) {
        Response response = new Response();
        try {
            List<TBiqiCardId> list =  playerMapper.queryUseBiqiHistory(playerId);
            response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
            response.setData(list);
        }catch (Exception e ) {
            System.out.println(e.getMessage());
            response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
            response.setData("网络异常,请稍后再试!!");
        }
        return response;
    }

    public Response playerXXX(Integer playerId1, Integer playerId2, Integer count,String sign,String remark) throws Exception {
        Response response = new Response();
        Long goldCount = goldService.queryGoldCount(Long.parseLong(playerId1+""));
        if ( count < 0 ) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"您好,请输入正确的的数量!!");
        }

        if (Long.parseLong(count+"") > goldCount) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"您好,您的钻石数量不足,请充值!!");
        }
        TUser tUser = userMapper.findById(Long.parseLong(playerId2 + ""));
        if (tUser == null ) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"您好,该账号不存在,请重新输入");
        }
        String mySign = playerId1 + "&" + playerId2 + "*" + count + ConfigUtil.get("mySign");
        if (!sign.equalsIgnoreCase(MD5.sign(mySign,"","UTF-8"))) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"网络异常,请稍后再试!!");
        }


        boolean status = baseChargeService.setPlayerGameStatus(playerId1);
        if (status) {



            //留下赠送记录
            TGiftRoomCard tGiftRoomCard = new TGiftRoomCard();
            tGiftRoomCard.setUserId(Long.parseLong(playerId1+""));
            tGiftRoomCard.setToUserId(Long.parseLong(playerId2 + ""));
            tGiftRoomCard.setRoomcardNum(count);
            tGiftRoomCard.setRemark(remark);
            tGiftRoomCard.setCreateTime(new Date());
            tGiftRoomCard.setType(Constants.GIFT_GOLD);

            giftRoomCardMapper.insert(tGiftRoomCard);
            baseChargeService.playerGoldRecharge(1,Long.parseLong(playerId1+""),-count);
            baseChargeService.playerGoldRecharge(1,Long.parseLong(playerId2+""),count);
//            释放玩家状态
            baseChargeService.changePlayerGameStatus(playerId1);

            GameServerUtil.notice2GameServerGoldRec(Long.parseLong(playerId2+""),count);

            response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
            response.setData("赠送成功!!");
        }else {
            response.setReturnCode(Constants.RETURN_CODE_FAIL);
            response.setData("网络异常,请稍后再试!!");
        }
        return response;

    }

    public Response queryMyAgentAdvice(Integer userId) {
        Response response = new Response();
        String biqiLink = Objects.toString(ConfigUtil.get("biqiLink"), "");
        JSONObject json = new JSONObject();
        json.put("link", "");
        String agentId = baseCacheController.queryMyAgent(userId);
        if (StringUtil.isEmpty(agentId)) {
            json.put("advice", "");
        } else {
            String biqiId = userMapper.selectImsTpUserByBiqiId(Long.parseLong(agentId + ""));
            if (StringUtil.isEmpty(biqiId)) {
                biqiId = "";
            }
            String advice = Objects.toString(baseCacheController.queryAgentAdvice(agentId), "");
            json.put("advice", advice);
            json.put("link", (biqiLink.isEmpty() || biqiId.isEmpty()) ? "" : (biqiLink + biqiId));
        }
        response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
        response.setData(json);
        return response;
    }

    public Response queryPlayerXXX(Integer playerId,Integer type,String currentPage,String pageSize) {
        Response response = null;
        try {

            response = new Response();
            List<TGiftRoomCard> result = null;

            int page = Integer.parseInt(currentPage == null ? "0" : currentPage.trim());
            int size = StringUtil.isEmpty(pageSize) ? 30 : Integer.parseInt(pageSize.trim());
            if (page < 1 || page > 100_000 || size < 1 || size > 100) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL,"请输入正确的页数");
            }
            int beginRowIndex = (page - 1) * size;

            if (type.equals(Constants.SHONG)) {
                result =  playerMapper.queryPlayerShong(playerId,beginRowIndex,size);
            }
            if (type.equals(Constants.SHOU)) {
                result = playerMapper.queryPlayerShou(playerId,beginRowIndex,size);
            }
            response.setData(result);
            response.setReturnCode(Constants.RETURN_CODE_SUCCESS);

            return response;
        }catch (Exception e ) {
            System.out.println(e.getMessage());
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"网络异常,请稍后再试!!");
        }finally {

        }
    }

    public Response queryPlayerWaiWeiHistory(Integer playerId, String currentPage, String pageSize) {
        Response response = null;
        try {

            response = new Response();
            List<TWaiWriOrderHistory> result = null;

            int page = Integer.parseInt(currentPage == null ? "0" : currentPage.trim());
            int size = StringUtil.isEmpty(pageSize) ? 30 : Integer.parseInt(pageSize.trim());
            if (page < 1 || page > 100_000 || size < 1 || size > 100) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL,"请输入正确的页数");
            }
            int beginRowIndex = (page - 1) * size;
            int i = Math.floorMod(playerId, 10);
            result = playerMapper.queryPlayerWaiWeiHistory(playerId,i,beginRowIndex,size);

            SimpleDateFormat simpleDateFormat = new SimpleDateFormat("yyyy/MM/dd HH:mm:ss");
            if (StringUtil.isNotEmpty(result)) {
                for (TWaiWriOrderHistory tw: result) {
                    Date parse = simpleDateFormat.parse(tw.getCreateTime());
                    tw.setCreateTime(parse.getTime()+"");
                }
            }

            response.setData(result);
            response.setReturnCode(Constants.RETURN_CODE_SUCCESS);

            return response;
        }catch (Exception e ) {
            System.out.println(e.getMessage());
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"网络异常,请稍后再试!!");
        }finally {

        }

    }

    public Response isAgent(Integer userId) {
        Response res = new Response();
        res.setReturnCode(Constants.RETURN_CODE_SUCCESS);
        try {
            if (pureJavaHall) {
                res.setData(agentRegistration.registered(userId) ? "1" : "0");
                return res;
            }
            Integer agentId = playerMapper.isAgent(userId);
            if (StringUtil.isNotEmpty(agentId)) {
                res.setData("1");
            }else {
                res.setData("0");
            }
        }catch (Exception e ) {
            System.out.println(e.getMessage());
            res.setData("0");
            throw new InfServerException(Constants.RETURN_CODE_FAIL,"网络异常,请稍后再试!!");
        }finally {

        }
        return res;
    }

    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public Response sendSMS4bindPhone(Integer userId, String phone) {
        Response response = new Response();
        if (userId == null || userId <= 0) {
            response.setReturnCode(Constants.RETURN_CODE_FAIL);
            response.setError("该玩家不存在");
            response.setData("该玩家不存在");
            return response;
        }
        if (phone == null || !IDCardUtil.isChinaPhoneLegal(phone)) {
            response.setReturnCode(Constants.RETURN_CODE_FAIL);
            response.setError("请输入正确的手机号码!!");
            response.setData("请输入正确的手机号码!!");
            return response;
        }
        try {
            return withPhoneLock(phone, () -> {
                TUser caller = userMapper.findById(userId.longValue());
                if (caller == null) {
                    response.setReturnCode(Constants.RETURN_CODE_FAIL);
                    response.setError("该玩家不存在");
                    response.setData("该玩家不存在");
                    return response;
                }
                if (caller.getPhone() != null && IDCardUtil.isChinaPhoneLegal(caller.getPhone().trim())) {
                    response.setReturnCode(Constants.RETURN_CODE_FAIL);
                    response.setError("您已经绑定过手机号码了!!");
                    response.setData("您已经绑定过手机号码了!!");
                    return response;
                }
                ensurePhoneAvailable(phone, userId.longValue());
                ImsMsg recent = msgService.selectByPhone(phone);
                if (recent != null && recent.getAddtime() != null
                        && (System.currentTimeMillis() - Long.parseLong(recent.getAddtime())) < 60_000L) {
                    response.setReturnCode(Constants.RETURN_CODE_FAIL);
                    response.setError("验证码发送过于频繁，请 60 秒后再试");
                    response.setData("验证码发送过于频繁，请 60 秒后再试");
                    return response;
                }
                String code = RandomUtil.getRandomNum(6);
                if (!getRequest2(phone, code)) {
                    response.setReturnCode(Constants.RETURN_CODE_FAIL);
                    response.setError("短信发送失败，请稍后重试");
                    response.setData("短信发送失败，请稍后重试");
                    return response;
                }
                msgService.addOne(phone, 1, code, 0, userId);
                response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
                response.setData("发送成功!!");
                return response;
            });
        } catch (InfServerException occupied) {
            response.setReturnCode(Constants.RETURN_CODE_FAIL);
            response.setError(occupied.getErrorMsg());
            response.setData(occupied.getErrorMsg());
            return response;
        } catch (Exception e) {
            response.setReturnCode(Constants.RETURN_CODE_FAIL);
            response.setError("短信发送失败，请稍后重试");
            response.setData("短信发送失败，请稍后重试");
            return response;
        }
    }

    public static boolean getRequest2(String phone,String code){
        String result =null;
        String url ="https://v.juhe.cn/sms/send";//请求接口地址
        Map params = new HashMap();//请求参数
        params.put("mobile",phone);//接收短信的手机号码
        params.put("tpl_id",ConfigUtil.get("sms.tpl_id"));//短信模板ID，请参考个人中心短信模板设置
        params.put("tpl_value","%23code%23%3d" + code);//变量名和变量值对。如果你的变量名或者变量值中带有#&=中的任意一个特殊符号，请先分别进行urlencode编码后再传递，<a href="http://www.juhe.cn/news/index/id/50" target="_blank">详细说明></a>
        params.put("key",ConfigUtil.get("sms.APPKEY"));//应用APPKEY(应用详细页查询)

        try {

            result = HttpClientUtil.httpPost(url, params);

            JSONObject object = JSONObject.parseObject(result);
            if(object.getInteger("error_code")==0){
                return true;
            }else{
                return false;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }

        return false;
    }


    public Response bindPhoneBySms(Integer userId, String phone, String code, String password) throws Exception {
        if (userId == null || userId <= 0) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "该玩家不存在");
        }
        if (!IDCardUtil.isChinaPhoneLegal(phone)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "请输入正确的手机号码");
        }
        return withPhoneLock(phone, () -> inTx(() -> {
            ICache cache = null;
            try {
                cache = CacheManager.getCache();
                long uidLong = userId.longValue();
                TUser locked = userMapper.lockUser(uidLong) == null ? null : userMapper.findById(uidLong);
                if (locked == null) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "该玩家不存在");
                }
                String currentPhone = locked.getPhone();
                if (currentPhone != null && currentPhone.length() == 11) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "您已经绑定过手机号码了!!");
                }
                ImsMsg imsMsg = msgService.selectByPhone(phone);
                if (StringUtil.isEmpty(imsMsg) || imsMsg.getAddtime() == null) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "请先获取验证码!!");
                }
                if ((imsMsg.getStatus() != null && imsMsg.getStatus() != 0) || isSmsLockedOut(imsMsg.getId())) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "验证码已使用,请重新获取!!");
                }
                if ((imsMsg.getType() != null && imsMsg.getType() != 1)
                        || (imsMsg.getAgentid() != null && !Objects.equals(imsMsg.getAgentid().longValue(), uidLong))) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "验证码与当前账号不匹配,请重新获取!!");
                }
                if ((System.currentTimeMillis() - Long.parseLong(imsMsg.getAddtime())) > 180000) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "验证码已经过期,请重新获取!!");
                }
                if (code == null || !imsMsg.getContent().equals(code.trim())) {
                    recordSmsFailure(imsMsg.getId());
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "验证码错误,请重新输入!!");
                }
                ensurePhoneAvailable(phone, uidLong);
                if (!msgService.consumeIfUnused(imsMsg.getId())) {
                    throw new InfServerException(Constants.RETURN_CODE_FAIL, "验证码已使用,请重新获取!!");
                }

                TUser user = new TUser();
                user.setUserid(uidLong);
                user.setPhone(phone);
                boolean hasPasswordInput = password != null && !password.isBlank();
                if (hasPasswordInput || StringUtils.isBlank(locked.getAccount())) {
                    user.setAccount(phone);
                }
                if (hasPasswordInput) {
                    try {
                        user.setPassword(com.j.joker.service.common.PhonePasswords.encode(password));
                    } catch (IllegalArgumentException invalidPwd) {
                        throw new InfServerException(Constants.RETURN_CODE_FAIL, "密码长度须在 1~255 位之间");
                    }
                }
                boolean updated = userMapper.updateSelective(user) > 0;
                //绑定送卡
                String bindPhoneSendCard = baseCacheController.queryConfig("bindPhoneSendCard", cache);
                int cardGift = 0;
                if (StringUtil.isNotEmpty(bindPhoneSendCard)) {
                    cardGift = Math.max(0, Integer.parseInt(bindPhoneSendCard.trim()));
                    if (cardGift > 0) {
                        if (pureWallet) {
                            baseCacheController.updateRoomCard(uidLong, cardGift);
                        }
                        userMapper.insertTplayerShareGiftRecord(uidLong, String.valueOf(cardGift), "0", Constants.bindPhone);
                    }
                }
                final String updatedAccount = user.getAccount();
                final int legacyCardGift = !pureWallet ? cardGift : 0;
                TxSync.afterCommit(() -> {
                    ICache postCache = null;
                    try {
                        postCache = CacheManager.getCache();
                        if (updated) {
                            playerCacheController.updatePlayerField(uidLong, "phone", phone, postCache);
                            if (updatedAccount != null) {
                                playerCacheController.updatePlayerField(uidLong, "account", updatedAccount, postCache);
                            }
                        }
                        if (legacyCardGift > 0) baseCacheController.updateRoomCard(uidLong, legacyCardGift);
                    } catch (Exception ignored) {
                    } finally {
                        if (postCache != null) CacheManager.releaseCache(postCache);
                    }
                });
                Response response = new Response();
                response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
                response.setData(bindPhoneSendCard);
                return response;
            } finally {
                if (cache != null) {
                    CacheManager.releaseCache(cache);
                }
            }
        }));
    }

    public Response updatePassBySms(String phone, String code,String password) throws Exception {

        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            TUser user = new TUser();
            user.setAccount(phone);
            List<TUser> list = userMapper.select(user);
            if (list.size() <= 0) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "该玩家不存在");
            }
            String boundPhone = list.get(0).getPhone();
            if (boundPhone == null || boundPhone.length() != 11) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "请先绑定手机号码!!");
            }
            ImsMsg imsMsg = msgService.selectByPhone(list.get(0).getPhone());
            if (StringUtil.isEmpty(imsMsg)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "请先获取验证码!!");
            }
            if (-(Long.parseLong(imsMsg.getAddtime()) - System.currentTimeMillis()) > 180000) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "验证码已经过期,请重新获取!!");
            }
            if (!imsMsg.getContent().equals(code)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "验证码错误,请重新输入!!");
            }

            user = new TUser();
            user.setAccount(phone);
            user.setPassword(Md5.getMd5ofStr(password));
            if (userMapper.updateSelective(user) > 0) {

            }

            Response response = new Response();
            response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
            return response;
        }catch (Exception e ) {
            throw e;
        }finally {
            if (cache != null ) {
                CacheManager.releaseCache(cache);
            }
        }

    }

    public Integer test(Integer xyUid, Integer groupId) {

        int l = xyUid % 10;

        List<TFreeGameResult> list = freeGameResultMapper.queryActivitiesResult(l, xyUid, groupId, null, 0, null, null);
        System.out.println("size-->" + list.size());

        Integer chips = 0;
        for (TFreeGameResult result: list) {
            String content = result.getContent();
            JSONObject contentJson = JSONObject.parseObject(content);
            JSONArray userinfos = contentJson.getJSONArray("userinfos");
            for (int i = 0 ; i < userinfos.size(); i++ ) {
                JSONObject infoJons = userinfos.getJSONObject(i);
                Integer uid = infoJons.getInteger("uid");
                Integer score = infoJons.getInteger("score");
                if (!StringUtil.isEmpty(uid) && !StringUtil.isEmpty(score) ) {
                    if ((xyUid + "").equals( uid + "")) {
                        chips += score;
                        continue;
                    }
                }
            }
        }

        System.out.println("chips--->" + chips);
        return 0;
    }

    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public String uploadPhoto(MultipartFile photo) {
        if (photo == null || photo.getSize() <= 0) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "图片异常...");
        }
        if (photo.getSize() > 512500) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "图片大小不可以超过500K...");
        }
        String userPhotoUrl = null;
        try {
            byte[] bytes = photo.getBytes();
            String ext = detectImageExtension(bytes);
            if (ext == null) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "仅支持上传 PNG、JPG、GIF 或 WEBP 格式头像");
            }
            SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMddHHmmss");
            String fileName = sdf.format(new Date()) + "-" + RandomUtil.getRandom(8) + ext;
            try (InputStream in = new java.io.ByteArrayInputStream(bytes)) {
                OSSUtil.uploadObject2OSS(in, fileName, (long) bytes.length, ConfigUtil.get("oss.bucketName.replay"), "user_photo/");
            }
            userPhotoUrl = ConfigUtil.get("oss.domain") + "user_photo/" + fileName;
        } catch (InfServerException ie) {
            throw ie;
        } catch (Exception e) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "上传图片异常1...");
        }

        if (StringUtil.isEmpty(userPhotoUrl)) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "上传图片异常2...");
        }

        return userPhotoUrl;
    }

    public static String detectImageExtension(byte[] b) {
        if (b == null || b.length < 12) return null;
        if ((b[0] & 0xFF) == 0x89 && b[1] == 0x50 && b[2] == 0x4E && b[3] == 0x47) return ".png";
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return ".jpg";
        if (b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8') return ".gif";
        if (b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return ".webp";
        return null;
    }
}

