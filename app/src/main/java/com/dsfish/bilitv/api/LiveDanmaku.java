package com.dsfish.bilitv.api;

import com.dsfish.bilitv.util.Sp;

import org.json.JSONObject;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * 直播实时弹幕（WebSocket 长连接）：取 token、认证、心跳保活、断线退避重连。
 * 协议包编解码与 DANMU_MSG 解析委托 LiveDanmakuCodec。
 */
public class LiveDanmaku {

    public interface Listener {
        /** 收到一条弹幕 */
        void onDanmaku(String text, int mode, int color);

        /** 连接状态变化（仅日志用） */
        void onState(String state);
    }

    private final Object connLock = new Object();
    /** 每次 start/stop 递增；旧连接 / 旧重连线程凭它判断自己是否已过期 */
    private volatile int session = 0;
    private volatile WebSocket ws;
    private volatile ScheduledExecutorService heart;
    private volatile DecoderWorker decoder;
    private volatile boolean closed = false;
    private volatile long roomId;
    private volatile Listener listener;
    private volatile String token = "";
    private volatile int retries = 0;
    private boolean reconnectScheduled = false;
    /** 已收到的弹幕条数（每 20 条打一次日志） */
    private int received = 0;
    /** 已收到的 WebSocket 帧数 */
    private int frames = 0;
    private int cmds = 0;
    private final AtomicInteger droppedFrames = new AtomicInteger();
    private static final int MAX_RETRY = 3;
    /** WebSocket 帧解码队列上限：网络读线程只入队，zlib/JSON 解析放到独立解码线程，避免阻塞收包 */
    private static final int DECODE_QUEUE_CAPACITY = 32;

    /**
     * 单连接解码线程：OkHttp WebSocket 读线程只负责把原始帧丢进有界队列，
     * 解压 / JSON / 弹幕解析全部在这个线程完成；队列满时丢弃最旧的帧，保证收包不被解析拖住。
     */
    private final class DecoderWorker implements Runnable {
        private final int gen;
        private final BlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(DECODE_QUEUE_CAPACITY);
        private final Thread thread;
        private volatile boolean accepting = true;
        private volatile boolean drainOnExit = false;

        DecoderWorker(int gen) {
            this.gen = gen;
            this.thread = new Thread(this, "live-dm-decode-" + gen);
            this.thread.setDaemon(true);
        }

        void start() {
            thread.start();
        }

        void offer(byte[] raw) {
            if (raw == null || !accepting) return;
            if (queue.offer(raw)) return;
            // 队列满：优先丢最旧的帧，给新帧腾位置；不阻塞网络读线程，也不无限堆积内存
            if (queue.poll() != null) {
                int dropped = droppedFrames.incrementAndGet();
                if (dropped == 1 || dropped % 50 == 0) {
                    com.dsfish.bilitv.AppLog.w("BiliTV", "live danmaku decode backlog, dropped=" + dropped);
                }
            }
            queue.offer(raw);
        }

        /** 连接断开时让队列里剩余帧解完再退出（不丢已收完的数据） */
        void closeAfterDrain() {
            accepting = false;
            drainOnExit = true;
        }

        /** 停止会话 / 换连接时立即放弃未处理帧 */
        void stopNow() {
            accepting = false;
            drainOnExit = false;
            queue.clear();
            thread.interrupt();
        }

        @Override
        public void run() {
            while (true) {
                if (!accepting && queue.isEmpty()) break;
                byte[] raw;
                try {
                    raw = queue.poll(200, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    if (!accepting && !drainOnExit) break;
                    continue;
                }
                if (raw == null) {
                    if (!accepting && (!drainOnExit || queue.isEmpty())) break;
                    continue;
                }
                if (!isOpen(gen)) {
                    queue.clear();
                    break;
                }
                try {
                    LiveDanmakuCodec.handle(raw, codecListener);
                } catch (Exception e) {
                    com.dsfish.bilitv.AppLog.w("BiliTV", "live danmaku parse error " + e);
                }
            }
        }
    }

    private final LiveDanmakuCodec.Listener codecListener = new LiveDanmakuCodec.Listener() {
        @Override
        public void onDanmaku(String text, int mode, int color) {
            received++;
            if (received <= 2 || received % 100 == 0) {
                com.dsfish.bilitv.AppLog.i("BiliTV", "live danmaku recv #" + received
                        + " mode=" + mode + " text=" + text);
            }
            Listener l = LiveDanmaku.this.listener;
            if (l != null) l.onDanmaku(text, mode, color);
        }

        @Override
        public void onOtherCmd(String cmd) {
            if (cmd.startsWith("packet ")) {
                com.dsfish.bilitv.AppLog.i("BiliTV", "live danmaku " + cmd);
            } else if (cmds++ < 3) {
                com.dsfish.bilitv.AppLog.i("BiliTV", "live danmaku other cmd=" + cmd);
            }
        }

        @Override
        public void onAuthReply(String text) {
            com.dsfish.bilitv.AppLog.i("BiliTV", "live danmaku auth reply " + text);
        }

        @Override
        public void onBrotliIgnored() {
            com.dsfish.bilitv.AppLog.w("BiliTV", "live danmaku got brotli packet, ignored");
        }
    };

    /** 建立连接（内部起线程取 token，失败自动退避重连，不影响播放） */
    public void start(final long roomId, final Listener listener) {
        final int gen;
        synchronized (connLock) {
            gen = ++session;
            closed = false;
            retries = 0;
            reconnectScheduled = false;
            this.roomId = roomId;
            this.listener = listener;
        }
        closeSocketAndHeart();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    BiliApi.DanmuInfo info = BiliApi.liveDanmuInfo(roomId);
                    if (!isOpen(gen)) {
                        com.dsfish.bilitv.AppLog.i("BiliTV", "live danmaku aborted before connect");
                        return;
                    }
                    token = info.token;
                    com.dsfish.bilitv.AppLog.i("BiliTV", "live danmaku token ok host=" + info.host
                            + " port=" + info.wssPort + " tokenLen=" + token.length());
                    connect(info, gen);
                } catch (Exception e) {
                    com.dsfish.bilitv.AppLog.w("BiliTV", "live danmaku token failed " + e);
                    Listener l = LiveDanmaku.this.listener;
                    if (isOpen(gen) && l != null) l.onState("token failed: " + e);
                    if (isOpen(gen)) scheduleReconnect(gen);
                }
            }
        }, "live-dm-token");
        t.setDaemon(true);
        t.start();
    }

    private boolean isOpen(int gen) {
        synchronized (connLock) {
            return !closed && gen == session;
        }
    }

    private boolean isOpenLocked(int gen) {
        return !closed && gen == session;
    }

    private boolean isCurrent(WebSocket webSocket, int gen) {
        synchronized (connLock) {
            return !closed && gen == session && webSocket != null && ws == webSocket;
        }
    }

    /** 关掉当前 WebSocket、解码线程和心跳，不影响 session / closed（connect 内部换连接时用） */
    private void closeSocketAndHeart() {
        WebSocket oldWs;
        ScheduledExecutorService oldHeart;
        DecoderWorker oldDecoder;
        synchronized (connLock) {
            oldWs = ws;
            ws = null;
            oldHeart = heart;
            heart = null;
            oldDecoder = decoder;
            decoder = null;
        }
        if (oldHeart != null) oldHeart.shutdownNow();
        if (oldDecoder != null) oldDecoder.stopNow();
        if (oldWs != null) {
            try {
                oldWs.close(1000, "bye");
            } catch (Exception ignored) {
            }
        }
    }

    private void stopHeartbeat() {
        ScheduledExecutorService h;
        synchronized (connLock) {
            h = heart;
            heart = null;
        }
        if (h != null) h.shutdownNow();
    }

    /** 断线后 3 秒重连，最多 3 次；同一时刻只允许一个重连任务排队 */
    private void scheduleReconnect(final int gen) {
        synchronized (connLock) {
            if (closed || gen != session || reconnectScheduled || retries >= MAX_RETRY) return;
            reconnectScheduled = true;
            retries++;
        }
        com.dsfish.bilitv.AppLog.i("BiliTV", "live danmaku reconnect #" + retries);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(3000);
                    if (!isOpen(gen)) return;
                    BiliApi.DanmuInfo info = BiliApi.liveDanmuInfo(roomId);
                    if (!isOpen(gen)) return;
                    token = info.token;
                    com.dsfish.bilitv.AppLog.i("BiliTV", "live danmaku token ok host=" + info.host
                            + " port=" + info.wssPort + " tokenLen=" + token.length());
                    connect(info, gen);
                } catch (Exception e) {
                    com.dsfish.bilitv.AppLog.w("BiliTV", "live danmaku reconnect failed " + e);
                    synchronized (connLock) {
                        if (gen == session) reconnectScheduled = false;
                    }
                    // 取 token 失败也要继续排下一次：以前这里直接 return，重连链断掉，
                    // 「重连 3 次」实际只试了 1 次
                    if (isOpen(gen)) scheduleReconnect(gen);
                }
            }
        }, "live-dm-retry");
        t.setDaemon(true);
        t.start();
    }

    private void connect(BiliApi.DanmuInfo info, final int gen) {
        if (!isOpen(gen)) return;   // 已经退出直播间：别再建连接
        closeSocketAndHeart();
        if (!isOpen(gen)) return;
        // 注意：不能开 OkHttp 的 pingInterval —— B 站弹幕服务器不回 WebSocket 协议级 ping，
        // 开了会在 20 秒后被判超时断开；保活靠我们自己的 op=2 业务心跳。
        // 统一走 Http.webSocketClient()：复用全局连接池 / DNS 缓存 / 线程池，不再单独 new。
        okhttp3.OkHttpClient client = Http.webSocketClient();

        final String url = "wss://" + info.host + ":" + info.wssPort + "/sub";
        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", Http.UA_PC)
                .header("Origin", "https://live.bilibili.com")
                .header("Referer", "https://live.bilibili.com/" + roomId)
                .build();

        final String authToken = token;
        final long rid = roomId;
        final DecoderWorker worker = new DecoderWorker(gen);
        final WebSocketListener l = new WebSocketListener() {
            @Override
            public void onOpen(WebSocket webSocket, Response response) {
                if (!isCurrent(webSocket, gen)) {
                    try {
                        webSocket.close(1000, "stale");
                    } catch (Exception ignored) {
                    }
                    return;
                }
                com.dsfish.bilitv.AppLog.i("BiliTV", "live danmaku connected " + url);
                Listener l = listener;
                if (l != null) l.onState("connected");
                try {
                    JSONObject j = new JSONObject();
                    j.put("uid", uid());
                    j.put("roomid", rid);
                    j.put("protover", 2);       // zlib，避开 brotli
                    j.put("platform", "web");
                    j.put("type", 2);
                    j.put("key", authToken);
                    webSocket.send(ByteString.of(LiveDanmakuCodec.packet(
                            LiveDanmakuCodec.OP_AUTH, j.toString().getBytes("UTF-8"), 1)));
                } catch (Exception e) {
                    com.dsfish.bilitv.AppLog.w("BiliTV", "live danmaku auth failed " + e);
                }
                startHeartbeat(webSocket, gen);
            }

            @Override
            public void onMessage(WebSocket webSocket, ByteString bytes) {
                if (!isCurrent(webSocket, gen)) return;
                retries = 0;    // 收到服务器帧说明连接可用；否则整场直播累计断 3 次就再也不重连
                frames++;
                try {
                    byte[] raw = bytes.toByteArray();
                    if (frames <= 3 || frames % 200 == 0) {
                        com.dsfish.bilitv.AppLog.i("BiliTV", "live danmaku frame #" + frames
                                + " len=" + raw.length + " head=" + LiveDanmakuCodec.hex(raw, 16));
                    }
                    // 不在 OkHttp 读线程上解压/解析 JSON：只入有界队列，交给独立解码线程消费
                    worker.offer(raw);
                } catch (Exception e) {
                    com.dsfish.bilitv.AppLog.w("BiliTV", "live danmaku parse error " + e);
                }
            }

            @Override
            public void onMessage(WebSocket webSocket, String text) {
                if (!isCurrent(webSocket, gen)) return;
                retries = 0;
                com.dsfish.bilitv.AppLog.i("BiliTV", "live danmaku text frame len=" + text.length());
                LiveDanmakuCodec.parseJson(text, codecListener);
            }

            @Override
            public void onClosing(WebSocket webSocket, int code, String reason) {
                com.dsfish.bilitv.AppLog.i("BiliTV", "live danmaku closing " + code + " " + reason);
            }

            @Override
            public void onClosed(WebSocket webSocket, int code, String reason) {
                if (!isCurrent(webSocket, gen)) return;
                stopHeartbeat();
                worker.closeAfterDrain();
                scheduleReconnect(gen);
            }

            @Override
            public void onFailure(WebSocket webSocket, Throwable t, Response response) {
                if (!isCurrent(webSocket, gen)) return;
                com.dsfish.bilitv.AppLog.w("BiliTV", "live danmaku failure " + t);
                Listener l = listener;
                if (l != null) l.onState("failure: " + t);
                stopHeartbeat();
                worker.closeAfterDrain();
                scheduleReconnect(gen);
            }
        };
        // 在锁内创建并发布 ws：保证回调里 isCurrent() 看到的 ws 一定已经赋值
        synchronized (connLock) {
            if (!isOpenLocked(gen)) return;
            reconnectScheduled = false;
            worker.start();
            decoder = worker;
            try {
                ws = client.newWebSocket(req, l);
            } catch (RuntimeException e) {
                worker.stopNow();
                decoder = null;
                throw e;
            }
        }
    }

    private void startHeartbeat(final WebSocket webSocket, final int gen) {
        if (!isCurrent(webSocket, gen)) return;
        ScheduledExecutorService old;
        final ScheduledExecutorService exec =
                Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
                    private final AtomicInteger n = new AtomicInteger(1);

                    @Override
                    public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "live-dm-heart-" + n.getAndIncrement());
                        t.setDaemon(true);
                        return t;
                    }
                });
        synchronized (connLock) {
            if (!isOpenLocked(gen) || ws != webSocket) {
                exec.shutdownNow();
                return;
            }
            old = heart;
            heart = exec;
        }
        if (old != null) old.shutdownNow();
        exec.scheduleAtFixedRate(new Runnable() {
            @Override
            public void run() {
                if (!isCurrent(webSocket, gen)) return;
                try {
                    webSocket.send(ByteString.of(LiveDanmakuCodec.packet(
                            LiveDanmakuCodec.OP_HEARTBEAT, "{}".getBytes("UTF-8"), 1)));
                } catch (Exception e) {
                    com.dsfish.bilitv.AppLog.w("BiliTV", "live danmaku heartbeat failed " + e);
                }
            }
        }, 30, 30, TimeUnit.SECONDS);
    }

    /** 断开连接并停心跳 */
    public void stop() {
        synchronized (connLock) {
            closed = true;
            session++;
            reconnectScheduled = false;
            listener = null;
        }
        closeSocketAndHeart();
    }

    private static long uid() {
        try {
            return Long.parseLong(Sp.get("uid", "0"));
        } catch (Exception e) {
            return 0;
        }
    }
}