package com.dsfish.bilitv.player;

import android.net.Uri;

import com.dsfish.bilitv.api.Http;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.upstream.BaseDataSource;
import com.google.android.exoplayer2.upstream.HttpDataSource;
import com.google.android.exoplayer2.upstream.DataSpec;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.ConnectionPool;
import okhttp3.Protocol;
import okhttp3.Headers;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 基于共享 OkHttp 的播放器数据源（不依赖 extension-okhttp，直接实现 ExoPlayer HttpDataSource）。
 *
 * 收益（相对 DefaultHttpDataSource / HttpURLConnection）：
 * - 复用 Http 的 DNS 缓存与拦截器配置，但媒体流强制 HTTP/1.1 并使用独立小连接池（避免 HTTP/2 服务端窗口把未读字节堆进 Java 堆 OOM）；
 * - 播放器侧独立缩短超时（connect 8s / read 12s）：死连接更快暴露给上层的换源与重试，不再干等 15~20 秒；
 * - 正常返回 InvalidResponseCodeException / HttpDataSourceException，ExoPlayer 能映射出准确的 IO 错误码。
 */
final class OkHttpDataSource extends BaseDataSource implements HttpDataSource {

    /** 播放器拉流超时：读超时是「两次字节到达之间的最大间隔」，长直播流只要不断流就不会误触发 */
    static final int PLAYER_CONNECT_TIMEOUT_MS = 8000;
    static final int PLAYER_READ_TIMEOUT_MS = 12000;

    /** 拼 Range 请求头（纯 Java 便于单测）；length 为 C.LENGTH_UNSET 时不设结束位置。 */
    static String rangeHeader(long position, long length) {
        long pos = Math.max(0L, position);
        if (length == C.LENGTH_UNSET) {
            return pos == 0 ? null : ("bytes=" + pos + "-");
        }
        if (length <= 0) return "bytes=" + pos + "-" + pos;
        return "bytes=" + pos + "-" + (pos + length - 1);
    }

    /** 解析 Content-Range: bytes 123-456/789 的起始偏移，失败返回 -1。 */
    static long parseContentRangeStart(String value) {
        if (value == null) return -1;
        try {
            String s = value.trim();
            if (!s.startsWith("bytes")) return -1;
            int dash = s.indexOf('-');
            if (dash < 0) return -1;
            String start = s.substring(6, dash).trim();
            return Long.parseLong(start);
        } catch (Exception e) {
            return -1;
        }
    }

    static final class Factory implements HttpDataSource.Factory {
        private final OkHttpClient client;
        private final Map<String, String> defaultRequestProperties = new LinkedHashMap<>();

        Factory(Map<String, String> defaultHeaders) {
            // 媒体流强制 HTTP/1.1：HTTP/2 复用拉流时服务端大窗口会把数 MB 未读字节推进 Java 堆的
            // Http2Stream.readBuffer（堆转储实测单流积压 10MB+，触发 128MB 堆 OOM）；
            // HTTP/1.1 在播放器暂停读取时把背压留在内核 TCP 接收缓冲区，不占 Dalvik 堆。
            // 播放器单独一个小连接池，避免媒体长连接与首页 API 请求互相挤占。
            this.client = Http.client().newBuilder()
                    .protocols(Collections.singletonList(Protocol.HTTP_1_1))
                    .connectionPool(new ConnectionPool(8, 60_000L, TimeUnit.MILLISECONDS))
                    .connectTimeout(PLAYER_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    .readTimeout(PLAYER_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    .retryOnConnectionFailure(false)   // 换源重试交给上层 FallbackDataSourceFactory / Engine
                    .build();
            if (defaultHeaders != null) defaultRequestProperties.putAll(defaultHeaders);
        }

        private Factory(Factory other) {
            this.client = other.client;
            this.defaultRequestProperties.putAll(other.defaultRequestProperties);
        }

        @Override
        public HttpDataSource createDataSource() {
            return new OkHttpDataSource(client, new LinkedHashMap<>(defaultRequestProperties));
        }

        @Override
        public HttpDataSource.Factory setDefaultRequestProperties(Map<String, String> map) {
            defaultRequestProperties.clear();
            if (map != null) defaultRequestProperties.putAll(map);
            return this;
        }

        void setDefaultRequestProperty(String key, String value) {
            if (key != null && value != null) defaultRequestProperties.put(key, value);
        }
    }

    private final OkHttpClient client;
    private final Map<String, String> defaultRequestProperties;
    private final Map<String, String> requestProperties = new LinkedHashMap<>();

    private DataSpec dataSpec;
    private Uri uri;
    private Call call;
    private Response response;
    private InputStream inputStream;
    private long bytesRemaining = C.LENGTH_UNSET;
    private long bytesRead;
    private boolean opened;
    private int responseCode = -1;
    private Map<String, List<String>> responseHeaders;

    OkHttpDataSource(OkHttpClient client, Map<String, String> defaultRequestProperties) {
        super(true);
        this.client = client;
        this.defaultRequestProperties = defaultRequestProperties;
    }

    @Override
    public long open(DataSpec dataSpec) throws HttpDataSourceException {
        this.dataSpec = dataSpec;
        this.bytesRead = 0L;
        transferInitializing(dataSpec);

        Request.Builder rb = new Request.Builder().url(dataSpec.uri.toString());
        // 合并请求头：默认头 -> DataSpec 头 -> 实例头（后写覆盖同名键）
        applyHeaders(rb, defaultRequestProperties);
        applyHeaders(rb, dataSpec.httpRequestHeaders);
        applyHeaders(rb, requestProperties);
        // 拉媒体流不要透明 gzip，否则字节偏移和 Range 长度会失真
        if (!containsKeyIgnoreCase(dataSpec.httpRequestHeaders, "Accept-Encoding")
                && !containsKeyIgnoreCase(requestProperties, "Accept-Encoding")
                && !containsKeyIgnoreCase(defaultRequestProperties, "Accept-Encoding")) {
            rb.header("Accept-Encoding", "identity");
        }
        if (dataSpec.length == 0) {
            // 长度为 0 的请求无需访问网络，直接按已打开返回 0
            uri = dataSpec.uri;
            bytesRemaining = 0L;
            opened = true;
            responseCode = 200;
            transferStarted(dataSpec);
            return 0L;
        }
        String range = rangeHeader(dataSpec.position, dataSpec.length);
        if (range != null) rb.header("Range", range);

        final Response resp;
        try {
            call = client.newCall(rb.build());
            resp = call.execute();
        } catch (IOException e) {
            throw HttpDataSourceException.createForIOException(e, dataSpec, HttpDataSourceException.TYPE_OPEN);
        }

        int code = resp.code();
        responseCode = code;
        Headers headers = resp.headers();
        responseHeaders = headers.toMultimap();
        ResponseBody body = resp.body();
        if ((code != 200 && code != 206) || body == null) {
            String msg = resp.message();
            closeQuietly(body);
            response = null;
            call = null;
            throw new InvalidResponseCodeException(code, msg, responseHeaders, dataSpec);
        }

        response = resp;
        inputStream = body.byteStream();
        long contentLength = body.contentLength();
        long skipped = 0L;

        if (code == 200 && dataSpec.position > 0) {
            // CDN 忽略 Range 直接给了完整 200：从流里跳过前 position 字节，保证 seek / 断点续传位置准确
            try {
                skipped = skipFully(inputStream, dataSpec.position);
            } catch (IOException e) {
                closeQuietly();
                throw HttpDataSourceException.createForIOException(e, dataSpec, HttpDataSourceException.TYPE_OPEN);
            }
            if (skipped < dataSpec.position) {
                closeQuietly();
                throw HttpDataSourceException.createForIOException(
                        new EOFException("skip position eof"), dataSpec, HttpDataSourceException.TYPE_OPEN);
            }
        } else if (code == 206) {
            long start = parseContentRangeStart(headers.get("Content-Range"));
            // 严格校验：若 Content-Range 起始字节与请求 position 不一致，拒绝播放错位数据（交给上层换源）
            if (start >= 0 && start != dataSpec.position) {
                closeQuietly();
                throw new HttpDataSourceException("Content-Range start " + start + " != " + dataSpec.position,
                        dataSpec, HttpDataSourceException.TYPE_OPEN);
            }
            skipped = 0L;
        }

        if (dataSpec.length != C.LENGTH_UNSET) {
            bytesRemaining = Math.max(0L, dataSpec.length);
        } else if (contentLength >= 0) {
            bytesRemaining = Math.max(0L, contentLength - skipped);
        } else {
            bytesRemaining = C.LENGTH_UNSET;
        }

        uri = dataSpec.uri;
        opened = true;
        transferStarted(dataSpec);
        return bytesRemaining;
    }

    private static void applyHeaders(Request.Builder rb, Map<String, String> map) {
        if (map == null) return;
        for (Map.Entry<String, String> e : map.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) {
                rb.header(e.getKey(), e.getValue());
            }
        }
    }

    private static boolean containsKeyIgnoreCase(Map<String, String> map, String key) {
        if (map == null) return false;
        for (String k : map.keySet()) {
            if (key.equalsIgnoreCase(k)) return true;
        }
        return false;
    }

    /** 跳过指定字节数，返回实际跳过的字节数。 */
    static long skipFully(InputStream in, long n) throws IOException {
        long remaining = n;
        while (remaining > 0) {
            long skipped = in.skip(remaining);
            if (skipped <= 0) {
                if (in.read() == -1) break;
                skipped = 1;
            }
            remaining -= skipped;
        }
        return n - remaining;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws HttpDataSourceException {
        if (length == 0) return 0;
        if (bytesRemaining == 0) return C.RESULT_END_OF_INPUT;
        int toRead = (bytesRemaining == C.LENGTH_UNSET) ? length : (int) Math.min((long) length, bytesRemaining);
        final int n;
        try {
            if (inputStream == null) throw new IOException("DataSource not open");
            n = inputStream.read(buffer, offset, toRead);
        } catch (IOException e) {
            throw HttpDataSourceException.createForIOException(e, dataSpec, HttpDataSourceException.TYPE_READ);
        }
        if (n < 0) {
            if (bytesRemaining != C.LENGTH_UNSET && bytesRemaining > 0) {
                // 尚未读满 DataSpec 指定长度就遇到 EOF：属于提前断流，抛异常让上层触发换源续传
                throw new HttpDataSourceException("unexpected eof, remaining=" + bytesRemaining,
                        dataSpec, HttpDataSourceException.TYPE_READ);
            }
            return C.RESULT_END_OF_INPUT;
        }
        bytesRead += n;
        if (bytesRemaining != C.LENGTH_UNSET) bytesRemaining -= n;
        bytesTransferred(n);
        return n;
    }

    @Override
    public Uri getUri() {
        return uri;
    }

    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return responseHeaders;
    }

    @Override
    public int getResponseCode() {
        return responseCode;
    }

    @Override
    public void setRequestProperty(String name, String value) {
        if (name != null && value != null) requestProperties.put(name, value);
    }

    @Override
    public void clearRequestProperty(String name) {
        requestProperties.remove(name);
    }

    @Override
    public void clearAllRequestProperties() {
        requestProperties.clear();
    }

    @Override
    public void close() throws HttpDataSourceException {
        closeQuietly();
    }

    private void closeQuietly() {
        closeQuietly(response != null ? response.body() : null);
        // 主动 cancel Call：seek / 换源并发关闭时立即唤醒阻塞在 socket read 上的加载线程
        if (call != null) {
            try {
                call.cancel();
            } catch (Exception ignored) {
            }
        }
        response = null;
        inputStream = null;
        call = null;
        if (opened) {
            opened = false;
            transferEnded();
        }
    }

    private static void closeQuietly(ResponseBody body) {
        if (body != null) {
            try {
                body.close();
            } catch (Exception ignored) {
            }
        }
    }
}
