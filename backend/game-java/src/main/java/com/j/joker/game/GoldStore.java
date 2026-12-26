package com.j.joker.game;

import static com.j.joker.game.GameSql.*;

import com.mybatisflex.core.row.Row;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.w3c.dom.Element;

import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

final class GoldStore implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(GoldStore.class);
    private final Map<Short, Game> games = new HashMap<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private final JedisPool redis;

    sealed interface Update permits Player, Chips {}

    record Player(int uid) implements Update {}

    record Chips(int uid, int activity, int present, int bring) implements Update {}

    GoldStore(Environment env) throws Exception {
        var sections = GameSettings.games(env, "gold");
        redis = GameSettings.redis(env);
        try {
            for (int i = 0; i < sections.getLength(); i++) {
                Element section = (Element) sections.item(i);
                short id = Short.parseShort(section.getAttribute("GameID"));
                if (!"0".equals(section.getAttribute("ServerType")))
                    throw new IllegalArgumentException("Unsupported ServerType");
                var game = new Game((Element) section.getElementsByTagName("DB").item(0));
                if (games.putIfAbsent(id, game) != null)
                    throw new IllegalArgumentException("Duplicate GameID: " + id);
                try (var db = game.connect()) {
                    if (!db.isValid(3)) throw new SQLException("MySQL check failed");
                }
                int seconds = Integer.parseInt(section.getAttribute("UpdateInteval"));
                // One timer processes writes in arrival order per game. JDBC work stays off the
                // Netty event loop.
                timer.scheduleWithFixedDelay(() -> flush(game), seconds, seconds, TimeUnit.SECONDS);
            }
        } catch (Exception error) {
            timer.shutdownNow();
            games.values().forEach(Game::close);
            redis.close();
            throw error;
        }
    }

    boolean supports(short game) {
        return games.containsKey(game);
    }

    boolean enqueue(short game, Update update) {
        return games.get(game).pending.offer(update);
    }

    private static final int MAX_ITEM_RETRIES = 6;
    private static final String PENDING_CACHE_MSG = "等待玩家余额缓存补记";

    private static final class Game extends GameSettings.Database {
        final BlockingQueue<Update> pending = new ArrayBlockingQueue<>(32768);
        // 单线程定时器专用的延后/重试队列，避免 pending 满载时 offer 返回 false 静默丢弃余额更新，并用 deferredPlayers 去重防止无界增长
        final java.util.Deque<Update> deferred = new java.util.ArrayDeque<>();
        final java.util.Set<Integer> deferredPlayers = new java.util.HashSet<>();
        final Map<Update, Integer> failures = new HashMap<>();

        Game(Element db) {
            super(db);
        }

        void deferLast(Update u) {
            if (u instanceof Player p) {
                if (!deferredPlayers.add(p.uid())) return;
            }
            deferred.addLast(u);
        }

        void deferFirst(Update u) {
            if (u instanceof Player p) {
                if (!deferredPlayers.add(p.uid())) return;
            }
            deferred.addFirst(u);
        }

        Update pollNext() {
            if (!deferred.isEmpty()) {
                Update u = deferred.pollFirst();
                if (u instanceof Player p) deferredPlayers.remove(p.uid());
                return u;
            }
            return pending.poll();
        }
    }

    private void flush(Game game) {
        int count = game.deferred.size() + game.pending.size();
        if (count == 0) return;
        try (var db = game.connect()) {
            for (int i = 0; i < count; i++) {
                Update next = game.pollNext();
                if (next == null) break;
                try {
                    switch (next) {
                        case Player p -> updatePlayer(db, game.shards, p.uid());
                        case Chips c -> updateChips(db, c);
                    }
                    game.failures.remove(next);
                } catch (Exception itemError) {
                    if (!db.isValid(1)) {
                        if (!(next instanceof Player p) || game.deferredPlayers.add(p.uid())) {
                            game.deferred.addFirst(next);
                        }
                        throw itemError;
                    }
                    boolean deferOnly = itemError instanceof SQLException
                            && PENDING_CACHE_MSG.equals(itemError.getMessage());
                    if (deferOnly) {
                        // 有未补记的整局账本时将本条推入私有延后队尾（按 uid 去重），不阻塞其他玩家回写且永不因满队列丢失。
                        if (!(next instanceof Player p) || game.deferredPlayers.add(p.uid())) {
                            game.deferred.addLast(next);
                        }
                        continue;
                    }
                    int attempts = game.failures.merge(next, 1, Integer::sum);
                    if (attempts < MAX_ITEM_RETRIES) {
                        LOG.warn("Gold update deferred (attempt {}/{}): {}", attempts, MAX_ITEM_RETRIES, next, itemError);
                        if (!(next instanceof Player p) || game.deferredPlayers.add(p.uid())) {
                            game.deferred.addLast(next);
                        }
                    } else {
                        game.failures.remove(next);
                        LOG.error("Dropping poison gold update after {} failed attempts: {}", attempts, next, itemError);
                    }
                }
            }
        } catch (Exception e) {
            LOG.warn("Gold update failed; pending writes will be retried", e);
        }
    }

    private void updatePlayer(Connection db, int shards, int uid) throws SQLException {
        // 先锁玩家行再读缓存，避免延迟的旧快照覆盖 data 新提交的整局余额。
        String table = "bullfight_gameinfo" + Math.floorMod(uid, shards);
        db.setAutoCommit(false);
        Throwable primary = null;
        try (var lock = prepare(db, select(table, "mid").where(field("mid").eq(uid)).forUpdate())) {
            try (var rows = lock.executeQuery()) {
                if (rows.next()) writeCachedPlayer(db, table, uid);
            }
            db.commit();
        } catch (Throwable ex) {
            primary = ex;
            try {
                db.rollback();
            } catch (Throwable rb) {
                ex.addSuppressed(rb);
            }
            throw ex;
        } finally {
            try {
                db.setAutoCommit(true);
            } catch (Throwable ac) {
                if (primary != null) primary.addSuppressed(ac);
                else LOG.warn("Failed to restore autoCommit on gold DB connection", ac);
            }
        }
    }

    private void writeCachedPlayer(Connection db, String table, int uid) throws SQLException {
        try (var check = mapped(db, "com.j.joker.game.GoldStore.pending", Map.of("uid", uid));
                var pending = check.executeQuery()) {
            if (pending.next()) throw new SQLException("等待玩家余额缓存补记");
        }
        List<String> values;
        try (Jedis client = redis.getResource()) {
            values =
                    client.hmget("MEMDATA_" + uid, "MONEY", "EXP", "WIN", "LOST", "SCORE", "CHIPS");
        }
        if (values.contains(null)) return;
        var columns = List.of("money", "exp", "wintimes", "losetimes", "score", "chip");
        var changes = new Row();
        for (int i = 0; i < columns.size(); i++) {
            try {
                changes.set(columns.get(i), Long.parseLong(values.get(i)));
            } catch (NumberFormatException invalid) {
                LOG.warn("Skipping malformed MEMDATA field {} for uid {}", i, uid);
                return;
            }
        }
        update(db, table, changes, field("mid").eq(uid));
    }

    static void updateChips(Connection db, Chips chips) throws SQLException {
        // 零表示旧协议未携带带入筹码，保留原值。
        var values = Row.of("present_chip", chips.present());
        if (chips.bring() != 0) values.set("bring_chip", chips.bring());
        update(
                db,
                "t_activity_user",
                values,
                field("userid").eq(chips.uid()).and(field("activity_id").eq(chips.activity())));
    }

    @Override
    public void close() {
        timer.shutdown();
        try {
            if (!timer.awaitTermination(30, TimeUnit.SECONDS)) {
                LOG.warn("Timed out waiting for the gold writer to stop; forcing shutdown");
                timer.shutdownNow();
                timer.awaitTermination(5, TimeUnit.SECONDS);
                return;
            }
            games.values().forEach(this::flush);
        } catch (InterruptedException e) {
            timer.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            games.values().forEach(Game::close);
            redis.close();
        }
    }
}
