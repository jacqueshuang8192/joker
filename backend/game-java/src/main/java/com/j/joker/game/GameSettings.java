package com.j.joker.game;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.env.Environment;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import javax.xml.parsers.DocumentBuilderFactory;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;

final class GameSettings {
    private record RedisSettings(String host, int port, String user, String password) {}

    static NodeList games(Environment env, String role) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var xml = Path.of(env.getProperty(role.toUpperCase(java.util.Locale.ROOT) + "_CONFIG", "/srv/" + role + "/bin/config.xml"));
        var sections = factory.newDocumentBuilder().parse(xml.toFile()).getElementsByTagName("GAME");
        if (sections.getLength() == 0) throw new IllegalArgumentException("Missing GAME configuration");
        return sections;
    }

    static JedisPool redis(Environment env) throws Exception {
        var settings = new ObjectMapper().readValue(Path.of(env.getProperty("JOKER_REDIS_CONFIG",
                "/srv/redis.json")).toFile(), RedisSettings.class);
        // 现有 Jedis 连接池使用 RESP2，与 1Panel 部署和旧 Redis 的命令格式保持一致。
        var credentials = DefaultJedisClientConfig.builder().autoNegotiateProtocol(false).timeoutMillis(3000);
        if (settings.user() != null && !settings.user().isEmpty()) credentials.user(settings.user());
        if (settings.password() != null && !settings.password().isEmpty()) credentials.password(settings.password());
        var poolCfg = new JedisPoolConfig();
        poolCfg.setMaxTotal(64);
        poolCfg.setMaxIdle(16);
        poolCfg.setMinIdle(2);
        poolCfg.setMaxWait(Duration.ofSeconds(3));
        poolCfg.setTestWhileIdle(true);
        var pool = new JedisPool(poolCfg, new HostAndPort(settings.host(), settings.port()), credentials.build());
        try (var client = pool.getResource()) { client.ping(); }
        catch (RuntimeException e) { pool.close(); throw e; }
        return pool;
    }

    /** 轻量级带探活校验的 JDBC 连接池，复用物理连接并避免单条指令反复 TCP/MySQL 握手。 */
    static class Database implements AutoCloseable {
        private static final int MAX_IDLE = 12;
        final String url;
        final Properties credentials = new Properties();
        final int shards;
        private final Deque<Connection> idle = new ArrayDeque<>(MAX_IDLE);
        private boolean closed;

        Database(Element db) {
            shards = Integer.parseInt(db.getAttribute("tableNum"));
            if (shards <= 0) throw new IllegalArgumentException("Invalid tableNum");
            // The native service connects each dbNum entry to the same dbName on the same host.
            if (Integer.parseInt(db.getAttribute("dbNum")) < 1) throw new IllegalArgumentException("Invalid dbNum");
            url = "jdbc:mysql://" + db.getAttribute("ip") + ":" + db.getAttribute("port") + "/" + db.getAttribute("dbName");
            credentials.setProperty("user", db.getAttribute("user"));
            credentials.setProperty("password", db.getAttribute("pwd"));
            credentials.setProperty("connectTimeout", "3000");
            credentials.setProperty("socketTimeout", "5000");
            credentials.setProperty("characterEncoding", "UTF-8");
            credentials.setProperty("useSSL", "false");
            credentials.setProperty("serverTimezone", "Asia/Shanghai");
        }

        Connection connect() throws SQLException {
            while (true) {
                Connection candidate;
                synchronized (idle) {
                    if (closed) throw new SQLException("数据库连接池已关闭");
                    candidate = idle.pollFirst();
                }
                if (candidate == null) break;
                try {
                    if (!candidate.isClosed() && candidate.isValid(1)) {
                        return wrap(candidate);
                    }
                } catch (SQLException ignored) {}
                closeQuietly(candidate);
            }
            Connection raw = DriverManager.getConnection(url, credentials);
            try (var st = raw.createStatement()) {
                st.execute("SET time_zone = '+08:00'");
            } catch (SQLException ex) {
                closeQuietly(raw);
                throw ex;
            }
            return wrap(raw);
        }

        private Connection wrap(Connection raw) {
            var released = new AtomicBoolean(false);
            return (Connection) Proxy.newProxyInstance(
                    Connection.class.getClassLoader(),
                    new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        String name = method.getName();
                        if ("close".equals(name) && method.getParameterCount() == 0) {
                            if (released.compareAndSet(false, true)) release(raw);
                            return null;
                        }
                        if ("isClosed".equals(name) && method.getParameterCount() == 0) {
                            return released.get() || raw.isClosed();
                        }
                        if (released.get()) throw new SQLException("数据库连接已归还关闭");
                        try {
                            return method.invoke(raw, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
        }

        private void release(Connection raw) {
            boolean reusable = false;
            try {
                if (!raw.isClosed()) {
                    if (!raw.getAutoCommit()) {
                        try { raw.rollback(); } catch (SQLException ignored) {}
                        raw.setAutoCommit(true);
                    }
                    reusable = true;
                }
            } catch (SQLException ignored) {}
            if (reusable) {
                synchronized (idle) {
                    if (!closed && idle.size() < MAX_IDLE) {
                        idle.offerFirst(raw);
                        return;
                    }
                }
            }
            closeQuietly(raw);
        }

        private static void closeQuietly(Connection raw) {
            try { raw.close(); } catch (SQLException ignored) {}
        }

        @Override public void close() {
            Deque<Connection> toClose;
            synchronized (idle) {
                closed = true;
                toClose = new ArrayDeque<>(idle);
                idle.clear();
            }
            for (Connection raw : toClose) closeQuietly(raw);
        }
    }

}
