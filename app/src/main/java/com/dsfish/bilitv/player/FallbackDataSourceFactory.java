package com.dsfish.bilitv.player;

import android.net.Uri;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DataSpec;
import com.google.android.exoplayer2.upstream.TransferListener;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 带备用地址回退的数据源。
 *
 * B 站 CDN 常出现「探测能连通，但真正拉流时连接被掐断（unexpected end of stream）」的情况。
 * 本实现处理两类故障：
 * 1. open 失败：按候选顺序逐个换地址（第一次 open 优先从 MediaItem 给定的 URI 开始，
 *    保证上层「换源重试」指定的候选地址真正生效），并把当前成功的地址记进共享 preferred；
 * 2. read 中途 IOException：关闭断掉的连接，从下一条候选地址、按当前已读字节偏移重新 Range 起流，
 *    尽量不让播放器整条重载。EOF 正常返回 -1，不触发换源。
 */
public class FallbackDataSourceFactory implements DataSource.Factory {

    private final List<String> urls;
    private final DataSource.Factory delegate;
    private final String tag;
    /** 上次成功的地址下标（同一 factory 创建的多个 DataSource 共享） */
    private final AtomicInteger preferred = new AtomicInteger(0);

    public FallbackDataSourceFactory(List<String> urls, DataSource.Factory delegate, String tag) {
        this.urls = urls;
        this.delegate = delegate;
        this.tag = tag;
    }

    @Override
    public DataSource createDataSource() {
        return new DataSource() {

            private final UrlFailoverPolicy policy = new UrlFailoverPolicy(urls, preferred);
            private DataSource current;
            private TransferListener pendingListener;
            private DataSpec currentSpec;
            private long position;

            @Override
            public void addTransferListener(TransferListener transferListener) {
                if (transferListener != null) pendingListener = transferListener;
            }

            @Override
            public long open(DataSpec dataSpec) throws IOException {
                closeCurrentQuietly();
                currentSpec = dataSpec;
                position = dataSpec.position;
                if (policy.size() == 0) throw new IOException("无可用播放地址");
                String requested = dataSpec.uri != null ? dataSpec.uri.toString() : null;
                return openFromCandidates(dataSpec, requested, position);
            }

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                if (length == 0) return 0;
                if (current == null || currentSpec == null) {
                    throw new IOException("DataSource not open");
                }
                IOException lastError = null;
                // 每次 read 最多触发候选数轮换源重开，避免在所有线路都断开时死循环
                int maxReopens = Math.max(1, policy.size());
                for (int attempt = 0; attempt <= maxReopens; attempt++) {
                    try {
                        int n = current.read(buffer, offset, length);
                        if (n > 0) position += n;
                        return n;
                    } catch (IOException e) {
                        lastError = e;
                        int failedIdx = policy.currentIndex();
                        com.dsfish.bilitv.AppLog.w("BiliTV", tag + " read fail on #"
                                + failedIdx + " pos=" + position + " : " + e);
                        policy.markFailed(failedIdx);
                        closeCurrentQuietly();
                        if (attempt == maxReopens) break;
                        // 按断点偏移从剩余候选重开；openFromCandidates 内部已把所有候选试完才抛异常
                        openFromCandidates(currentSpec, currentSpec.uri != null
                                ? currentSpec.uri.toString() : null, position);
                    }
                }
                throw lastError != null ? lastError : new IOException("读取播放流失败");
            }

            @Override
            public Uri getUri() {
                return current == null ? null : current.getUri();
            }

            @Override
            public void close() throws IOException {
                currentSpec = null;
                closeCurrentQuietly();
            }

            private long openFromCandidates(DataSpec baseSpec, String requestedUrl, long pos)
                    throws IOException {
                List<Integer> order = policy.candidatesForOpen(requestedUrl);
                IOException last = null;
                for (Integer boxed : order) {
                    int i = boxed.intValue();
                    String u = policy.urlAt(i);
                    DataSource ds = null;
                    try {
                        long len = baseSpec.length == C.LENGTH_UNSET ? C.LENGTH_UNSET
                                : Math.max(0, baseSpec.length - (pos - baseSpec.position));
                        DataSpec spec = baseSpec.buildUpon()
                                .setUri(Uri.parse(u))
                                .setPosition(pos)
                                .setLength(len)
                                .build();
                        ds = delegate.createDataSource();
                        if (pendingListener != null) ds.addTransferListener(pendingListener);
                        long openedLen = ds.open(spec);
                        current = ds;
                        policy.markOpened(i);
                        if (i != 0) {
                            com.dsfish.bilitv.AppLog.i("BiliTV", tag + " using url #" + i
                                    + " host=" + PlaybackErrorRecovery.hostOf(u));
                        }
                        return openedLen;
                    } catch (IOException e) {
                        last = e;
                        policy.markFailed(i);
                        closeQuietly(ds);
                        com.dsfish.bilitv.AppLog.w("BiliTV", tag + " open fail #" + i
                                + " host=" + PlaybackErrorRecovery.hostOf(u) + " pos=" + pos);
                    }
                }
                throw last != null ? last : new IOException("无可用播放地址");
            }

            private void closeCurrentQuietly() {
                DataSource c = current;
                current = null;
                closeQuietly(c);
            }

            private void closeQuietly(DataSource ds) {
                if (ds != null) {
                    try {
                        ds.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        };
    }
}
