package com.j.joker.service.game;


import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.j.joker.core.util.ConfigUtil;
import com.j.joker.core.util.RedisUtil;
import com.j.joker.core.util.StringUtil;
import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.BaseCacheController;
import com.j.joker.cache.controller.CommonCacheController;
import com.j.joker.cache.controller.FreeGameCacheController;
import com.j.joker.cache.controller.GroupPlayerCacheController;
import com.j.joker.cache.model.CacheGameActivity;
import com.j.joker.cache.redis.CacheRedisImp;
import com.j.joker.constants.Constants;
import com.j.joker.controller.playerGroup.ClubConstant;
import com.j.joker.impl.groupgame.GroupGameImpl;
import com.j.joker.interfaces.IGroupGame;
import com.j.joker.mapper.*;
import com.j.joker.model.*;
import com.j.joker.service.common.UserService;
import com.j.joker.service.playerGroup.TGroupGameconfigService;
import com.j.joker.service.playerGroup.TGroupPlayerService;
import com.j.joker.service.playerGroup.TPlayerGroupService;
import com.j.joker.utils.CommonUtil;
import com.j.joker.utils.GameServerUtil;
import com.j.joker.utils.InfServerException;
import com.j.joker.utils.OSSUtil;
import com.j.joker.vo.request.common.MapVo;
import com.j.joker.vo.response.Response;
import com.j.joker.vo.response.game.GameRankVo;
import org.apache.commons.lang3.StringUtils;
import org.apache.log4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import com.mybatisflex.core.query.QueryWrapper;
import static com.mybatisflex.core.query.QueryMethods.column;

import java.util.*;
/**
 * Created by ceeuoo on 8/19/2016.
 */
@Service
public class FreeGameService {
    @org.springframework.beans.factory.annotation.Value("${JOKER_PURE_JAVA:false}")
    private boolean pureJava;
	@Autowired
	private com.j.joker.rooms.application.DouniuRoomPasswordService douniuPasswords;
	private static Logger log = Logger.getLogger(FreeGameService.class);

	@Autowired
	private TFreeGameRoundMapper roundMapper;
	@Autowired
	private TGroupGameMapper groupGameMapper;
	@Autowired
	private TVersionMapper versionMapper;
	@Autowired
	private FreeGameCacheController freeGameCacheController;
	@Autowired
	private TFreeGameResultMapper freeGameResultMapper;
	@Autowired
	private CommonCacheController commonCacheController;
	@Autowired
	private TActivityMapper activityMapper;
	@Autowired
	private TFreeGameActivityMapper freeGameActivityMapper;
	@Autowired
	private BaseCacheController baseCacheController;
	@Autowired
	private TGameMapper gameMapper;
	@Autowired
	private TUserMapper userMapper;
	@Autowired
	private UserService userService;
	@Autowired
	private TGroupPlayerService groupPlayerService;
	@Autowired
	private TGroupPlayerMapper groupPlayerMapper;
	@Autowired
	private TGroupGameconfigService gameconfigService;
	@Autowired
	private GroupPlayerCacheController groupPlayerCacheController;
	@Autowired
	private TPlayerGroupService playerGroupService;
	@Autowired
	private com.j.joker.mapper.TPlayerGroupMapper playerGroupMapper;

	@Autowired
	private TFreeGameTotalMapper freeGameTotalMapper;
	@Autowired
	private TGameConfigMapper gameConfigMapper;

	private static String createLock = "creatLock";
	private static String FREE_GAME_ROUND_ = "FREE_GAME_ROUND_";
	private static final String GAME_ROUND_KEY = "USERPLAY_ROUND_";
	public static final String GAME_EXTEND_ACTIVITY = "GAME_EXTEND_ACTIVITY";
	static final transient Object lock = new Object();

    /** 收费及赠分参数统一来自当前俱乐部启用的模板。 */
    private void applyClubFeeTemplate(JSONObject rules, Integer group, Integer config, Integer level) throws InfServerException {
        JSONObject template = null;
        if (group != null && group > 0 && config != null && config > 0) {
            TGroupGameconfig stored = gameconfigService.selectOne(config);
            if (stored == null || !group.equals(stored.getGroupId()) || !level.equals(stored.getLevel())
                    || !Integer.valueOf(1).equals(stored.getStatus())) {
                throw new InfServerException(Constants.RETURN_CODE_FAIL, "俱乐部玩法模板不存在或已停用");
            }
            template = JSONObject.parseObject(stored.getConfig());
        }
        if (template != null) {
            for (String field : java.util.List.of("ipXz", "juLi", "joinGamePoint")) {
                rules.remove(field);
                Object value = template.get(field);
                if (value instanceof JSONObject option) value = option.get("optionValue");
                if (value != null) rules.put(field, value);
            }
        }
        for (String field : java.util.List.of("groupType", "profit", "profitType", "profitLimit", "oneOrAll", "rateOrConstant",
                "additionalPoint", "secConstant", "startCost", "startCostOneOrAll", "upBankWater", "downBankWater", "additional_point_from")) {
            rules.remove(field);
            if (template == null || !template.containsKey(field)) continue;
            Object value = template.get(field);
            if (value instanceof JSONObject option) value = option.get("optionValue");
            if (value != null) rules.put(field, value);
        }

    }

    private record CardConfigMatch(boolean hasRoundConfig, Integer cards) {}

    /** 按服务端 t_game_config 查找对应场次、局数与付费方式的房卡配置，防止客户端伪造未配置局数绕过定价。 */
    private CardConfigMatch resolveConfiguredCardCount(Integer level, Integer round, String payType) {
        if (level == null || round == null || gameConfigMapper == null) return new CardConfigMatch(false, null);
        boolean foundRoundGroup = false;
        try {
            String content = gameConfigMapper.qureyCountlByLevel(level.longValue());
            if (StringUtil.isEmpty(content)) return new CardConfigMatch(false, null);
            JSONObject root = JSONObject.parseObject(content);
            if (root == null) return new CardConfigMatch(false, null);
            JSONArray groups = root.getJSONArray("gameConfig");
            if (groups == null) return new CardConfigMatch(false, null);
            boolean isAA = "AA".equalsIgnoreCase(payType);
            for (int i = 0; i < groups.size(); i++) {
                JSONObject section = groups.getJSONObject(i);
                JSONArray configGroups = section == null ? null : section.getJSONArray("configGroup");
                if (configGroups == null) continue;
                for (int j = 0; j < configGroups.size(); j++) {
                    JSONObject item = configGroups.getJSONObject(j);
                    if (item == null || !"round".equals(item.getString("config"))) continue;
                    JSONArray options = item.getJSONArray("configOption");
                    if (options == null || options.isEmpty()) continue;
                    foundRoundGroup = true;
                    for (int k = 0; k < options.size(); k++) {
                        JSONObject opt = options.getJSONObject(k);
                        if (opt != null && round.equals(opt.getInteger("optionValue"))) {
                            Integer cards = isAA ? opt.getInteger("aa_cardCount") : opt.getInteger("cardCount");
                            if (cards == null) cards = opt.getInteger("cardCount");
                            return new CardConfigMatch(true, cards);
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("读取服务端房卡配置失败: level=" + level + ", round=" + round, e);
        }
        return new CardConfigMatch(foundRoundGroup, null);
    }

	/**
	 *  将游戏服json中的数据和录像脚本分离的处理过程，处理后content不包含录像脚本,录像脚本存储至oss
	 *  1.拆解出界面需要的json
	 *  2.将游戏服原始content存入oss，供前端脚本引擎使用，该url仅存储oss中的相对路径
	 *  3.存入数据库
	 */
	public void uploadFreeGameRound(Long activityId, String content, Integer level, Integer index,String replayUrl)
			throws Exception {
		ICache cache = null;
		try {
			cache                  = CacheManager.getCache();
			JSONObject origin      = JSONObject.parseObject(content);
			//换名字  这步可以跳过
			JSONArray array        = setNickname2Json(origin);
			JSONObject contentList = new JSONObject();
			contentList.put("userinfos", array);

			//这步也可以跳过
			for (int i = 0; i < array.size(); i++) {
				JSONObject jObj = array.getJSONObject(i);

				Integer changePoints = jObj.getInteger("changeGold");
				if (changePoints != null) {
					userMapper.increasePoint(jObj.getLongValue("uid"), changePoints);
				}
			}

			TFreeGameRound round = new TFreeGameRound();
			round.setActivityId(activityId);
			round.setContent(contentList.toJSONString());
			round.setReplayUrl(replayUrl);
			round.setLevel(level);
			round.setRoundIndex(index);
			round.setEndTime(new Date());
			if (roundMapper.insert(round) > 0) {
				freeGameCacheController.uploadFreeGameRound(round, cache);
			}
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}

	public void uploadConfigCard(String invitationCode, String content, Integer location)
			throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			String locations = location.toString();
			commonCacheController.uploadConfigCard(invitationCode,content,locations,cache);
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}

	public void uploadFreeGameResult(Long activityId, String content, Integer level) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			TGroupGame groupGames = new TGroupGame();
			groupGames.setLevel(level);
			groupGames = groupGameMapper.selectOne(groupGames);
			Long gameId = groupGames.getGameId();
			Integer oriCoin= groupGames.getOriCoins();
			System.out.println(gameId);
			TGame game = new TGame();
			game.setGameId(gameId);
			game = gameMapper.selectOne(game);
			String gameName = game.getName();
			System.out.println(gameName);
			JSONObject origin = JSONObject.parseObject(content);
			setNickname2Json(origin);
			TFreeGameResult result = new TFreeGameResult();
			result.setActivityId(activityId);
			result.setContent(origin.toJSONString());
			result.setLevel(level);
			result.setName(gameName);
			result.setOriCoins(oriCoin);
			result.setEndDate(new Date());

			QueryWrapper query = QueryWrapper.create();

			query.and(column(TFreeGameResult::getActivityId).eq(activityId));
			// 加排行榜逻辑
			//JSONObject json = JSON.parseObject(content);
			//JSONArray userinfos = json.getJSONArray("userinfos");
			//JSONObject object = null;
			//int score = 0;
			//Long userId = 0L;
			//TGroupGame groupGame = new TGroupGame();
			if (freeGameResultMapper.updateSelectiveByQuery(result, query) > 0) {
				freeGameCacheController.uploadFreeGameResult(result, cache);
			} else {

				if (freeGameResultMapper.insert(result) > 0) {
					freeGameCacheController.uploadFreeGameResult(result, cache);

					//加积分的代理  新项目没有用到积分  所以注释掉了
					//for (int i = 0; i < userinfos.size(); i++) {
					//	object = (JSONObject) userinfos.get(i);
					//Integer point = Integer.parseInt(configMapper.getVValues("giftPointOfGame"));
					//userId = object.getLong("uid");
					//userMapper.updatePoint(userId,point);
					//}

				}
			}




			//for (int i = 0; i < userinfos.size(); i++) {
			//	object = (JSONObject) userinfos.get(i);
			//	score = object.getInteger("score");
			//	userId = object.getLong("uid");
			//	groupGame.setLevel(level);
			//	groupGame = groupGameMapper.selectOne(groupGame);
			//	if (groupGame != null) {
			//		Integer oriCoins = groupGame.getOriCoins();
			//		score = score - oriCoins;
			//
			//	}
			//	Integer win = null;
			//	Integer draw = null;
			//	Integer lose = null;
			//	Integer total = null;
			//	if (score>0) {
			//		win =1;
			//		total =1;
			//		draw=0;
			//		lose =0;
			//	}else if (score==0) {
			//		win =0;
			//		total =1;
			//		draw=1;
			//		lose =0;
			//	}else {
			//		win =0;
			//		total =1;
			//		draw=0;
			//		lose =1;
			//	}



//				TFreeGameTotal freeGameTotal = new TFreeGameTotal();
//				freeGameTotal.setUserId(userId);
//
//				freeGameTotal.setWin(win);
//				freeGameTotal.setDraw(draw);
//				freeGameTotal.setTotal(total);
//				freeGameTotal.setLose(lose);
//				freeGameTotalMapper.insert(freeGameTotal);

//				TFreeGameTotalranking totalranking = new TFreeGameTotalranking();
//				totalranking.setLose(lose);
//				totalranking.setWin(win);
//				totalranking.setDraw(draw);
//				totalranking.setTotal(total);
//				totalranking.setGameId(groupGame.getGameId());
//				totalranking.setUserId(userId);
//				Example example = new Example(TFreeGameTotalranking.class);
//				Example.Criteria criteria = example.createCriteria();
//				criteria.andEqualTo("userId", userId);
//				criteria.andEqualTo("gameId", groupGame.getGameId());
//				int totalReult = freeGameTotalrankingMapper.updateByExample(totalranking, example);
//				if (totalReult == 0) {
//					totalranking.setGameId(groupGame.getGameId());
//					totalranking.setUserId(userId);
//					freeGameTotalrankingMapper.insert(totalranking);
//				}


			//	TFreeGameTotal total1 = new TFreeGameTotal();
			//	total1.setUserId(userId);
			//	total1.setWin(win);
			//	total1.setScore(score);
			//	total1.setDraw(draw);
			//	total1.setLose(lose);
			//	total1.setTotal(total);
			//
			//	Example exp1 = new Example(TFreeGameTotal.class);
			//	Criteria criteria1 = exp1.createCriteria();
			//
			//	criteria1.andEqualTo("userId", userId);
			//	if (freeGameTotalMapper.updateTotal(win, draw, lose, total, userId) == 0) {
			//		freeGameTotalMapper.insert(total1);
			//
			//	}
			//
			//}

		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}

	private JSONArray setNickname2Json(JSONObject origin) {
		JSONArray array        = JSONArray.parseArray(origin.getString("userinfos"));
		for (Object o : array) {
			JSONObject json    = (JSONObject)o;
			Long userId        = json.getLong("uid");
			if (userId != null) {
				TUser user         = userMapper.findById(userId);
				if (user != null) {
					String nickname = user.getNickName();
					json.put("nickName", nickname);
				}
			}
		}
		origin.put("userinfos", array);
		return array;
	}

	private String uploadOss(Long activityId, Integer level, Integer index, String content) throws Exception {
		String replayUrl = CommonUtil.dateFormat(new Date(), "yyyyMM") + "/" + activityId + "_" + level + "_"
				+ index + "_" + CommonUtil.dateFormat(new Date(), "ddHHmmSSSS");
		OSSUtil.simpleUpload(content, replayUrl, ConfigUtil.get("oss.bucketName.replay"));
		return replayUrl;
	}

	public TFreeGameRound queryFreeGameRound(Long activityId, Integer roundIndex) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			TFreeGameRound round = freeGameCacheController.queryFreeGameRound(activityId, roundIndex, cache);
			if (round == null) {
				return null;
			}
			// 前端需要传游戏名
			TFreeGameActivity freeGameActivity = new TFreeGameActivity();
			freeGameActivity.setActivityId(activityId);
			freeGameActivity = freeGameActivityMapper.selectOne(freeGameActivity);
			if (freeGameActivity == null) {
				throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局记录不存在");
			}
			Long gameId = freeGameActivity.getGameId();
			TGame game = gameId == null ? null : baseCacheController.queryGameById(gameId, cache);
			if (game != null) {
				round.setGameName(game.getName());
			}
			return round;
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}

	public TFreeGameResult queryFreeGameResult(Long activityId) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			return freeGameCacheController.queryFreeGameResult(activityId, cache);
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}

	public TVersion queryFreeGameVersion(Long gameId,String invitationCode) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			if (gameId==null && invitationCode ==null) {
				throw new InfServerException(Constants.RETURN_CODE_FAIL, "传入的数据为空");
			}
			if (gameId!=null) {
				TVersion version = versionMapper.queryVersionByGameIds(gameId);
				if (version==null) {
					throw new InfServerException(Constants.RETURN_CODE_FAIL, "该游戏ID不存在");
				}
				return version;
			}

			if (invitationCode!=null) {
				Long gameid = freeGameActivityMapper.queryGameIdByInviteCode(invitationCode);
				if (gameid==null) {
					throw new InfServerException(Constants.RETURN_CODE_FAIL, "该邀请码不存在");
				}
				TVersion versions = versionMapper.queryVersionByGameIds(gameid);
				if (versions==null) {
					throw new InfServerException(Constants.RETURN_CODE_FAIL, "该游戏ID不存在");
				}
				return versions;
			}
			return versionMapper.queryVersionByGameIds(gameId);

		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}

	public List<TFreeGameRound> querRoundsByActivityId(Long activityId) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			return freeGameCacheController.querRoundsByActivityId(activityId, cache);
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}

	public TFreeGameTotal queryTotalGroupGeRenRank(Long userId) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			return freeGameCacheController.queryTotalGroupGeRenRank(userId,  cache);
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}
	public TFreeGameTotal queryTotalGroupGeRenRank2(Long userId) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			return freeGameCacheController.queryTotalGroupGeRenRank2(userId,  cache);
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}

	public List<TFreeGameTotal> queryTotalGroupRank(Long rankcount) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			return freeGameCacheController.queryTotalGroupRank(rankcount,cache);
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}
	public TFreeGameSingleresult queryGeRenSingleResult(Long userId,String startTime,String endTime) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			return freeGameCacheController.queryGeRenSingleResult(userId, startTime,endTime,cache);
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}
	public TFreeGameSingleresult queryGeRenSingleResult2(Long userId,String startTime,String endTime) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			return freeGameCacheController.queryGeRenSingleResult2(userId, startTime,endTime,cache);
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}
	public List<TFreeGameSingleresult> querySingleResult(Long rankcount,String startTime,String endTime) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			return freeGameCacheController.querySingleResult(rankcount,startTime,endTime,cache);
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}


	public List<TFreeGameResult> queryActivitiesByUserId(Long userId) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			return freeGameCacheController.queryActivitiesByUserId(userId, cache);
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}


	public List<TFreeGameRound> queryGoldActivitiesByUserId(Long userId,String currentPage,String pageSize) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();

			int page = Integer.parseInt(currentPage == null ? "0" : currentPage.trim());
			int size = StringUtil.isEmpty(pageSize) ? 10 : Integer.parseInt(pageSize.trim());
			if (page < 1 || page > 100_000 || size < 1 || size > 100) {
				throw new InfServerException(Constants.RETURN_CODE_FAIL,"请输入正确的页数");
			}
			int beginRowIndex = (page - 1) * size;
			//从数据库查找出需要查询的activity记录
			long l = Math.floorMod(userId, 10L);
			List<TFreeGameRound> result = freeGameActivityMapper.selectFreeActivityResultAll(l,userId,beginRowIndex,size);
//			List<MapVo> activityIds = freeGameActivityMapper.selectActivityIds2Gold(l,userId,beginRowIndex,Integer.parseInt(pageSize));
//			System.out.println(activityIds.size() + "----------");

			//从redis中找出数据
//			for (MapVo mv : activityIds) {

			//后期改进  从reids中获取
//				TFreeGameRound A = new TFreeGameRound();
//				String mapKey = mv.getMapKey();
//				String mapValue = mv.getMapValue();
			//String context = cache.hget(FREE_GAME_ROUND_ + mapKey, mapValue);
			//if (StringUtil.isEmpty(context)) {
			//	context = freeGameActivityMapper.selectFreeActivityRound(mapKey,mapValue);
			//}
			//A.setContent(context);
			//A.setActivityId(Long.parseLong(mapKey));
			//A.setRoundIndex(Integer.parseInt(mapValue));
			//result.add(A);
//				A = freeGameActivityMapper.selectFreeActivityRound(mapKey,mapValue);
//				if (A != null ) {
//					result.add(A);
//				}
//			}

			return result;
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}

	public List<TFreeGameRound> queryGoldActivitiesByUserIdAndLevel(Long userId,String currentPage,String pageSize,Long level) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();

			int page = Integer.parseInt(currentPage == null ? "0" : currentPage.trim());
			int size = StringUtil.isEmpty(pageSize) ? 10 : Integer.parseInt(pageSize.trim());
			if (page < 1 || page > 100_000 || size < 1 || size > 100) {
				throw new InfServerException(Constants.RETURN_CODE_FAIL,"请输入正确的页数");
			}
			int beginRowIndex = (page - 1) * size;
			//从数据库查找出需要查询的activity记录
			long l = Math.floorMod(userId, 10L);
			List<TFreeGameRound> result = freeGameActivityMapper.queryGoldActivitiesByUserIdAndLevel(l,userId,beginRowIndex,size,level);


			return result;
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}


	public List<TFreeGameResult> queryCardActivitiesByUserId(Long userId,String currentPage,String pageSize) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();

			int page = Integer.parseInt(currentPage == null ? "0" : currentPage.trim());
			int size = StringUtil.isEmpty(pageSize) ? 10 : Integer.parseInt(pageSize.trim());
			if (page < 1 || page > 100_000 || size < 1 || size > 100) {
				throw new InfServerException(Constants.RETURN_CODE_FAIL,"请输入正确的页数");
			}
			int beginRowIndex = (page - 1) * size;
			//从数据库查找出需要查询的activity记录

			List<TFreeGameResult> result = new ArrayList<TFreeGameResult>();
			long l = Math.floorMod(userId, 10L);
			List<MapVo> activityIds = freeGameActivityMapper.selectActivityIds2Card(l,userId,beginRowIndex,size);

			//从redis中找出数据
			for (MapVo mv : activityIds) {

				//后期改进  从reids中获取
				TFreeGameResult A = new TFreeGameResult();
				String mapKey = mv.getMapKey();
				String mapValue = mv.getMapValue();
				//String context = cache.hget(FREE_GAME_ROUND_ + mapKey, mapValue);
				//if (StringUtil.isEmpty(context)) {
				//	context = freeGameActivityMapper.selectFreeActivityRound(mapKey,mapValue);
				//}
				//A.setContent(context);
				//A.setActivityId(Long.parseLong(mapKey));
				//A.setRoundIndex(Integer.parseInt(mapValue));
				//result.add(A);
				A = freeGameActivityMapper.selectFreeActivityResult(mapKey);
				if (A!= null) {
					result.add(A);
				}
			}

			return result;
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}

	public List<TFreeGameRound> queryCardActivities2RoundByUserI(Long userId, Long activityId, String inviteCode) throws Exception {
		boolean authorizedByInviteCode = false;
		if (!StringUtil.isEmpty(inviteCode)) {
			Long ic2activityId = freeGameActivityMapper.queryActivityIdByInviteCode(inviteCode.trim());
			if (StringUtil.isEmpty(ic2activityId)) {
				throw new InfServerException(Constants.RETURN_CODE_FAIL, "未找到该战绩码对应的对局记录");
			}
			activityId = ic2activityId;
			authorizedByInviteCode = true;
		}

		if (StringUtil.isEmpty(activityId)) {
			throw new InfServerException(Constants.RETURN_CODE_FAIL, "该战绩不存在...");
		}

		if (!authorizedByInviteCode) {
			// 未持有分享战绩码直接按 activityId 查询时，必须校验调用者是否为房主、参战者或所属联盟成员，阻断遍历战绩 IDOR
			boolean canRead = userId != null && activityMapper.canReadRounds(userId, activityId);
			if (!canRead && userId != null) {
				TActivity act = activityMapper.findById(activityId);
				if (act != null && act.getGroupId() != null && act.getGroupId() > 0) {
					canRead = playerGroupMapper.selectByPlayerIdAndGroupId(userId.intValue(), act.getGroupId()) != null;
				}
			}
			if (!canRead && userId != null) {
				TFreeGameResult summary = freeGameActivityMapper.selectFreeActivityResult(activityId.toString());
				if (summary != null && !StringUtil.isEmpty(summary.getContent())) {
					try {
						JSONObject root = JSONObject.parseObject(summary.getContent());
						JSONArray users = root == null ? null : root.getJSONArray("userinfos");
						if (users != null) {
							for (int i = 0; i < users.size(); i++) {
								JSONObject item = users.getJSONObject(i);
								if (item != null && userId.equals(item.getLong("uid"))) {
									canRead = true;
									break;
								}
							}
						}
					} catch (Exception ignored) {
					}
				}
			}
			if (!canRead) {
				throw new InfServerException(Constants.RETURN_CODE_FAIL, "没有可查看的牌局记录");
			}
		}

		List<TFreeGameRound> list = freeGameActivityMapper.queryCardActivities2RoundByUserI(userId, activityId);
		if (list == null) {
			return Collections.emptyList();
		}

		for (TFreeGameRound round : list) {
			if (!StringUtil.isEmpty(round.getReplayUrl())) {
				round.setReplayUrl(OSSUtil.getFullyHttpUrl(round.getReplayUrl()));
			}
		}

		return list;
	}

	public List<TFreeGameResult> queryActivitiesByOwner(Long userId) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			List<TFreeGameResult> results = freeGameCacheController.queryActivitiesByOwner(userId, cache);
//			for (TFreeGameResult freeGameResult : results) {
//				Map<String, String> stringStringMap = cache.hgetAll(GAME_ROUND_KEY + freeGameResult.getActivityId());
//				String s = JSONObject.toJSONString(stringStringMap);
//				freeGameResult.setJson(s);
//			}
			return results;
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}

	public Integer queryGroupGameStatus(Long activityId) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			TActivity t = activityMapper.findById(activityId);
			if (t == null) {
				throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局不存在");
			}
			return freeGameCacheController.queryGroupGameStatus(t.getOwnerId(), t.getActivityId(), cache);
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}

	public List<FreeGameActivityInfo> queryGroupGameByOwner(Long userId,Integer roomType) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			List<FreeGameActivityInfoForPlayer> sources = freeGameActivityMapper.queryFreeGameByOwner(userId,roomType);

			List<FreeGameActivityInfo> result = new ArrayList<FreeGameActivityInfo>();

			Map<Long, FreeGameActivityInfo> map = new HashMap<Long, FreeGameActivityInfo>();
			for (FreeGameActivityInfoForPlayer s : sources) {
				FreeGameActivityInfo t = map.get(s.getActivityId());

				if (t == null) {
					t = new FreeGameActivityInfo();
					map.put(s.getActivityId(), t);

					t.setActivityId(s.getActivityId());
					t.setCoins(s.getCoins());
					t.setCreatorId(s.getCreatorId());
					t.setCreatorNickname(s.getCreatorNickname());
					t.setCreatorPhotoUrl(s.getCreatorPhotoUrl());
					t.setGameCode(s.getGameCode());
					t.setGameId(s.getGameId());
					t.setGameName(s.getGameName());
					t.setInviteCode(s.getInviteCode());
					t.setIsJoin(s.getIsJoin());
					t.setLevel(s.getLevel());
					t.setName(s.getName());
					t.setRounds(s.getRounds());
					t.setStartDate(s.getStartDate());
					t.setStatus(s.getStatus());
					t.setPlayers(new ArrayList<TActivityUser>());
					t.setCards(s.getCards());
					t.setDiscription(s.getDiscription());

					Map<String, String> stringStringMap = cache.hgetAll(GAME_ROUND_KEY + s.getActivityId());
					t.setJson(JSONObject.toJSONString(stringStringMap));

					result.add(t);
				}

				if (s.getUserId() != null) {
					TActivityUser user = new TActivityUser();
					user.setUserid(s.getUserId());
					user.setNickname(s.getNickname());
					user.setPhoto(s.getPhoto());

					t.getPlayers().add(user);
				}
			}

			return result;
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}

	public void closeGroupGameByOwner(String inviteCode, Long activityId) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			TActivity t = activityMapper.findById(activityId);
			if (t == null) {
				throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局不存在");
			}
			int status = freeGameCacheController.queryGroupGameStatus(t.getOwnerId(), t.getActivityId(), cache);
			if (status == 0) {
				userService.closeFreeGame(inviteCode, activityId + "", "8");
			} else if (status == 1) {
				//调用游戏服务器，解散组局
				TGroupGame gg = baseCacheController.queryGroupGameByGameIdAndLevel(t.getGameId(), t.getLevel(), cache);
				CacheGameActivity gameActivity = commonCacheController.queryGameActivity(inviteCode, cache);

				if (gg == null || gameActivity == null) {
					throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局配置异常或已结束");
				}

				byte[] protocolNo = new byte[2];
				protocolNo[0] = (byte) 0x01;
				protocolNo[1] = (byte) 0x55;

				IGroupGame gameService = new GroupGameImpl(gg.getIp(), gg.getPort(), protocolNo);
				int result = gameService.dissolveRoom(activityId, gameActivity.getTableId());
				if (result != 0) {
					throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局该状态下不能解散，请检查");
				}

				userService.closeFreeGame(inviteCode, activityId + "", "8");
			} else {
				throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局状态异常，请刷新后重试");
			}
		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}

	public void cleanGroupGameStatus(String inviteCode, Long activityId) throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();
			TActivity t = new TActivity();
			t.setActivityId(activityId);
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

			byte[] protocolNo = new byte[2];
			protocolNo[0] = (byte) 0x01;
			protocolNo[1] = (byte) 0x55;

			IGroupGame gameService = new GroupGameImpl(gg.getIp(), gg.getPort(), protocolNo);
			CacheGameActivity gameActivity = commonCacheController.queryGameActivity(inviteCode, cache);
			int result = gameService.dissolveRoom(activityId, gameActivity.getTableId());
			if (result != 0) {
				throw new InfServerException(Constants.RETURN_CODE_FAIL, "清除组局状态失败");
			}

		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}

	}

	public void cleanGroupGameByLevel(int level, String chain) throws Exception {
		if (!"MmeiSshiBbieXxiaJjiBbaDdiao".equals(chain)) {
			throw new Exception("请咨询相关技术人员");
		}

		ICache cache = null;
		try {
			cache = CacheManager.getCache();

			List<CacheGameActivity> list = freeGameActivityMapper.queryNonCloseFreeGameByLevel(level);

			if (list != null) {
				for (CacheGameActivity a : list) {
					commonCacheController.closeFreeGame(a.getInviteCode(), cache);
					freeGameCacheController.delGroupGameStatus(Long.parseLong(a.getCreatorId()), Long.parseLong(a.getGameActivityId()), cache);

					userService.releaseSixCode(a.getInviteCode());
				}

				TActivity t = new TActivity();
				t.setStatus((short)2);
				QueryWrapper query = QueryWrapper.create();

				query.and(column(TActivity::getStatus).eq(0));
				query.and(column(TActivity::getLevel).eq(level));

				activityMapper.updateSelectiveByQuery(t, query);
			}

		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}

	}

	public void cleanAllGroupGame(String chain) throws Exception {
		if (!"MmeiSshiBbieXxiaJjiBbaDdiao".equals(chain)) {
			throw new Exception("请咨询相关技术人员");
		}

		ICache cache = null;
		try {
			cache = CacheManager.getCache();

			List<CacheGameActivity> list = freeGameActivityMapper.queryAllNonCloseFreeGame();

			if (list != null) {
				for (CacheGameActivity a : list) {
					commonCacheController.closeFreeGame(a.getInviteCode(), cache);
					freeGameCacheController.delGroupGameStatus(Long.parseLong(a.getCreatorId()), Long.parseLong(a.getGameActivityId()), cache);

					userService.releaseSixCode(a.getInviteCode());
				}

				TActivity t = new TActivity();
				t.setStatus((short)2);
				QueryWrapper query = QueryWrapper.create();

				query.and(column(TActivity::getStatus).eq(0));

				activityMapper.updateSelectiveByQuery(t, query);
			}

		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}

	}

	public void cleanWaitCloseGroupGame() throws Exception {
		ICache cache = null;
		try {
			cache = CacheManager.getCache();

			Map<String, String> datas = freeGameCacheController.queryWaitCloseGroup(cache);

			if (datas != null) {
				for (String key : datas.keySet()) {
					String value = datas.get(key);

					String[] strs = value.split("_");

					if (strs.length == 3) {
						userService.closeFreeGame(strs[0], strs[1], strs[2]);
					}
				}
			}

		} catch (Exception e) {
			throw e;
		} finally {
			if (cache != null) {
				CacheManager.releaseCache(cache);
			}
		}
	}
//	public Object createFreeGame(String userId, String gameId, Integer level, String name, Integer round, String json,
//			String discription) throws Exception {
//		ICache cache = CacheManager.getCache();
//
//		String inviteCode = null;
//		try {
//			Integer maxPlayerCount = freeGameCacheController.queryMaxPlayerCount(json);
//			if (!roomCardService.isCardEnough(Long.parseLong(userId), level, round,maxPlayerCount)) {
//				throw new InfServerException(Constants.RETURN_CODE_FAIL, "房卡不足");
//			}
//			TGame g = baseCacheController.queryGameById(Long.parseLong(gameId), cache);
//
//			if (gameCacheController.isExistFreeGameCreatedByUserId(userId, cache)) {
//				throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局资源还未释放，请稍后再试");
//			}
//			TGroupGame gg = baseCacheController.queryGroupGameByGameIdAndLevel(Long.parseLong(gameId), level, cache);
//
//			if (gg == null) {
//				throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局配置异常");
//			}
//
//			inviteCode = generateSixCode();
//
//			if ("-1".equals(inviteCode)) {
//				throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局资源不足，请稍后再试");
//			}
//
//			int coins = gg.getCoins();
//			int oriCoins = gg.getOriCoins();
//
//			TActivity t = new TActivity();
//			t.setCreateDate(new Date());
//			t.setStartDate(t.getCreateDate());
//			t.setOwnerId(Long.parseLong(userId));
//			t.setType("1");
//			t.setGameId(Long.parseLong(gameId));
//			t.setLevel(level);
//			t.setActivityName(name);
//			t.setStatus((short) 0);
//
//			activityMapper.insertActivity(t);
//
//			TFreeGameActivity m = new TFreeGameActivity();
//			m.setActivityId(t.getActivityId());
//			m.setCoins(coins);
//			m.setGameId(Long.parseLong(gameId));
//			m.setInviteCode(inviteCode);
//			m.setLevel(level);
//
//			freeGameActivityMapper.insert(m);
//
//			TActivityUser u = new TActivityUser();
//			u.setActivityId(t.getActivityId());
//			u.setUserid(Long.parseLong(userId));
//			u.setStatus((short) 1);
//			activityUserMapper.insert(u);
//
//			byte[] protocolNo = new byte[2];
//			protocolNo[0] = (byte) 0x01;
//			protocolNo[1] = (byte) 0x60;
//
//			String ip = gg.getIp();
//			int port = gg.getPort();
//
//			IGroupGame gameService = new GroupGameImpl(ip, port, protocolNo);
//
//			int tid = gameService.createRoom(Long.parseLong(userId), level, coins, gg.getOriCoins(), inviteCode,
//					t.getActivityId(), round, json);
//
//			if (StringUtils.isNotBlank(discription)) {
//				freeGameCacheController.addFreeGameActivityDiscription(t.getActivityId(), discription, cache);
//			}
//
//			if (tid >= 0) {
//
//				freeGameCacheController.updateMaxPlayerCountByActivityId(t.getActivityId(), maxPlayerCount, cache);
//				freeGameCacheController.addFreeGamePlayerCount(t.getActivityId().toString(), cache);
//				JSONObject game = JSONObject.parseObject(json);
//		        Integer count = game.getInteger("winer_pay");
//		        String rounds = game.getString("round");
//		        String paytype = game.getString("pay_type");
//		        if (rounds != null && count != null && count ==1) {
//		        	commonCacheController.isWiner(t.getActivityId(),rounds,cache);
//				}
//		        String rs = round .toString();
//		        if (rs != null && paytype!=null) {
//		        	commonCacheController.playerRound(t.getActivityId(),rs,paytype,cache);
//				}
//		        if (level==13) {
//		        	String peopleNum = maxPlayerCount .toString();
//			        if (peopleNum != null ) {
//			        	commonCacheController.playerTgDouniuRound(t.getActivityId(),peopleNum,cache);
//					}
//				}
//
//				return commonCacheController.createFreeGameActivity(m, t, g.getCode(), tid, inviteCode, oriCoins,
//						Constants.USER_TYPE_P, "", cache);
//			} else if (tid == -1) {
//				throw new InfServerException(Constants.RETURN_CODE_FAIL, "创建组局的筹码与请求的不符");
//			} else if (tid == -2) {
//				throw new InfServerException(Constants.RETURN_CODE_FAIL, "创建桌子与此分配房间服务器level不同");
//			} else if (tid == -3) {
//				throw new InfServerException(Constants.RETURN_CODE_FAIL, "兑换筹码失败");
//			} else if (tid == -4) {
//				throw new InfServerException(Constants.RETURN_CODE_FAIL, "此用户已经创建桌子");
//			} else {
//				throw new InfServerException(Constants.RETURN_CODE_FAIL, "创建游戏桌失败");
//			}
//		} catch (Exception e) {
//			if (inviteCode != null) {
//				baseCacheController.releaseFreeGameInviteCode(inviteCode, cache);
//			}
//			throw e;
//		} finally {
//			if (cache != null) {
//				CacheManager.releaseCache(cache);
//			}
//		}
//	}

	//public Object createFreeGame(String userId, String gameId, Integer level, String name, Integer round, String json,
	//		String discription) throws Exception {
	//	synchronized (createLock) {
	//		List<FreeGameActivityInfo> histories = userService.viewReganizeGames(userId);
	//		Integer isGold = gameMapper.selectIsGold(gameId);
	//		Integer min_glods = gameMapper.selectMinGlods(gameId);
	//		Integer max_glods = gameMapper.selectMaxGlods(gameId);
	//		if (isGold != null && isGold == 1) {
	//			Long point = userMapper.selectPiontByUSerId(Long.parseLong(userId));
	//			if (point!=null && point< min_glods) {
	//				throw new InfServerException(Constants.RETURN_CODE_FAIL, "积分不足，无法创建");
	//			}
	//			if (point!=null && point> max_glods) {
	//				throw new InfServerException(Constants.RETURN_CODE_FAIL, "你的积分已达到当前分场的上限，请前往更高分场");
	//			}
	//		}
	//		if (!CollectionUtils.isEmpty(histories)) {
	//			throw new InfServerException(Constants.RETURN_CODE_FAIL, "您已经加入了组局");
	//		}
	//
	//		CacheGameActivity obj = (CacheGameActivity)createFreeGameByOthers(userId, gameId, level, name, round, json, discription,null);
	//
	//		userService.joinFreeGame(userId, obj.getInviteCode(), obj.getGameActivityId(), level);
	//
	//		return obj;
	//	}
	//}

	/**
	 * 代开组局
	 * @param userId
	 * @param gameId
	 * @param level
	 * @param name
	 * @param round
	 * @param json
	 * @param discription
	 * @param discription2Server
	 * @param others
	 * @param baseChip
	 * @param groupId
	 * @param password
	 * @param configId
	 * @param extendActivityId
	 * @return
	 * @throws Exception
	 */
	@org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
	public Object createFreeGameByOthers(String userId, String gameId, Integer level, String name, Integer round, String json,
										 String discription,String discription2Server,Integer others,Integer baseChip,Integer groupId,String password,Integer configId,Long extendActivityId) throws Exception {
		ICache cache = CacheManager.getCache();
		Long groupOwerId = 0L;
		String inviteCode = null;
		Long chargedUid = null;
		Integer chargedCards = null;

		try {
			if (others == null || (others != 0 && others != 1)) {
				throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "开房模式参数无效");
			}
			Integer gameType = 0;
			String groupName = "";

			//创建组局的配置,续房的时候使用
			JSONObject gameConfig = new JSONObject();
			gameConfig.put("userId",userId);
			gameConfig.put("gameId",gameId);
			gameConfig.put("level",level);
			gameConfig.put("name",name);
			gameConfig.put("round",round);
			gameConfig.put("discription",discription);
			gameConfig.put("discription2Server",discription2Server);
			gameConfig.put("others",others);
			gameConfig.put("baseChip",baseChip);
			if (groupId != null && groupId <= 0) {
				groupId = null;
			}
			gameConfig.put("groupId",groupId);
			String roomPasswordHash = douniuPasswords.forNewRoom(level, password, extendActivityId);
			if (roomPasswordHash != null) password = "";
			gameConfig.put("password",password);
			gameConfig.put("configId",configId);

			if (!StringUtil.isEmpty(groupId) ) {
				boolean isNotOk = groupPlayerCacheController.isSurpassThresholdValue(cache, groupId, Integer.parseInt(userId));
				if (isNotOk ) {
					throw new InfServerException(Constants.RETURN_CODE_OBJECT_NOT_FOUND_ERROR, "请联系上级,池子不足...");
				}
			}

			TGame g = baseCacheController.queryGameById(Long.parseLong(gameId), cache);
			if (g == null) {
				throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局游戏配置异常...");
			}
			gameType = Integer.parseInt(g.getGameType());

			if (StringUtil.isNotEmpty(groupId)) {
				//初始化玩法配置并强制核验联盟存在性与成员归属，阻断非本盟成员在他人联盟大厅创建房间（含 302 等金币/积分桌）
				TGroupPlayer tgp = groupPlayerMapper.findById(groupId);
				if (StringUtil.isEmpty(tgp)) {
					throw new InfServerException(Constants.RETURN_CODE_OBJECT_NOT_FOUND_ERROR, "联盟不存在");
				}
				JSONObject clubConifg = StringUtil.isEmpty(tgp.getConfig()) ? new JSONObject() : JSONObject.parseObject(tgp.getConfig());
				String clubStatus = clubConifg == null ? null : clubConifg.getString(ClubConstant.club_status);
				if ("0".equals(clubStatus)) {
					throw new InfServerException(Constants.RETURN_CODE_FAIL,"打烊中...");
				}

				if (StringUtil.isEmpty(userId)) {
					userId = tgp.getOwerId() + "";
					gameConfig.put("userId",userId);
				}

				TPlayerGroup callerClubMember = groupPlayerCacheController.queryPlayerClubInfo(groupId, Long.parseLong(userId));
				if (StringUtil.isEmpty(callerClubMember)) {
					throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是该联盟成员，无法创建联盟房间");
				}

				if (!StringUtil.isEmpty(configId)) {
					TGroupGameconfig gameconfig = gameconfigService.selectOne(configId);
					if (StringUtil.isEmpty(gameconfig) || !Objects.equals(gameconfig.getGroupId(), groupId)) {
						throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "联盟玩法模板不存在");
					}
					gameType = gameconfig.getGameType();
					groupName = gameconfig.getName();
				} else if (Integer.valueOf(302).equals(level) && pureJava) {
					// 俱乐部已配置有效 302 玩法模板或关闭自由开桌(is_config=0)时，强制通过模板建桌，防止绕过抽水与防伙牌限制
					boolean customDisabled = clubConifg != null && "0".equals(clubConifg.getString("is_config"));
					List<TGroupGameconfig> clubTemplates = gameconfigService.selectAll(groupId, level, null);
					boolean hasActiveTemplate = clubTemplates != null && clubTemplates.stream()
							.anyMatch(c -> Integer.valueOf(1).equals(c.getStatus()));
					if (customDisabled || hasActiveTemplate) {
						throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "请选择联盟已启用的玩法模板创建房间");
					}
				}
				//玩家积分不足,不允许创建桌子
				JSONObject gameJ = JSONObject.parseObject(json);
				if (gameJ == null) gameJ = new JSONObject();
				gameJ.put("master", tgp.getOwerId());
				if (g.getIsGold() == Constants.CLUD_ROOM) {
					Integer joinGamePoint = gameJ.getInteger("joinGamePoint");
					if (!StringUtil.isEmpty(joinGamePoint)) {
						Double userPoints = groupPlayerCacheController.queryClubPoint(groupId, Integer.parseInt(userId), null);
						double currentPts = userPoints == null ? 0d : userPoints;
						if (joinGamePoint > currentPts && !Integer.valueOf(1).equals(callerClubMember.getIsRobot())) {
							throw new InfServerException(Constants.RETURN_CODE_OBJECT_NOT_FOUND_ERROR, "积分不足，无法创建房间");
						}
					}
				}
				json = gameJ.toJSONString();
			}
			if (Integer.valueOf(302).equals(level)) {
				JSONObject rules = JSONObject.parseObject(json);
				if (rules == null) {
					throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "房间配置格式无效");
				}
				if (pureJava) applyClubFeeTemplate(rules, groupId, configId, level);
                rules.remove("douniuPasswordRequired");
				if (roomPasswordHash != null) rules.put("douniuPasswordRequired", 1);
				json = rules.toJSONString();
			}
			gameConfig.put("json",json);

//			基本都是不用的,要的时候在打开,基本不用
//			if (StringUtil.isNotEmpty(groupId) && "1".equals(ConfigUtil.get("qunzhukaifang"))) {
//				JSONObject jsonObject = groupPlayerService.selectGroupPlayer(groupId);
//				String owerId = jsonObject.getString("owerId");
//				System.out.println(owerId + userId + "!!!!");
//				if (!userId.equals(owerId)) {
//					throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是群主,请邀请群主为您开房!!");
//				}
//			}
			//传入房间类型,如果是房卡场,则不用校验房卡,可以直接创建游戏
			JSONObject parsedJson = JSONObject.parseObject(json);
			if (parsedJson == null) {
				throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "房间配置格式无效");
			}
			Integer maxPlayerCount = freeGameCacheController.queryMaxPlayerCount(json);
			//解析json
			String pay_type = parsedJson.getString("pay_type");
			if (StringUtil.isEmpty(pay_type)) {
				pay_type = "fangka";
			}
			// 仅允许合法的房卡结算模式（fangka / AA），防止传入未知 pay_type 在代开模式下绕过扣卡逻辑
			if (!"fangka".equals(pay_type) && !"AA".equals(pay_type)) {
				throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "扣卡方式参数无效");
			}

			Integer cardCount = parsedJson.getInteger("cardCount");
			if (StringUtil.isEmpty(cardCount)) {
				cardCount = 0;
			}
			if (cardCount < 0) {
				throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "房卡参数无效");
			}
			// 服务端校验并按游戏配置表校准房卡消耗，防止客户端篡改 0 卡或伪造未配置局数绕过定价
			CardConfigMatch configMatch = resolveConfiguredCardCount(level, round, pay_type);
			if (configMatch.cards() != null && configMatch.cards() > 0) {
				cardCount = configMatch.cards();
			}

			String hget = cache.hget(Constants.GAME_CATEGORY_LIST, gameId);
			if (StringUtil.isEmpty(hget)) {
				//如果获取不到这个配置 就重新加载一遍
				cache.del(Constants.GAME_CATEGORY_LIST);
				baseCacheController.queryGame(cache);
				hget = cache.hget(Constants.GAME_CATEGORY_LIST, gameId);
			}
			JSONObject jsonObject1 = StringUtil.isEmpty(hget) ? null : JSONObject.parseObject(hget);
			int roomType = 1;
			if (jsonObject1 != null && !jsonObject1.isEmpty()) {
				Integer isGoldVal = jsonObject1.getInteger("isGold");
				roomType = isGoldVal == null ? 1 : isGoldVal;
			}


//			Long curUid = null;
//			Integer curCard = null;

			if(StringUtil.isEmpty(roomType) || roomType==1) {
				//房卡场不走接口创建房间
			}else {
				if (configMatch.hasRoundConfig() && (configMatch.cards() == null || configMatch.cards() <= 0)) {
					throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "局数配置无效");
				}
				if (cardCount <= 0) {
					throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "您好,游戏配置异常,请联系我们处理!!");
				}
				// 校验俱乐部成员身份，防止非本群成员盗扣其他俱乐部群主房卡
				if (StringUtil.isNotEmpty(groupId)) {
					TPlayerGroup callerMember = groupPlayerCacheController.queryPlayerClubInfo(groupId, Long.parseLong(userId));
					if (callerMember == null) {
						throw new InfServerException(Constants.RETURN_CODE_FAIL, "您不是该联盟成员，无法创建联盟房间");
					}
				}
				//采用同步
				synchronized (log) {
					//  1 : 自开   0 : 代开
					//扣卡机制在成功创建房间的时候才正式扣卡,预防redis不可回滚
					if (others == 1 ) {
						//检测房卡
						long uid = Long.parseLong(userId);
						if ( baseCacheController.queryPlayerRoomCard(uid) < cardCount) {
							throw new InfServerException(Constants.RETURN_CODE_FAIL, "房卡不足");
						}
						baseCacheController.updateRoomCard(uid, -cardCount);
						chargedUid = uid;
						chargedCards = cardCount;
					}else {
						if("fangka".equals(pay_type)) {
							//开房扣群主的房间
							if (StringUtil.isNotEmpty(groupId) && "1".equals(baseCacheController.queryConfig(Constants.curGroupMasterRoomCard,cache)) ) {
								groupOwerId = groupPlayerService.queryGroupOwerId(groupId,cache);
								if (groupOwerId == null || baseCacheController.queryPlayerRoomCard(groupOwerId) < cardCount) {

									throw new InfServerException(Constants.RETURN_CODE_FAIL, "房卡不足");
								}
								baseCacheController.updateRoomCard(groupOwerId, -cardCount);
								chargedUid = groupOwerId;
								chargedCards = cardCount;
							}else  {
								long uid = Long.parseLong(userId);
								if ( baseCacheController.queryPlayerRoomCard(uid) < cardCount) {
									throw new InfServerException(Constants.RETURN_CODE_FAIL, "房卡不足");
								}
								baseCacheController.updateRoomCard(uid, -cardCount);
								chargedUid = uid;
								chargedCards = cardCount;
							}
						}
					}
				}
			}

			//将游戏的名字一起传输到大厅服中
			//String toServer = g.getName() + " " + discription2Server;
			String toServer = null;
			if (StringUtil.isEmpty(discription2Server)) {
				toServer = "";
			}else {
				toServer = discription2Server;
			}



			TGroupGame gg = baseCacheController.queryGroupGameByGameIdAndLevel(Long.parseLong(gameId), level, cache);

			if (gg == null) {
				throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局配置异常");
			}

			inviteCode = generateSixCode();

			if ("-1".equals(inviteCode)) {
				throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局资源不足，请稍后再试");
			}

			int coins = gg.getCoins();
			int oriCoins = gg.getOriCoins();

			TActivity t = new TActivity();
			t.setCreateDate(new Date());
			t.setStartDate(t.getCreateDate());
			t.setOwnerId(Long.parseLong(userId));
			t.setType("1");
			t.setGameId(Long.parseLong(gameId));
			t.setLevel(level);
			t.setActivityName(name);
			t.setStatus((short) 0);
			t.setGameJson(gameConfig.toJSONString());
			t.setExtendActivityId(extendActivityId);
			t.setInviteCode(inviteCode);
			Integer isGold = g.getIsGold();
			if (StringUtil.isNotEmpty(groupId)) {
				t.setRoomType(Constants.CLUD_ROOM);
				t.setGroupId(groupId);
			}else {
				if (isGold == 1) {
					t.setRoomType(Constants.GOLD_ROOM);
				}
				if (isGold == 2 ) {
					t.setRoomType(Constants.CARD_ROOM);
				}
			}

			//如果是房卡场就不用校验房卡了
			if (isGold == 1) {
				t.setCards(0);
			}else {
				t.setCards(cardCount);
			}

			t.setDiscription(discription);
			//如果是房主代开AA扣卡,就不用预扣卡了
			if (others == 0 && "AA".equals(pay_type)) {
				t.setIsDeduct(1);
			}else {
				t.setIsDeduct(0);
			}

			activityMapper.insertActivity(t);
			if (roomPasswordHash != null) douniuPasswords.save(t.getActivityId(), roomPasswordHash);

			TFreeGameActivity m = new TFreeGameActivity();
			m.setActivityId(t.getActivityId());
			m.setCoins(coins);
			m.setGameId(Long.parseLong(gameId));
			m.setInviteCode(inviteCode);
			m.setLevel(level);

			freeGameActivityMapper.insert(m);

			byte[] protocolNo = new byte[2];
//			if (StringUtil.isNotEmpty(password)) {
//				if (password.length() != 6) {
//					throw new InfServerException(Constants.RETURN_CODE_FAIL, "组局配置异常");
//				}
//				protocolNo[0] = (byte) 0x02;
//				protocolNo[1] = (byte) 0x60;
//			}else {
			protocolNo[0] = (byte) 0x01;
			protocolNo[1] = (byte) 0x60;
//			}


			String ip = gg.getIp();
			int port = gg.getPort();

			IGroupGame gameService = new GroupGameImpl(ip, port, protocolNo);

			//将玩家的名字和头像直接传给服务器
			TUser tUser = userMapper.findById(Long.parseLong(userId));
			String creatorNickname = tUser.getNickName();
			String creatorPortrait = tUser.getSmallIcon();
			if (StringUtil.isEmpty(creatorNickname)) {
				creatorNickname = "";
			}
			if (StringUtil.isEmpty(creatorPortrait)) {
				creatorPortrait = "";
			}

			Integer maxCount = g.getMaxPlayerCount();
			JSONObject jsonObject = JSONObject.parseObject(json);
			//配置文件的配置游戏人数不允许超过数据库中设定的人数
			String maxSeatCount = jsonObject.getString("maxSeatCount");
			int SeatCount = maxCount;
			if (maxSeatCount != null && !"".equals(maxSeatCount)) {
				int i = Integer.parseInt(maxSeatCount);
				if (i >= 1 && i <= maxCount) {
					SeatCount = i;
				}
			}

			//最小入场的积分
			Integer minCoinsGold = 	baseCacheController.queryMinCoinsByFenChang(g.getGameId(),baseChip,cache);
			if (StringUtil.isEmpty(minCoinsGold)) {
				minCoinsGold = 0;
			}
			int tid;
			//密码房
//			if (StringUtil.isNotEmpty(password)) {
//				tid = gameService.createRoomByPassword(Long.parseLong(userId), level, baseChip, gg.getOriCoins(), inviteCode,
//						t.getActivityId(), round, json, discription,toServer,minCoinsGold,SeatCount,creatorNickname,creatorPortrait,password);
//			}else {

			if (StringUtil.isEmpty(password)) {
				password = "";
			}
			if (StringUtil.isEmpty(groupId)) {
				groupId = 0;
			}
			if (pureJava && Integer.valueOf(302).equals(level)) {
                JSONObject settings = JSONObject.parseObject(json);
                settings.put("publicGoldTable", Integer.valueOf(1).equals(isGold) && groupId == 0 && roomPasswordHash == null);
                settings.put("reserveOwnerRoute", others == 1 && roomType == 2);
                json = settings.toJSONString();
            }
            tid = gameService.createRoom(Long.parseLong(userId), level, baseChip, gg.getOriCoins(), inviteCode,
					t.getActivityId(), round, json, discription,toServer,minCoinsGold,SeatCount,creatorNickname,creatorPortrait,password,groupId,configId,gameType,groupName);
//			}


			if (StringUtils.isNotBlank(discription)) {
				freeGameCacheController.addFreeGameActivityDiscription(t.getActivityId(), discription, cache);
			}

			if (tid >= 0) {

				freeGameCacheController.updateMaxPlayerCountByActivityId(t.getActivityId(), maxPlayerCount, cache);

				if (StringUtil.isNotEmpty(json)) {
					commonCacheController.putJson(json,t.getActivityId(),round.toString(),cache,others,groupId,groupOwerId,password,inviteCode);
				}

				CacheGameActivity freeGameActivityByOthers = commonCacheController.createFreeGameActivityByOthers(m, t, g.getCode(), tid, inviteCode, oriCoins, Constants.USER_TYPE_P, "", cache, SeatCount);
//				freeGameActivityByOthers.setJson(json);
				//房卡的支付类型
//				freeGameActivityByOthers.setPayType(pay_type);
				//房间密码
//				freeGameActivityByOthers.setPassWord(password);


				if (StringUtil.isNotEmpty(groupId)) {
//					freeGameActivityByOthers.setJson(json);
//					freeGameActivityByOthers.setGroupId(groupId);
				}

				//如果是自己开房,就要把重连状态给设置进去
				if (!pureJava && others == 1) {
					//以后如果有代开列表的时候删除  房卡场的房卡场用
					if(StringUtil.isNotEmpty(roomType) && roomType==2) {
						String s = level + "_" + tid + "_" + t.getActivityId();
						cache.hset(Constants.USER_GAME_STATUS,userId,s);
					}
				}
				//成功创建房间后才正式扣卡
//				if (StringUtil.isNotEmpty(curUid) && StringUtil.isNotEmpty(curCard)) {
//					baseCacheController.updateRoomCard(curUid,curCard);
//				}

				return freeGameActivityByOthers;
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
			if (chargedUid != null && chargedCards != null && chargedCards > 0) {
				try {
					baseCacheController.updateRoomCard(chargedUid, chargedCards);
				} catch (Exception refundErr) {
					log.error("开房失败退还房卡异常 uid=" + chargedUid + " cards=" + chargedCards, refundErr);
				}
			}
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

	@org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
	public Object A2IcreateFreeGame(Integer clubId, String level) throws Exception {

		ICache cache = null;
		try {

			cache =CacheManager.getCache();
			String  createUid = null;
			//查找允许创建的机器人
			RedisUtil ru = RedisUtil.getRu();
			Map<String, String> robotStatus = ru.hgetall("ROBOT_STATUS");
			for (Map.Entry<String, String> entry : robotStatus.entrySet()) {
				String key = entry.getKey();
				String value = entry.getValue();
				if (!StringUtil.isEmpty(value) && value.split("_").length >= 3 ) {
					String[] status = value.split("_");
					String robotClubId = status[1];
					if (robotClubId.equals(clubId + "") ) {
						createUid = key;
						break;
					}
				}
			}

			//如果是百人场的游戏,则用默认的玩法去创建桌子
			String banRenGameStr = ConfigUtil.get("BanRenGames");
			if (!StringUtil.isEmpty(banRenGameStr) ) {
				String[] banRenGames = banRenGameStr.split(",");
				for (int i = 0; i < banRenGames.length; i++) {
					if (banRenGames[i].equals(level)) {
						String gameConfigStr = ConfigUtil.get("BanRenGamesConfig" + level);
						if (!StringUtil.isEmpty(gameConfigStr) ) {
							JSONObject gameConfigJson = JSONObject.parseObject(gameConfigStr);
							Integer round = gameConfigJson.getInteger("round");
							Integer baseChip = gameConfigJson.getInteger("baseChip");
							JSONObject json = gameConfigJson.getJSONObject("json");
							String discription = gameConfigJson.getString("discription");
							String discription2Server = gameConfigJson.getString("discription2Server");
							if (StringUtil.isEmpty(createUid)) {
								log.warn("百人自动开房缺少可用机器人账号 club=" + clubId + " level=" + level);
								return null;
							}
							CacheGameActivity activity = (CacheGameActivity)createFreeGameByOthers(createUid, level, Integer.parseInt(level), "组局", round, json.toJSONString(), discription, discription2Server, 0,
									baseChip, clubId, null, -Integer.parseInt(level), null);
							return null;
						}
					}
				}
			}

			List<TGroupGameconfig> configs = playerGroupService.selectGameConfig(clubId, null, null, Integer.parseInt(level), null);
			if (StringUtil.isEmpty(configs) || configs.size() <= 0 ) {
				//如果没有获取到这个level的玩法的,从gameType里面随机获取一个
				TGame g = baseCacheController.queryGameById(Long.parseLong(level+""), cache);
				if (StringUtil.isEmpty(g)) {
					g = gameMapper.selectGameByLevel(Integer.parseInt(level));
				}
				if (!StringUtil.isEmpty(g) && !StringUtil.isEmpty(g.getGameType()) ) {
					configs = playerGroupService.selectGameConfig(clubId, null, null, null, Integer.parseInt(g.getGameType()));
				}
			}

			log.info("createInfo" + createUid + " " + level + "----" + clubId);
			if (!StringUtil.isEmpty(configs) && configs.size() > 0 && !StringUtil.isEmpty(createUid) ) {
				Random random = new Random();
				int n = random.nextInt(configs.size());
				TGroupGameconfig config = configs.get(n);
				if (!StringUtil.isEmpty(config.getConfig())) {
					JSONObject jsonConfig = JSONObject.parseObject(config.getConfig());
					String uid = createUid;
					Integer baseChip = jsonConfig.getInteger("baseChip");
					Integer round = jsonConfig.getJSONObject("round").getInteger("optionValue");

					JSONObject json = new JSONObject();
					String discription = "";
					String discription2Server = "";
					for (String key : jsonConfig.keySet() ) {
						Object obj = jsonConfig.get(key);
						if (obj instanceof JSONObject) {
							JSONObject jo = (JSONObject)obj;
							if (jo.size() > 0 ) {
								String optionValue = jo.getString("optionValue");
								String optionName = jo.getString("optionName");
								String configName = jo.getString("configName");
								Integer isShow = jo.getInteger("isShow");
								if (!StringUtil.isEmpty(optionValue) ) {
									json.put(key, jo.get("optionValue"));
									if (!StringUtil.isEmpty(configName)) {
										discription += configName + ":" + optionName + " ";
										if (!StringUtil.isEmpty(isShow) && 1 == isShow ) {
											discription2Server += configName + ":" + optionName + " ";
										}
									}
								}
							}
						} else if (obj instanceof Integer) {
							json.put(key, obj);
						} else if ( obj instanceof String) {
							json.put(key, obj);
						}
					}

					CacheGameActivity activity = (CacheGameActivity)createFreeGameByOthers(uid, level, Integer.parseInt(level), "组局", round, json.toJSONString(), discription.trim(), discription2Server.trim(), 0,
							baseChip, clubId, null, config.getId(), null);
					log.info("createSuccess----" + activity.getGameActivityId());
				}
			}
		}catch (Exception e ) {
			log.error("自动开房失败", e);
			if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
				TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
			}
		}finally {
			CacheManager.releaseCache(cache);
		}

		return null;
	};

	/**
	 * 续房,如果有桌子了就返回activityId,如果没有就新建一个桌子
	 * @param userId
	 * @param activityId
	 * @return {"activityId":xxx,"inviteCode":xxx}
	 * @throws Exception
	 */
	@org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
	public Map<String, String > extendFreeGameByOthers(String userId, Long activityId) throws Exception {


		ICache cache = null;
		Map<String, String > result = new HashMap<String, String>();
		try {
			if (StringUtil.isEmpty(userId) || activityId == null || activityId <= 0) {
				throw new InfServerException(Constants.RETURN_CODE_PARAM_ERROR, "组局参数无效");
			}
			long callerUid = Long.parseLong(userId.trim());
			cache = CacheManager.getCache();
			synchronized (lock) {
				// 使用数据库行锁跨多 API 实例串行化同一原房间的续房请求，防止并发双开与双扣房卡
				TActivity tActivity = activityMapper.lockById(activityId);
				if (StringUtil.isEmpty(tActivity) || StringUtil.isEmpty(tActivity.getGameJson())) {
					throw new InfServerException(Constants.RETURN_CODE_FAIL,"组局数据异常,请返回大厅重新开始...");
				}
				// 校验调用者是否为原房间参战成员、原房主或该俱乐部群主，阻断普通同群非参战成员盗扣群主房卡
				boolean canExtend = activityMapper.canReadRounds(callerUid, activityId);
				if (!canExtend && tActivity.getGroupId() != null && tActivity.getGroupId() > 0) {
					TPlayerGroup callerMember = groupPlayerCacheController.queryPlayerClubInfo(tActivity.getGroupId(), callerUid);
					canExtend = callerMember != null && Integer.valueOf(com.j.joker.enums.PlayerTypeEnum.MASTER).equals(callerMember.getPlayerType());
				}
				if (!canExtend) {
					throw new InfServerException(Constants.RETURN_CODE_FAIL, "只有本桌参战玩家、房主或俱乐部盟主可以续开房间");
				}
				// 优先查询数据库持久化续开记录，彻底消除锁提交到 afterCommit 期间的并发双开窗口及 Redis 重启重放
				TActivity persistedExtend = activityMapper.findLatestExtended(activityId);
				if (persistedExtend != null && persistedExtend.getActivityId() != null) {
					String existingId = String.valueOf(persistedExtend.getActivityId());
					String existingInvite = persistedExtend.getInviteCode();
					if (StringUtil.isEmpty(existingInvite)) {
						existingInvite = cache.hget("USERPLAY_ROUND_" + existingId, "inviteCode");
					}
					try {
						cache.hset(GAME_EXTEND_ACTIVITY, activityId + "", existingId);
					} catch (Exception ignored) {
					}
					result.put("activityId", existingId);
					result.put("inviteCode", existingInvite);
					return result;
				}
				String extendActivityId = cache.hget(GAME_EXTEND_ACTIVITY, activityId + "");
				if (StringUtil.isEmpty(extendActivityId) ) {
					String gameJson = tActivity.getGameJson();
					JSONObject gameJ = JSONObject.parseObject(gameJson);
					if (gameJ == null) {
						throw new InfServerException(Constants.RETURN_CODE_FAIL,"组局数据异常,请返回大厅重新开始...");
					}
					String userId1 = gameJ.getString("userId");
					String gameId = gameJ.getString("gameId");
					String level = gameJ.getString("level");
					String name = gameJ.getString("name");
					String round = gameJ.getString("round");
					String json = gameJ.getString("json");
					String discription = gameJ.getString("discription");
					String discription2Server = gameJ.getString("discription2Server");
					String others = gameJ.getString("others");
					String baseChip = gameJ.getString("baseChip");
					String password = gameJ.getString("password");
					String groupIdStr = gameJ.getString("groupId");
					String configIdStr = gameJ.getString("configId");
					Integer groupId = StringUtil.isEmpty(groupIdStr)? null: Integer.parseInt(groupIdStr);
					Integer configId = StringUtil.isEmpty(configIdStr)? null : Integer.parseInt(configIdStr);
					CacheGameActivity activity = (CacheGameActivity)createFreeGameByOthers(userId,gameId,Integer.parseInt(level),name,Integer.parseInt(round),json,discription,discription2Server, Integer.parseInt(others),Integer.parseInt(baseChip),
							groupId,password,configId,activityId);
					extendActivityId = activity.getGameActivityId();
					final String committedExtendId = extendActivityId;
					com.j.joker.utils.TxSync.afterCommit(() -> {
						ICache postCache = null;
						try {
							postCache = CacheManager.getCache();
							postCache.hset(GAME_EXTEND_ACTIVITY, activityId + "", committedExtendId);
						} catch (Exception ignored) {
						} finally {
							if (postCache != null) CacheManager.releaseCache(postCache);
						}
					});
				}
				result.put("activityId",extendActivityId);
				String key = "USERPLAY_ROUND_" + extendActivityId;
				result.put("inviteCode",cache.hget(key,"inviteCode"));
				return result;
			}
		}catch (Exception e ) {
			throw e;
		}finally {
			CacheManager.releaseCache(cache);
		}
	};

	private String generateSixCode() {
		ICache cache = CacheManager.getCache();
		try {
			java.util.concurrent.ThreadLocalRandom random = java.util.concurrent.ThreadLocalRandom.current();
			String result = String.format("%06d", 100_000 + random.nextInt(900_000));

			int count = 0;
			while (!baseCacheController.insertFreeGameInviteCode(result, cache)) {
				if (count > 15) {
					return "-1";
				}
				result = String.format("%06d", 100_000 + random.nextInt(900_000));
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

	/**查询redis中的数据
	 * @param userId
	 * @return
	 */
	public Response queryRedisTotalGroupBank(Long userId){
		Response response = new Response();
		String key="TOTALGROUPBANK-KEY";
		String GeRenRankKey="GERENRANK-KEY-"+userId;
		String GeRenRank2Key="GERENRANK2-KEY-"+userId;
		//过期时间为1天
		int expiretime=1*24*60*60;
		try {
			TUser user = userMapper.findById(userId);
			if (user != null) {
				Long self1 = freeGameTotalMapper.queryTotalByUserId(userId);
				List<TFreeGameTotal> result=null;
				@SuppressWarnings("unchecked")
				List<TFreeGameTotal> redisTgt=CacheRedisImp.getInstance().getObj(key, List.class);
				if(redisTgt==null){
					result = freeGameTotalMapper.queryTotalGroupRank(0L);
					CacheRedisImp.getInstance().setObj(key, result);
					//设置一天
					CacheRedisImp.getInstance().expire(key, expiretime);

				}else{
					result=redisTgt;
				}
				if (self1 != null) {

					if (self1 > 0) {
						TFreeGameTotal reidsSelf=CacheRedisImp.getInstance().getObj(GeRenRankKey, TFreeGameTotal.class);
						TFreeGameTotal self=null;
						if(reidsSelf==null){
							self = freeGameTotalMapper.queryTotalGroupGeRenRank(userId);
							CacheRedisImp.getInstance().setObj(GeRenRankKey, self);
							//设置一天
							CacheRedisImp.getInstance().expire(GeRenRankKey, expiretime);
						}else{
							self=reidsSelf;
						}
						GameRankVo vo = new GameRankVo();
						vo.setRankList(result);
						vo.setSelf(self);
						response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
						response.setData(vo);
					} else {

						TFreeGameTotal reidsSelf=CacheRedisImp.getInstance().getObj(GeRenRank2Key, TFreeGameTotal.class);
						TFreeGameTotal self=null;
						if(reidsSelf==null){
							self = freeGameTotalMapper.queryTotalGroupGeRenRank2(userId);
							CacheRedisImp.getInstance().setObj(GeRenRank2Key, self);
							//设置一天
							CacheRedisImp.getInstance().expire(GeRenRank2Key, expiretime);
						}else{
							self=reidsSelf;
						}

						GameRankVo vo = new GameRankVo();
						vo.setRankList(result);
						vo.setSelf(self);
						response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
						response.setData(vo);
					}
				}else{
					TFreeGameTotal total1 = new TFreeGameTotal();
					total1.setUserId(userId);
					total1.setWin(0);
					total1.setScore(0);
					total1.setDraw(0);
					total1.setLose(0);
					total1.setTotal(0);
					freeGameTotalMapper.insert(total1);
					TFreeGameTotal reidsSelf=CacheRedisImp.getInstance().getObj(GeRenRank2Key, TFreeGameTotal.class);
					TFreeGameTotal self=null;
					if(reidsSelf==null){
						self = freeGameTotalMapper.queryTotalGroupGeRenRank2(userId);
						CacheRedisImp.getInstance().setObj(GeRenRank2Key, self);
						//设置一天
						CacheRedisImp.getInstance().expire(GeRenRank2Key, expiretime);
					}else{
						self=reidsSelf;
					}
					GameRankVo vo = new GameRankVo();
					vo.setRankList(result);
					vo.setSelf(self);
					response.setReturnCode(Constants.RETURN_CODE_SUCCESS);
					response.setData(vo);
				}

			} else {
				throw new InfServerException(Constants.RETURN_CODE_FAIL, "该用户不存在");
			}

		} catch (InfServerException ie) {
			log.error("查询总排行榜：", ie);
			response.setReturnCode(ie.getErrorCode());
			response.setError(ie.getErrorMsg());
		} catch (Exception e) {
			log.error("查询总排行榜：", e);
			response.setReturnCode(Constants.RETURN_CODE_FAIL);
		}
		return response;
	}

	public Object queryGameNameByLevel(String level) {
		ICache cache = null;
		JSONObject json = null;
		try {
			cache = CacheManager.getCache();
			json = new JSONObject();

			Map<String, String> gameMap = cache.hgetAll(Constants.GAME_CATEGORY_LIST);
			if (!gameMap.containsKey(level)) {
				cache.del(Constants.GAME_CATEGORY_LIST);
				baseCacheController.queryGame(cache);
				gameMap = cache.hgetAll(Constants.GAME_CATEGORY_LIST);
			}
			if (StringUtil.isNotEmpty(level)) {
				String s = gameMap.get(level);
				if (StringUtil.isNotEmpty(s)) {
					String name = JSONObject.parseObject(s).getString("name");
					json.put(level,name);
				}
			}else {
				for (String key : gameMap.keySet()) {
					String name = JSONObject.parseObject(gameMap.get(key)).getString("name");
					json.put(key,name);
				}
			}

			return json;
		}catch (Exception e ) {

		}finally {
			CacheManager.releaseCache(cache);
		}
		return json;
	}

	public Map<String, Object> queryActivitiesResult(Integer userId, Integer groupId, Integer type, Integer currentPage, Integer pageSize, Integer level, Integer searchId) {
		if (!StringUtil.isEmpty(searchId) && !Objects.equals(searchId, userId)) {
			// 仅当指定俱乐部且查询人为盟主/管理员（可查全盟）或合伙人（仅限本人伞下成员）时允许按 searchId 查看战绩，阻断合伙人跨线窥探
			boolean authorized = false;
			if (groupId != null && userId != null) {
				ICache cache = null;
				try {
					cache = CacheManager.getCache();
					Integer role = playerGroupMapper.getPlayTypeByGroupIdAndPlayerId(groupId, userId);
					boolean isClubManager = (role != null && (role == com.j.joker.enums.PlayerTypeEnum.MASTER
							|| role == com.j.joker.enums.PlayerTypeEnum.MANAGER))
							|| (cache != null && groupPlayerCacheController.isManager(cache, groupId, userId));
					TPlayerGroup targetMember = playerGroupMapper.selectByPlayerIdAndGroupId(searchId, groupId);
					if (targetMember != null) {
						if (isClubManager) {
							authorized = true;
						} else if (role != null && role == com.j.joker.enums.PlayerTypeEnum.PARTNER && cache != null) {
							List<Integer> uplines = groupPlayerCacheController.queryHehuorenList(cache, groupId, searchId);
							authorized = Objects.equals(targetMember.getUpPlayerId(), userId)
									|| (uplines != null && uplines.contains(userId));
						}
					}
				} finally {
					if (cache != null) CacheManager.releaseCache(cache);
				}
			}
			if (!authorized) {
				throw new InfServerException(Constants.RETURN_CODE_FAIL, "无权查看其他玩家的战绩记录");
			}
			userId = searchId;
		}
		int targetUserId = userId == null ? 0 : userId;
		int safePage = currentPage == null || currentPage < 1 ? 1 : Math.min(currentPage, 100_000);
		int safeSize = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, 50);

		int startPage = (safePage - 1) * safeSize;
		int l = Math.floorMod(targetUserId, 10);
		List<TFreeGameResult> list = freeGameResultMapper.queryActivitiesResult(l, targetUserId, groupId, type, startPage, safeSize, level);
		if (list == null) {
			list = Collections.emptyList();
		}
		int listCount = (safePage == 1 && list.isEmpty())
				? 0
				: Optional.ofNullable(freeGameResultMapper.queryActivitiesResultCount(l, targetUserId, groupId, type, level)).orElse(0);

		HashMap<String, Object> result = new HashMap<String, Object>();
		result.put("list", list);
		result.put("listCount", listCount);

		return result;
	}
}
