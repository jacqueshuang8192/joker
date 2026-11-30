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

    private static final class Game extends GameSettings.Database {
        final BlockingQueue<Update> pending = new ArrayBlockingQueue<>(32768);

        Game(Element db) {
            super(db);
        }
    }

    private void flush(Game game) {
        int count = game.pending.size();
        if (count == 0) return;
        try (var db = game.connect()) {
            for (int i = 0; i < count; i++) {
                Update next = game.pending.element();
                switch (next) {
                    case Player p -> updatePlayer(db, game.shards, p.uid());
                    case Chips c -> updateChips(db, c);
                }
                // All statements assign absolute values and can be replayed after a lost response.
                game.pending.remove();
            }
        } catch (Exception e) {
            LOG.warn("Gold update failed; pending writes will be retried", e);
        }
    }

    private void updatePlayer(Connection db, int shards, int uid) throws SQLException {
        // 先锁玩家行再读缓存，避免延迟的旧快照覆盖 data 新提交的整局余额。
        String table = "bullfight_gameinfo" + Math.floorMod(uid, shards);
        db.setAutoCommit(false);
        try (var lock = prepare(db, select(table, "mid").where(field("mid").eq(uid)).forUpdate())) {
            try (var rows = lock.executeQuery()) {
                if (rows.next()) writeCachedPlayer(db, table, uid);
            }
            db.commit();
        } catch (Exception ex) {
            db.rollback();
            throw ex;
        } finally {
            db.setAutoCommit(true);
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
                LOG.warn("Timed out waiting for the gold writer to stop");
                return;
            }
            games.values().forEach(this::flush);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            redis.close();
        }
    }
}
