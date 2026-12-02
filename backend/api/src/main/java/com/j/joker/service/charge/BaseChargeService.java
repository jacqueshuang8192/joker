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
            if (channel!=null && (paid==null || java.math.BigDecimal.valueOf(imsTpOrders.getPrice()).compareTo(new java.math.BigDecimal(paid))!=0))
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
            if (StringUtil.isNotEmpty(commissiom)) {
                imsTpOrders1.setCommission(Integer.parseInt(commissiom));
                imsTpOrders1.setCommissionMoney((int) (imsTpOrders.getPrice()*Integer.parseInt(commissiom)));
            }
            QueryWrapper query = QueryWrapper.create();
            query.and(column(ImsTpOrders::getOrderNo).eq(orderId));

            imsTpOrdersMapper.updateSelectiveByQuery(imsTpOrders1, query);

            Integer count = imsTpOrders.getJokerUnits();
            if(count==null) count=Math.multiplyExact(goodsService.findImsGoodsById(imsTpOrders.getGoodsId().longValue()).getAmount(),imsTpOrders.getCount());
            // 代理礼包沿用下单时的房卡数量；付款状态和房卡余额在同一事务中提交。
            boolean agentPackage = pureJava && Integer.valueOf(3).equals(imsTpOrders.getGoodType());
            if(count<=0 || (!agentPackage && !Set.of(0,1).contains(imsTpOrders.getGoodType()))) throw new IllegalStateException("订单商品无效");
            Long userId             = Long.parseLong(imsTpOrders.getPlayerId().toString());

            Integer goodType = imsTpOrders.getGoodType();
            //如果是房卡场则增加房卡
            if (goodType == 0 || agentPackage) {
                if (pureJava) {
                    baseCacheController.updateRoomCard(userId,count);
                    cardCommissions.record(imsTpOrders);
                    userMapper.updatePingTaiCard(count);
                } else if ("1".equals(ConfigUtil.get("commission.type"))) {
                    lpupRedis(userId,imsTpOrders.getPrice()*100,count,orderId);
                    userMapper.updatePingTaiCard(count);
                    baseCacheController.updateRoomCard(userId,count);
                } else {
                    String agents = getSanJiAgent(userId);
                    baseCacheController.updateRoomCard(userId,count);
                    insertIntoImsTpCard(agents,imsTpOrders.getPrice()*100,userId);
                    userMapper.updatePingTaiCard(count);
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

    public void insertIntoImsTpCard(String agent, double v,Long userId) {
        ICache cache = null;
        int money = (int)v;
        try {
            cache = CacheManager.getCache();
                Map<String, String> map = cache.hgetAll(Constants.COMMISSIONS);
                if (map.isEmpty()) {
                    CommissionVo vo =  userMapper.selectImsCommission();
                    cache.hset(Constants.COMMISSIONS,Constants.COMMISSIONS1,vo.getCommission1().toString());
                    cache.hset(Constants.COMMISSIONS,Constants.COMMISSIONS2,vo.getCommission2().toString());
                    cache.hset(Constants.COMMISSIONS,Constants.COMMISSIONS3,vo.getCommission3().toString());
                    map = cache.hgetAll(Constants.COMMISSIONS);
                }
                ImsTpCard imsTpCard = new ImsTpCard();
                imsTpCard.setUserId(userId);
            String[] agents = agent.split(",");
            imsTpCard.setMoney(Long.parseLong(money+""));
                if ( agents.length < 0 || "1".equals(agents[0].trim())) {
                    imsTpCard.setAgentId(1);
                    imsTpCard.setAgentInCome(0);
                    imsTpCard.setParentId(1);
                    imsTpCard.setParentInCome(0);
                    imsTpCard.setGrandParentId(1);
                    imsTpCard.setGrandParentInCome(0);
                    imsTpCard.setSurplus(money);
                }else if ("1".equals(agents[1].trim()) ) {
                    imsTpCard.setAgentId(Integer.parseInt(agents[0].trim()));
                    int i = money * Integer.parseInt(map.get(Constants.COMMISSIONS1)) / 100;
                    userMapper.updateCommissionsCardA(Integer.parseInt(agents[0].trim()),i);
                    imsTpCard.setAgentInCome(i);
                    imsTpCard.setParentId(1);
                    imsTpCard.setParentInCome(0);
                    imsTpCard.setGrandParentId(1);
                    imsTpCard.setGrandParentInCome(0);
                    imsTpCard.setSurplus(money-i);
                }else if ("1".equals(agents[2].trim()) ) {
                    imsTpCard.setAgentId(Integer.parseInt(agents[0].trim()));
                    int a = money * Integer.parseInt(map.get(Constants.COMMISSIONS1)) / 100;
                    userMapper.updateCommissionsCardA(Integer.parseInt(agents[0].trim()),a);
                    imsTpCard.setAgentInCome(a);
                    imsTpCard.setParentId(Integer.parseInt(agents[1].trim()));
                    int b = money * Integer.parseInt(map.get(Constants.COMMISSIONS2)) / 100;
                    userMapper.updateCommissionsCardB(Integer.parseInt(agents[1].trim()),b);
                    imsTpCard.setParentInCome(b);
                    imsTpCard.setGrandParentId(1);
                    imsTpCard.setGrandParentInCome(0);
                    imsTpCard.setSurplus(money-a-b);
                }else {
                    imsTpCard.setAgentId(Integer.parseInt(agents[0].trim()));
                    int a = money * Integer.parseInt(map.get(Constants.COMMISSIONS1)) / 100;
                    userMapper.updateCommissionsCardA(Integer.parseInt(agents[0].trim()),a);
                    imsTpCard.setAgentInCome(a);
                    imsTpCard.setParentId(Integer.parseInt(agents[1].trim()));
                    int b = money * Integer.parseInt(map.get(Constants.COMMISSIONS2)) / 100;
                    userMapper.updateCommissionsCardB(Integer.parseInt(agents[1].trim()),b);
                    imsTpCard.setParentInCome(b);
                    imsTpCard.setGrandParentId(Integer.parseInt(agents[2].trim()));
                    int c = money * Integer.parseInt(map.get(Constants.COMMISSIONS3)) / 100;
                    userMapper.updateCommissionsCardC(Integer.parseInt(agents[2].trim()),c);
                    imsTpCard.setGrandParentInCome(c);
                    imsTpCard.setSurplus(money-a-b-c);
                }
                userMapper.insertIntoImsTpGold(imsTpCard);
        }catch (Exception e ) {

        }finally {
            CacheManager.releaseCache(cache);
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
                    int x = Integer.parseInt(tUser.getAgentId()+"");
                    int y = userMapper.selectImsTpUserById(tUser.getAgentId());
                    int z = userMapper.selectImsTpUserById(Long.parseLong(y + ""));
                    String s =  x+","+y+","+z;
                    cache.hset(Constants.SANJIFENXIAO,userId.toString(),s);
                    return s;
                }
            }else {
                return agents;
            }

        }catch (Exception e ) {
            LOG.warn("读取代理关系失败 [{}]",e.getClass().getSimpleName());
        }finally {
            CacheManager.releaseCache(cache);
        }
        return null;
    }

    public boolean playerGoldRecharge(int i, Long userId, Integer count) throws IOException {
        //		Socket socket = SocketPool.getSocket();
        Socket socket = new Socket(GAME_SERVER_IP, Integer.parseInt(GAME_SERVER_port));
        OutputStream out = socket.getOutputStream();
        InputStream in = socket.getInputStream();
        try {
            byte[] packet = updateCoin(i,Integer.parseInt(userId.toString()), count);
            out.write(packet);
            out.flush();

            byte[] b = new byte[1024];
            in.read(b);
            //boolean result = false;
            //result = isValidResponse(b);
            Boolean result = b[21] <= 0 ? true : false;

            return result;
        } catch (Exception e) {
//			throw e;
            throw new InfServerException(Constants.RETURN_CODE_FAIL, e.getMessage());
        } finally {
//			SocketPool.returnSocket(socket);
            out.close();
            in.close();
            socket.close();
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
    private static void writeShort(List<Byte> packet, int value) {
        byte[] b = intToBytes(value);
        int i = 0;
        for (byte c : b) {
            if (i > 1) {
                break;
            }
            packet.add(c);
            i++;
        }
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
        if (agentId == null) {
            return;
        }
        Long parentAgentId = secUserMapper.queryParentIdByUserId(agentId);
        Integer agentLevel = secUserMapper.queryAgentLevelByAgentId(agentId);
        int totalLayer = 100;
        int curLayer   = 0;
        while (agentLevel > 1 && curRound >= 4) {
            if (curLayer < totalLayer) {
                agentId        = parentAgentId;
                agentLevel     = secUserMapper.queryAgentLevelByAgentId(agentId);
                parentAgentId  = secUserMapper.queryParentIdByUserId(agentId);
            } else {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "代理层级关系过长！");
            }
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
        if (agentLevel > 1) {
            calcExtract(parentAgentId, userId, 0, chargeRmbAmount, curRound + 1);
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
        String port = ConfigUtil.get("userServer.port" + playerId1%10);
        Socket socket = new Socket(GAME_SERVER_IP, Integer.parseInt(port));
        socket.setSoTimeout(10*1000);
        OutputStream out = socket.getOutputStream();
        InputStream in = socket.getInputStream();
        try {
            List<Byte> bytes = initHeader(0x01, 0x13);
            byte[] packet = initPlayerStatusBoby(bytes,playerId1);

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
//			throw e;
            throw new InfServerException(Constants.RETURN_CODE_FAIL, e.getMessage());
        } finally {
//			SocketPool.returnSocket(socket);
            out.close();
            in.close();
            socket.close();
        }
    }

    public void changePlayerGameStatus(Integer playerId1) throws IOException {
        String port = ConfigUtil.get("userServer.port" + playerId1%10);
        Socket socket = new Socket(GAME_SERVER_IP, Integer.parseInt(port));
        socket.setSoTimeout(10*1000);
        OutputStream out = socket.getOutputStream();
        InputStream in = socket.getInputStream();
        try {
            List<Byte> bytes = initHeader(0x01, 0x99);
            byte[] packet = initChangePlayerStatusBoby(bytes,playerId1);

            out.write(packet);
            out.flush();

            byte[] b = new byte[1024];
//            in.read(b);
//            Boolean result = b[21] <= 0 ? true : false;

//            return result;
        } catch (Exception e) {
//			throw e;
            throw new InfServerException(Constants.RETURN_CODE_FAIL, e.getMessage());
        } finally {
//			SocketPool.returnSocket(socket);
            out.close();
            in.close();
            socket.close();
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
