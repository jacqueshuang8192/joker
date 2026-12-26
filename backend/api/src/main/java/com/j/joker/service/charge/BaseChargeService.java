package com.j.joker.service.charge;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.j.joker.core.beanUtil.MapUtils;
import com.j.joker.core.util.ConfigUtil;
import com.j.joker.core.util.RedisUtil;
import com.j.joker.core.util.StringUtil;
import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.BaseCacheController;
import com.j.joker.constants.Constants;
import com.j.joker.mapper.*;
import com.j.joker.model.*;
import com.j.joker.service.common.GoodsService;
import com.j.joker.service.common.UserService;
import com.j.joker.utils.GameServerUtil;
import com.j.joker.utils.InfServerException;
import com.j.joker.vo.request.common.CommissionVo;
import com.j.joker.vo.response.Response;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import com.mybatisflex.core.query.QueryWrapper;
import static com.mybatisflex.core.query.QueryMethods.column;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Array;
import java.net.Socket;
import java.util.*;

/**
 * Created by dzesla on 2017/2/15.
 */
@Service
public class BaseChargeService {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(BaseChargeService.class);
    @Autowired private CardOrderCommissions cardCommissions;


    @Autowired
    private TAccountChargeMapper accountChargeMapper;
    @Autowired
    private TUserMapper userMapper;
    @Autowired
    private BaseCacheController baseCacheController;
    @Autowired
    private GoodsService goodsService;
    @Autowired
    private TSecUserMapper secUserMapper;
    @Autowired
    private TRechargeTiChengFlowMapper tichengFlowMapper;
    @Autowired
    private TChargePoolMapper poolMapper;
    @Autowired
    private ImsTpOrdersMapper imsTpOrdersMapper;

    private static final String GAME_SERVER_IP = ConfigUtil.get("game.ip");
    private static final String GAME_SERVER_port = ConfigUtil.get("game.port");

    private static final String USER_SERVER_IP = ConfigUtil.get("userServer.ip");

    public void payOrderCallbackTest(String orderId) throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            TAccountCharge accountCharge = new TAccountCharge();
            accountCharge.setChargeOrder(orderId);
            accountCharge = accountChargeMapper.selectOne(accountCharge);
            if (accountCharge == null || !accountCharge.getStatus().equalsIgnoreCase(Constants.PAY_TO_BE_CONFIRMED)) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "订单不存在");
            }
            TAccountCharge change = new TAccountCharge();
            change.setStatus(Constants.PAY_SUCCESS);
            change.setChargeDate(new Date());
            QueryWrapper query = QueryWrapper.create();
            query.and(column(TAccountCharge::getChargeOrder).eq(orderId));
            accountChargeMapper.updateSelectiveByQuery(change, query);

            //Double rate             = baseCacheController.getDoubleConfig("chargeSendPointRate", cache);
            ImsGoods goods            = goodsService.findImsGoodsById(accountCharge.getGoodsId());
            //Double point            = accountCharge.getRmbAmount() / 100 * rate;
            Integer count           = goods.getAmount();
            Long userId             = accountCharge.getUserId();
            //TUser user              = userMapper.findById(userId);
            //Long agentId            = user.getAgentId();
            //Integer chargeRmbAmount = accountCharge.getRmbAmount();
            //  充值的种类, 0:房卡  1:房卡
            //String type = goods.getCategoryType();
            //if ("0".equals(type)) {
            //    userMapper.increaseRoomCard(userId, count);
            //    poolMapper.increasePool(point);
            //    calcExtract(agentId, userId, 1, chargeRmbAmount, 1);
            //}
            ////如果是房卡场则去增加房卡
            //if ("1".equals(type)) {
                playerGoldRecharge(1, userId, count);
                //通知大厅服这个ID的人已经充值了
                try {
                    GameServerUtil.notice2GameServerGoldRec(userId,count);
                }catch (Exception e) {
                    LOG.warn("充值后的大厅刷新通知失败 [{}]",e.getClass().getSimpleName());
                }

                //任务体系,统计玩家的充值房卡的数量
                userMapper.updateRecGoldCount(userId,count);
            //}






        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    @Autowired private org.springframework.transaction.PlatformTransactionManager transactionManager;
    @Autowired private com.j.joker.wallet.HallWalletClient hallWallet;
    @org.springframework.beans.factory.annotation.Value("${JOKER_PURE_JAVA:false}") private boolean pureJava;

    public void payOrderCallbackTest2(String orderId) {
        settleOrder(orderId,null,null);
    }

    protected void settleOrder(String orderId,String channel,String paid) {
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            try { creditOrder(orderId,channel,paid); }
            catch (RuntimeException e) { throw e; }
            catch (Exception e) { throw new IllegalStateException("订单入账失败",e); }
        });
    }

    private void creditOrder(String orderId,String channel,String paid) throws Exception {
        ICache cache = null;
        try {
            if (orderId==null || imsTpOrdersMapper.lockOrder(orderId)==null)
                throw new InfServerException(Constants.RETURN_CODE_FAIL,"订单不存在");
            cache = CacheManager.getCache();
            ImsTpOrders imsTpOrders = new ImsTpOrders();
            imsTpOrders.setOrderNo(orderId);
            imsTpOrders = imsTpOrdersMapper.selectOne(imsTpOrders);
            String recordedChannel = imsTpOrders.getJokerChannel();
            boolean unassigned = recordedChannel == null || recordedChannel.isBlank();
            if (channel != null && !PaymentChannels.supports(channel))
                throw new InfServerException(Constants.RETURN_CODE_FAIL,"未知付款渠道");
            boolean verifiedAttribution = channel != null && unassigned;
            if (recordedChannel != null && !recordedChannel.equals(channel) && !verifiedAttribution)
                throw new InfServerException(Constants.RETURN_CODE_FAIL,"订单渠道不匹配");
            if (channel!=null && (paid==null || imsTpOrders.getPrice()==null
                    || java.math.BigDecimal.valueOf(imsTpOrders.getPrice()).compareTo(new java.math.BigDecimal(paid))!=0))
                throw new InfServerException(Constants.RETURN_CODE_FAIL,"订单金额不符");
            if (Integer.valueOf(Constants.PAY_TO_BE_CONFIRMED).equals(imsTpOrders.getOrderstatus())) {
                // 可信回调迟到时只补记旧单渠道，保留首次到账时间、分佣和钱包余额。
                if (verifiedAttribution) {
                    var attribution = new ImsTpOrders();
                    attribution.setJokerChannel(channel);
                    imsTpOrdersMapper.updateSelectiveByQuery(attribution,QueryWrapper.create()
                            .where(ImsTpOrders::getOrderId).eq(imsTpOrders.getOrderId()));
                }
                return;
            }
            if (!Integer.valueOf(Constants.PAY_CANCEL).equals(imsTpOrders.getOrderstatus()))
                throw new InfServerException(Constants.RETURN_CODE_FAIL,"订单状态无效");

            ImsTpOrders imsTpOrders1 = new ImsTpOrders();
            imsTpOrders1.setOrderstatus(Integer.parseInt(Constants.PAY_TO_BE_CONFIRMED));
            if (verifiedAttribution) imsTpOrders1.setJokerChannel(channel);
            imsTpOrders1.setCallbackTime((System.currentTimeMillis()/1000)+"");

            //渠道费
            String commissiom = baseCacheController.queryConfig("commissiom", cache);
            if (StringUtil.isNotEmpty(commissiom) && imsTpOrders.getPrice() != null) {
                int commissionRate = Integer.parseInt(commissiom.trim());
                imsTpOrders1.setCommission(commissionRate);
                imsTpOrders1.setCommissionMoney((int) Math.round(imsTpOrders.getPrice() * commissionRate));
            }
            QueryWrapper query = QueryWrapper.create();
            query.and(column(ImsTpOrders::getOrderNo).eq(orderId));

            imsTpOrdersMapper.updateSelectiveByQuery(imsTpOrders1, query);

            Integer count = imsTpOrders.getJokerUnits();
            if(count==null) count=Math.multiplyExact(goodsService.findImsGoodsById(imsTpOrders.getGoodsId().longValue()).getAmount(),imsTpOrders.getCount());
            // 代理礼包沿用下单时的房卡数量；付款状态和房卡余额在同一事务中提交。
            boolean agentPackage = pureJava && Integer.valueOf(3).equals(imsTpOrders.getGoodType());
            if(count<=0 || (!agentPackage && (imsTpOrders.getGoodType() == null || !Set.of(0,1).contains(imsTpOrders.getGoodType())))) throw new IllegalStateException("订单商品无效");
            Long userId             = Long.parseLong(imsTpOrders.getPlayerId().toString());

            Integer goodType = imsTpOrders.getGoodType();
            //如果是房卡场则增加房卡
            if (goodType == 0 || agentPackage) {
                if (pureJava) {
                    baseCacheController.updateRoomCard(userId,count);
                    cardCommissions.record(imsTpOrders);
                    userMapper.updatePingTaiCard(count);
                } else if ("1".equals(ConfigUtil.get("commission.type"))) {
                    userMapper.updatePingTaiCard(count);
                    final double priceCents = imsTpOrders.getPrice() == null ? 0d : imsTpOrders.getPrice() * 100d;
                    final int finalCount = count;
                    com.j.joker.utils.TxSync.afterCommit(() -> {
                        lpupRedis(userId, priceCents, finalCount, orderId);
                        baseCacheController.updateRoomCard(userId, finalCount);
                    });
                } else {
                    String agents = getSanJiAgent(userId);
                    insertIntoImsTpCard(agents, imsTpOrders.getPrice() == null ? 0d : imsTpOrders.getPrice(), userId);
                    userMapper.updatePingTaiCard(count);
                    final int finalCount = count;
                    com.j.joker.utils.TxSync.afterCommit(() -> baseCacheController.updateRoomCard(userId, finalCount));
                }
            }
            //如果是金币就去增加金币
            if(goodType == 1 ) {
                if(pureJava) {
                    var receipt=hallWallet.execute(Math.toIntExact(userId),9,count,0,"order-"+imsTpOrders.getOrderId());
                    if(!"0".equals(receipt.getReturnCode())) throw new IllegalStateException(receipt.getError());
                } else if(!playerGoldRecharge(1,userId,count)) throw new IllegalStateException("数据服务拒绝充值");
                //通知大厅服这个ID的人已经充值了
                try {
                    GameServerUtil.notice2GameServerGoldRec(userId,count);
                }catch (Exception e) {
                    LOG.warn("充值后的大厅刷新通知失败 [{}]",e.getClass().getSimpleName());
                }


                //任务体系,统计玩家的充值房卡的数量
                userMapper.updateRecGoldCount(userId,count);
                userMapper.updatePingTaiGold(count);
            }

            //calcExtract(agentId, userId, 1, chargeRmbAmount, 1);

        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    private void lpupRedis(Long userId, double v, Integer count, String orderId) {
        try {
            JSONObject a = new JSONObject();
            JSONArray jsonArray = new JSONArray();
            JSONObject jsonb = new JSONObject();
            jsonb.put("controlType","gold_bill");
            JSONObject jsonc = new JSONObject();
            jsonc.put("createTime",(System.currentTimeMillis()/1000)+"");
            jsonc.put("deskNo",orderId);
            jsonc.put("type",2);
            jsonc.put("dizhu",count);
            JSONArray jsonArray2 = new JSONArray();
            JSONObject jsond = new JSONObject();
            jsond.put("gold",(int)v);
            jsond.put("uid",userId);
            jsonArray2.add(jsond);
            jsonc.put("userIds",jsonArray2);
            jsonb.put("data",jsonc);
            jsonArray.add(jsonb);
            a.put("insertList",jsonArray);
            a.put("updateList",null);
            RedisUtil.getRu().lpush("DB_QUEUE",a.toJSONString());
        }catch (Exception e ) {
            LOG.warn("原生房卡分销入队失败 [{}]",e.getClass().getSimpleName());
        }finally {

        }

    }

    public void insertIntoImsTpCard(String agent, double priceYuan, Long userId) {
        ICache cache = null;
        long money = java.math.BigDecimal.valueOf(priceYuan).movePointRight(2)
                .setScale(0, java.math.RoundingMode.HALF_UP).longValueExact();
        try {
            cache = CacheManager.getCache();
            Map<String, String> map = cache.hgetAll(Constants.COMMISSIONS);
            if (map == null || map.isEmpty()) {
                CommissionVo vo = userMapper.selectImsCommission();
                cache.hset(Constants.COMMISSIONS, Constants.COMMISSIONS1, vo.getCommission1().toString());
                cache.hset(Constants.COMMISSIONS, Constants.COMMISSIONS2, vo.getCommission2().toString());
                cache.hset(Constants.COMMISSIONS, Constants.COMMISSIONS3, vo.getCommission3().toString());
                map = cache.hgetAll(Constants.COMMISSIONS);
            }
            ImsTpCard imsTpCard = new ImsTpCard();
            imsTpCard.setUserId(userId);
            String[] agents = agent == null || agent.isBlank() ? new String[0] : agent.split(",");
            imsTpCard.setMoney(money);
            long rate1 = Long.parseLong(map.getOrDefault(Constants.COMMISSIONS1, "0"));
            long rate2 = Long.parseLong(map.getOrDefault(Constants.COMMISSIONS2, "0"));
            long rate3 = Long.parseLong(map.getOrDefault(Constants.COMMISSIONS3, "0"));
            if (agents.length == 0 || "1".equals(agents[0].trim())) {
                imsTpCard.setAgentId(1);
                imsTpCard.setAgentInCome(0);
                imsTpCard.setParentId(1);
                imsTpCard.setParentInCome(0);
                imsTpCard.setGrandParentId(1);
                imsTpCard.setGrandParentInCome(0);
                imsTpCard.setSurplus(Math.toIntExact(money));
            } else if (agents.length < 2 || "1".equals(agents[1].trim())) {
                int aId = Integer.parseInt(agents[0].trim());
                int a = Math.toIntExact(money * rate1 / 100L);
                imsTpCard.setAgentId(aId);
                userMapper.updateCommissionsCardA(aId, a);
                imsTpCard.setAgentInCome(a);
                imsTpCard.setParentId(1);
                imsTpCard.setParentInCome(0);
                imsTpCard.setGrandParentId(1);
                imsTpCard.setGrandParentInCome(0);
                imsTpCard.setSurplus(Math.toIntExact(money - a));
            } else if (agents.length < 3 || "1".equals(agents[2].trim())) {
                int aId = Integer.parseInt(agents[0].trim());
                int pId = Integer.parseInt(agents[1].trim());
                int a = Math.toIntExact(money * rate1 / 100L);
                int b = Math.toIntExact(money * rate2 / 100L);
                imsTpCard.setAgentId(aId);
                userMapper.updateCommissionsCardA(aId, a);
                imsTpCard.setAgentInCome(a);
                imsTpCard.setParentId(pId);
                userMapper.updateCommissionsCardB(pId, b);
                imsTpCard.setParentInCome(b);
                imsTpCard.setGrandParentId(1);
                imsTpCard.setGrandParentInCome(0);
                imsTpCard.setSurplus(Math.toIntExact(money - a - b));
            } else {
                int aId = Integer.parseInt(agents[0].trim());
                int pId = Integer.parseInt(agents[1].trim());
                int gId = Integer.parseInt(agents[2].trim());
                int a = Math.toIntExact(money * rate1 / 100L);
                int b = Math.toIntExact(money * rate2 / 100L);
                int c = Math.toIntExact(money * rate3 / 100L);
                imsTpCard.setAgentId(aId);
                userMapper.updateCommissionsCardA(aId, a);
                imsTpCard.setAgentInCome(a);
                imsTpCard.setParentId(pId);
                userMapper.updateCommissionsCardB(pId, b);
                imsTpCard.setParentInCome(b);
                imsTpCard.setGrandParentId(gId);
                userMapper.updateCommissionsCardC(gId, c);
                imsTpCard.setGrandParentInCome(c);
                imsTpCard.setSurplus(Math.toIntExact(money - a - b - c));
            }
            userMapper.insertIntoImsTpGold(imsTpCard);
        } catch (Exception e) {
            LOG.error("记录传统房卡三级分佣失败 userId={}", userId, e);
            throw new IllegalStateException("记录房卡分佣失败", e);
        } finally {
            if (cache != null) CacheManager.releaseCache(cache);
        }
    }

    public String getSanJiAgent(Long userId) {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            String agents = cache.hget(Constants.SANJIFENXIAO, userId.toString());
            if(StringUtil.isEmpty(agents)) {
                TUser tUser = userMapper.findById(userId);
                if (null == tUser || StringUtil.isEmpty(tUser.getAgentId())) {
                    return "1,1,1";
                }else {
                    int x = Integer.parseInt(tUser.getAgentId() + "");
                    if (x <= 1) {
                        return "1,1,1";
                    }
                    int rawY = userMapper.selectImsTpUserById(tUser.getAgentId());
                    int y = rawY <= 1 ? 1 : rawY;
                    int rawZ = y <= 1 ? 1 : userMapper.selectImsTpUserById((long) y);
                    int z = rawZ <= 1 ? 1 : rawZ;
                    String s = x + "," + y + "," + z;
                    cache.hset(Constants.SANJIFENXIAO,userId.toString(),s);
                    return s;
                }
            }else {
                return agents;
            }

        }catch (Exception e ) {
            LOG.error("读取代理关系失败 userId={}", userId, e);
            throw new IllegalStateException("读取代理关系失败", e);
        }finally {
            if (cache != null) CacheManager.releaseCache(cache);
        }
    }

    public boolean playerGoldRecharge(int i, Long userId, Integer count) throws IOException {
        if (userId == null || count == null) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, "金币充值参数无效");
        }
        int port = Integer.parseInt(GAME_SERVER_port.trim());
        try (Socket socket = new Socket()) {
            socket.connect(new java.net.InetSocketAddress(GAME_SERVER_IP, port), 5000);
            socket.setSoTimeout(10000);
            OutputStream out = socket.getOutputStream();
            java.io.DataInputStream in = new java.io.DataInputStream(socket.getInputStream());
            byte[] packet = updateCoin(i, Math.toIntExact(userId), count);
            out.write(packet);
            out.flush();

            // 严格读取完整 22 字节头+状态响应，防止 EOF/短读留下零字节误判为充值成功
            byte[] b = new byte[22];
            in.readFully(b);
            if (b[4] != (byte) 'B' || b[5] != (byte) 'Y') {
                throw new IOException("游戏数据服响应帧头无效");
            }
            return b[21] == 0;
        } catch (InfServerException e) {
            throw e;
        } catch (Exception e) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, e.getMessage());
        }

    }

    private static byte[] updateCoin(int count,int uid, int amount) {
        List<Byte> packet = initUpdatePacketHeadByPlayers();
        initUpdateCoinPacketBodyByPlayers(packet, count,uid, amount);
        Integer length = packet.size();
        byte[] array = new byte[length];
        for (int i = 0; i < length; i++) {
            array[i] = packet.get(i);
        }
        byte[] b = intToBytes(length - 4);
        for (int i = 0; i < b.length; i++) {
            array[i] = b[i];
        }
        return array;
    }

    private static void initUpdateCoinPacketBodyByPlayers(List<Byte> content,int count, int userId, int amount) {

        content.add((byte)count);
        //mid
        writeInt(content,userId);
        //money
        writeInt(content, amount);
    }

    private static void writeInt(List<Byte> packet, int value) {
        byte[] b = intToBytes(value);
        for (byte c : b) {
            packet.add(c);
        }
    }
    static void writeShort(List<Byte> packet, int value) {
        packet.add((byte) ((value >> 8) & 0xFF));
        packet.add((byte) (value & 0xFF));
    }

    private static byte[] intToBytes(int value) {
        byte[] src = new byte[4];
        src[0] = (byte) ((value >> 24) & 0xFF);
        src[1] = (byte) ((value >> 16) & 0xFF);
        src[2] = (byte) ((value >> 8) & 0xFF);
        src[3] = (byte) (value & 0xFF);
        return src;
    }

    private static List<Byte> initUpdatePacketHeadByPlayers() {
        List<Byte> list = new ArrayList<Byte>();
        addZeros(4, list);
        // BY
        list.add((byte) 'B');
        list.add((byte) 'Y');
        // version
        list.add((byte) 0);
        list.add((byte) 1);

        // Cmd
        addZeros(2, list);
        list.add((byte) 0x10);
        list.add((byte) 0x0B);

        // gameid
        addZeros(2, list);

        // regionid
        addZeros(2, list);

        // deviceid
        addZeros(1, list);

        // code
        addZeros(1, list);
        return list;
    }

    private static List<Byte> initHeader(int A, int B) {
        List<Byte> list = new ArrayList<Byte>();
        addZeros(4, list);
        // BY
        list.add((byte) 'B');
        list.add((byte) 'Y');
        // version
        list.add((byte) 0);
        list.add((byte) 1);

        // Cmd
        addZeros(2, list);
        list.add((byte) A);
        list.add((byte) B);

        // gameid
        addZeros(2, list);

        // regionid
        addZeros(2, list);

        // deviceid
        addZeros(1, list);

        // code
        addZeros(1, list);
        return list;
    }

    private static void addZeros(int num, List<Byte> list) {
        for (int i = 0; i < num; i++) {
            list.add((byte) 0);
        }
    }

    /**
     * 递归计算代理分成
     * @param agentId         代理ID
     * @param userId          玩家ID
     * @param isBindAgent     是否是玩家绑定的代理
     * @param chargeRmbAmount 充值金额rmb，单位分
     * @param curRound        当前算了第几轮
     * @throws Exception
     */
    private void calcExtract(Long agentId, Long userId, int isBindAgent, Integer chargeRmbAmount, Integer curRound) throws Exception {
        calcExtract(agentId, userId, isBindAgent, chargeRmbAmount, curRound, new java.util.HashSet<>());
    }

    private void calcExtract(Long agentId, Long userId, int isBindAgent, Integer chargeRmbAmount,
                             Integer curRound, java.util.Set<Long> visited) throws Exception {
        if (agentId == null || !visited.add(agentId)) {
            return;
        }
        Long parentAgentId = secUserMapper.queryParentIdByUserId(agentId);
        Integer agentLevel = secUserMapper.queryAgentLevelByAgentId(agentId);
        if (agentLevel == null) {
            return;
        }
        int totalLayer = 100;
        int curLayer   = 0;
        while (agentLevel != null && agentLevel > 1 && curRound >= 4) {
            if (curLayer >= totalLayer) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "代理层级关系过长！");
            }
            curLayer++;
            if (parentAgentId == null || !visited.add(parentAgentId)) {
                return;
            }
            agentId        = parentAgentId;
            agentLevel     = secUserMapper.queryAgentLevelByAgentId(agentId);
            parentAgentId  = secUserMapper.queryParentIdByUserId(agentId);
        }
        if (agentLevel == null) {
            return;
        }
        Double rate        = queryRateByRound(curRound, agentLevel);
        Double ticheng    = chargeRmbAmount * rate;
        TRechargeTiChengFlow rechargeTichengFlow = new TRechargeTiChengFlow();
        rechargeTichengFlow.setAgentId(agentId);
        rechargeTichengFlow.setPlayerId(userId);
        rechargeTichengFlow.setIsBinding(isBindAgent);
        rechargeTichengFlow.setRechargeNumber(chargeRmbAmount);
        rechargeTichengFlow.setTicheng(ticheng);
        rechargeTichengFlow.setDate(new Date());
        tichengFlowMapper.insert(rechargeTichengFlow);
        if (agentLevel > 1 && parentAgentId != null) {
            calcExtract(parentAgentId, userId, 0, chargeRmbAmount, curRound + 1, visited);
        }
    }

    /**
     * 根据当前第几轮返回当前分成比例
     * @param curRound
     * @return
     * @throws Exception
     */
    private Double queryRateByRound(Integer curRound, Integer agentLevel) throws Exception {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            Double vLevel1 = baseCacheController.getDoubleConfig("agentExtractLevelOne", cache);
            Double vLevel2 = baseCacheController.getDoubleConfig("agentExtractLevelTwo", cache);
            Double vLevel3 = baseCacheController.getDoubleConfig("agentExtractLevelThree", cache);
            Double vLevel4 = baseCacheController.getDoubleConfig("agentExtractLevelFour", cache);
            Double rate    = 0.0;
            switch (curRound) {
                case 1:
                    if (agentLevel == 1) {
                        rate = vLevel4 + vLevel3 + vLevel2 + vLevel1;
                    } else if (agentLevel == 2) {
                        rate = vLevel4 + vLevel3 + vLevel2;
                    } else if (agentLevel == 3) {
                        rate = vLevel4 + vLevel3;
                    } else if (agentLevel >= 4) {
                        rate = vLevel4;
                    }
                    break;
                case 2:
                case 3:
                case 4:
                    if (agentLevel == 1) {
                        rate = vLevel1;
                    } else if (agentLevel == 2) {
                        rate = vLevel2;
                    } else if (agentLevel == 3) {
                        rate = vLevel3;
                    }
                    break;
            }
            return rate;
        } catch (Exception e) {
            throw e;
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    public boolean setPlayerGameStatus(Integer playerId1) throws IOException {
        if (playerId1 == null) return false;
        String port = ConfigUtil.get("userServer.port" + Math.floorMod(playerId1, 10));
        try (Socket socket = new Socket()) {
            socket.connect(new java.net.InetSocketAddress(GAME_SERVER_IP, Integer.parseInt(port)), 3000);
            socket.setSoTimeout(10 * 1000);
            socket.setTcpNoDelay(true);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();
            List<Byte> bytes = initHeader(0x01, 0x13);
            byte[] packet = initPlayerStatusBoby(bytes, playerId1);

            out.write(packet);
            out.flush();

            var reply = new java.io.DataInputStream(in);
            int length = reply.readInt();
            if (length < 18 || length > 65536) return false;
            byte[] body = new byte[length];
            reply.readFully(body);
            var frame = java.nio.ByteBuffer.wrap(body);
            return frame.getShort(0) == 0x4259 && frame.getInt(14) <= 0;
        } catch (Exception e) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, e.getMessage());
        }
    }

    public void changePlayerGameStatus(Integer playerId1) throws IOException {
        if (playerId1 == null) return;
        String port = ConfigUtil.get("userServer.port" + Math.floorMod(playerId1, 10));
        try (Socket socket = new Socket()) {
            socket.connect(new java.net.InetSocketAddress(GAME_SERVER_IP, Integer.parseInt(port)), 3000);
            socket.setSoTimeout(10 * 1000);
            socket.setTcpNoDelay(true);
            OutputStream out = socket.getOutputStream();
            List<Byte> bytes = initHeader(0x01, 0x99);
            byte[] packet = initChangePlayerStatusBoby(bytes, playerId1);

            out.write(packet);
            out.flush();
        } catch (Exception e) {
            throw new InfServerException(Constants.RETURN_CODE_FAIL, e.getMessage());
        }
    }

    private byte[] initPlayerStatusBoby(List<Byte> bytes, int playerId1) {

        writeInt(bytes,10);
        writeShort(bytes,1000);
        writeInt(bytes,10);
        writeInt(bytes,playerId1);

        Integer length = bytes.size();
        byte[] array = new byte[length];
        for (int i = 0; i < length; i++) {
            array[i] = bytes.get(i);
        }
        byte[] b = intToBytes(length - 4);
        for (int i = 0; i < b.length; i++) {
            array[i] = b[i];
        }
        return array;
    }
    private byte[] initChangePlayerStatusBoby(List<Byte> bytes, int playerId1) {

        writeShort(bytes,1000);
        writeInt(bytes,-1);
        writeInt(bytes,playerId1);

        Integer length = bytes.size();
        byte[] array = new byte[length];
        for (int i = 0; i < length; i++) {
            array[i] = bytes.get(i);
        }
        byte[] b = intToBytes(length - 4);
        for (int i = 0; i < b.length; i++) {
            array[i] = b[i];
        }
        return array;
    }
}
