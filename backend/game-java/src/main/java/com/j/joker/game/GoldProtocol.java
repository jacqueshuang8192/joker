package com.j.joker.game;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;

/** Internal length-prefixed BY protocol. These two operations have no reply payload. */
final class GoldProtocol extends SimpleChannelInboundHandler<ByteBuf> {
    private final GoldStore store;
    private Short boundGame;
    private final java.util.ArrayDeque<GoldStore.Update> backlog = new java.util.ArrayDeque<>();

    GoldProtocol(GoldStore store) { this.store = store; }

    @Override protected void channelRead0(ChannelHandlerContext ctx, ByteBuf data) {
        if (data.readableBytes() < 18 || data.getByte(4) != 'B' || data.getByte(5) != 'Y') {
            ctx.close();
            return;
        }
        short game = data.getShort(12);
        if (!store.supports(game) || (boundGame != null && boundGame != game)) return;
        boundGame = game;
        switch (data.getInt(8)) {
            case 0x3004 -> {
                if (data.readableBytes() < 22) { ctx.close(); return; }
                enqueue(ctx, game, new GoldStore.Player(data.getInt(18)));
            }
            case 0x3005 -> {
                if (data.readableBytes() < 34) { ctx.close(); return; }
                enqueue(ctx, game, new GoldStore.Chips(data.getInt(18), data.getInt(22),
                        data.getInt(26), data.getInt(30)));
            }
        }
    }

    // Stop reading this connection until queued updates have entered the writer queue in strict FIFO order.
    private void enqueue(ChannelHandlerContext ctx, short game, GoldStore.Update update) {
        if (update != null) backlog.addLast(update);
        while (!backlog.isEmpty()) {
            if (store.enqueue(game, backlog.peekFirst())) {
                backlog.removeFirst();
            } else {
                if (ctx.channel().config().isAutoRead()) {
                    ctx.channel().config().setAutoRead(false);
                    scheduleDrain(ctx, game);
                }
                return;
            }
        }
        if (!ctx.channel().config().isAutoRead()) {
            ctx.channel().config().setAutoRead(true);
        }
    }

    private static final int MAX_CLOSED_DRAIN_ATTEMPTS = 300;
    private int closedDrainAttempts;

    private void scheduleDrain(ChannelHandlerContext ctx, short game) {
        ctx.executor().schedule(() -> {
            if (backlog.isEmpty()) return;
            if (!ctx.channel().isActive() && ++closedDrainAttempts > MAX_CLOSED_DRAIN_ATTEMPTS) {
                org.slf4j.LoggerFactory.getLogger(GoldProtocol.class)
                        .error("Dropping {} gold updates after peer closed and queue remained full", backlog.size());
                backlog.clear();
                return;
            }
            enqueue(ctx, game, null);
            if (!backlog.isEmpty()) {
                scheduleDrain(ctx, game);
            }
        }, 100, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        org.slf4j.LoggerFactory.getLogger(GoldProtocol.class).warn("GoldProtocol connection error", cause);
        ctx.close();
    }
}
