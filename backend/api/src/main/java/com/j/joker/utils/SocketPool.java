package com.j.joker.utils;

import com.j.joker.core.util.ApplicationContextHelper;
import com.j.joker.cache.CacheManager;
import com.j.joker.cache.ICache;
import com.j.joker.cache.controller.GameCacheController;
import com.j.joker.model.TMemdataServer;
import org.apache.log4j.Logger;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 线程安全的 Memdata TCP 连接池，统一带连接超时、读写超时及异常连接丢弃机制。
 */
public class SocketPool {
    private static final Logger LOG = Logger.getLogger(SocketPool.class);
    private static volatile String ip;
    private static final int SOCKET_POOL_SIZE = 30;
    private static volatile String port;
    private static final BlockingQueue<Socket> POOL = new ArrayBlockingQueue<>(SOCKET_POOL_SIZE);
    private static volatile boolean initialized = false;

    static {
        ICache cache = null;
        try {
            cache = CacheManager.getCache();
            GameCacheController gameCacheController = (GameCacheController) ApplicationContextHelper.getBean("gameCacheController");
            TMemdataServer server = gameCacheController.queryMemdataServer(cache);
            if (server != null) {
                ip = server.getMemdataServerIp();
                port = server.getPort() != null ? server.getPort().toString() : null;
            }
        } catch (Exception e) {
            LOG.error(e);
        } finally {
            if (cache != null) {
                CacheManager.releaseCache(cache);
            }
        }
    }

    private static Socket createConnectedSocket() throws Exception {
        if (ip == null || port == null) {
            throw new IllegalStateException("Memdata server address is not configured");
        }
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(ip, Integer.parseInt(port)), 3000);
        socket.setSoTimeout(10 * 1000);
        socket.setTcpNoDelay(true);
        return socket;
    }

    public static synchronized void initSockets() {
        if (initialized) {
            return;
        }
        try {
            for (int i = 0; i < SOCKET_POOL_SIZE; i++) {
                POOL.offer(createConnectedSocket());
            }
            initialized = true;
        } catch (Exception e) {
            Socket s;
            while ((s = POOL.poll()) != null) {
                closeQuietly(s);
            }
            throw new RuntimeException(e);
        }
    }

    public static Socket getSocket() throws Exception {
        if (!initialized) {
            initSockets();
        }
        Socket socket = POOL.poll(5, TimeUnit.SECONDS);
        if (socket == null || socket.isClosed() || !socket.isConnected() || socket.isInputShutdown() || socket.isOutputShutdown()) {
            closeQuietly(socket);
            return createConnectedSocket();
        }
        return socket;
    }

    public static void returnSocket(Socket socket) {
        if (socket == null) return;
        if (socket.isClosed() || !socket.isConnected() || socket.isInputShutdown() || socket.isOutputShutdown()) {
            closeQuietly(socket);
            return;
        }
        if (!POOL.offer(socket)) {
            closeQuietly(socket);
        }
    }

    public static void discardSocket(Socket socket) {
        closeQuietly(socket);
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try { socket.close(); } catch (Exception ignored) {}
        }
    }
}
