package com.dsfish.bilitv.api;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 弹幕接口。
 *
 * 主通道：/x/v1/dm/list.so?oid=<cid>&type=1
 * 实测返回的是经典 XML（<d p="出现秒,模式,字号,颜色,...">文本</d>），而且带 Content-Encoding: deflate
 * （raw deflate，没有 zlib 头），所以 Http.getBytes 自己解压。
 * 兜底：https://comment.bilibili.com/<cid>.xml。
 * 另外手写了一个极简 protobuf 读取器（DmSegMobileReply），接口哪天改成 protobuf 也能直接用。
 *
 * oid 用视频/剧集的 cid。点播弹幕走本类；直播弹幕是 WebSocket 长连接协议，由 LiveDanmaku 单独处理。
 */
public class Danmaku {

    public static class Item {
        /** 出现时间（毫秒） */
        public long timeMs;
        /** 1/2/3 = 滚动，4 = 底部，5 = 顶部，6 = 逆向滚动 */
        public int mode = 1;
        /** RGB 颜色（不含 alpha） */
        public int color = 0xFFFFFF;
        public String text = "";
        /** 窗口内相同内容合并后的重复条数（1 表示未合并；时间轴仍取首条出现时间） */
        public int repeat = 1;
    }

    /** 显示时同文弹幕合并窗口（毫秒）；合并应在后台线程完成，避免占用 UI 线程 */
    public static final long MERGE_WINDOW_MS = 8000L;

    /**
     * 弹幕显示前的预处理：按时间窗口合并同文弹幕。
     * 只做数据整理，不依赖 Android，调用方应放在后台线程执行。
     */
    public static List<Item> prepareForDisplay(List<Item> items) {
        return mergeDuplicates(items, MERGE_WINDOW_MS);
    }

    /**
     * 合并时间窗口内重复出现的相同文本弹幕（纯 Java 便于单测）。
     *
     * - 返回新的列表与新的 Item 副本，绝不修改入参，重复调用幂等安全；
     * - 保留首条 Item 的 timeMs（保持按时间升序，二分查找与进度对齐逻辑不用变）；
     * - 滚动 / 顶部 / 底部分开合并，避免固定弹幕和滚动弹幕混成一组；
     * - 单组最多合并到 99 条，超出后重新起一组（仅做数量去重，界面不再显示重复次数）。
     */
    public static List<Item> mergeDuplicates(List<Item> src, long windowMs) {
        if (src == null || src.isEmpty()) return new ArrayList<>();
        List<Item> out = new ArrayList<>(src.size());
        final class Bucket {
            Item rep;
            long lastTime;
            Bucket(Item rep, long lastTime) { this.rep = rep; this.lastTime = lastTime; }
        }
        java.util.Map<String, Bucket> map = new java.util.HashMap<>();
        for (int i = 0; i < src.size(); i++) {
            Item it = src.get(i);
            if (it == null) continue;
            String txt = it.text == null ? "" : it.text.trim();
            if (txt.isEmpty()) continue;
            int bucketId = it.mode == 4 ? 4 : (it.mode == 5 ? 5 : 1);
            String key = bucketId + "|" + txt;
            Bucket b = map.get(key);
            if (b != null && (it.timeMs - b.lastTime) <= windowMs && b.rep.repeat < 99) {
                b.rep.repeat++;
                b.lastTime = it.timeMs;
                continue;
            }
            Item copy = new Item();
            copy.timeMs = it.timeMs;
            copy.mode = it.mode;
            copy.color = it.color;
            copy.text = it.text;
            copy.repeat = 1;
            out.add(copy);
            map.put(key, new Bucket(copy, it.timeMs));
            // 简单防膨胀：map 较大时清理超出窗口的旧条目
            if (map.size() > 256) {
                java.util.Iterator<java.util.Map.Entry<String, Bucket>> it2 = map.entrySet().iterator();
                while (it2.hasNext()) {
                    if (it.timeMs - it2.next().getValue().lastTime > windowMs) it2.remove();
                }
            }
        }
        return out;
    }

    /** 拉取并解析弹幕，按时间升序返回 */
    public static List<Item> list(long oid) throws Exception {
        List<Item> items = new ArrayList<>();
        String via = "none";
        String err = null;
        try {
            byte[] data = Http.getBytes(
                    BiliApi.API + "/x/v1/dm/list.so?oid=" + oid + "&type=1", BiliApi.REF_WWW);
            // 实测这个接口返回的是 XML（deflate 压缩）；万一哪天换成 protobuf，也能自动识别
            if (looksLikeXml(data)) {
                items = parseXml(new String(data, "UTF-8"));
                via = "xml";
            } else {
                items = parseProto(data);
                via = "protobuf";
            }
        } catch (Exception e) {
            err = String.valueOf(e.getMessage());
        }
        if (items.isEmpty()) {
            try {
                byte[] data = Http.getBytes(
                        "https://comment.bilibili.com/" + oid + ".xml", BiliApi.REF_WWW);
                if (looksLikeXml(data)) {
                    items = parseXml(new String(data, "UTF-8"));
                    via = "xml-fallback";
                } else {
                    items = parseProto(data);
                    via = "protobuf-fallback";
                }
            } catch (Exception e) {
                com.dsfish.bilitv.AppLog.w("BiliTV", "danmaku failed oid=" + oid + " first=" + err + " " + e);
            }
        }
        com.dsfish.bilitv.AppLog.i("BiliTV", "danmaku oid=" + oid + " via=" + via
                + " count=" + items.size() + (err == null ? "" : " err=" + err));
        Collections.sort(items, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                return a.timeMs < b.timeMs ? -1 : (a.timeMs > b.timeMs ? 1 : 0);
            }
        });
        return items;
    }

    /** 分段弹幕单段时长（B 站 seg.so 固定 6 分钟一段） */
    public static final long SEGMENT_MS = 6 * 60 * 1000L;

    /**
     * 拉取 B 站分段弹幕（/x/v2/dm/web/seg.so，WBI 签名，返回 protobuf DmSegMobileReply）。
     * 与 list.so 的「全池容量截断」不同，seg.so 按时间片下发该 6 分钟内的弹幕，长视频后半段弹幕不再变稀。
     * 失败直接抛异常，由调用方决定是否回退 list.so。
     */
    public static List<Item> segment(long oid, int segmentIndex) throws Exception {
        if (segmentIndex <= 0) throw new IllegalArgumentException("segmentIndex must >= 1");
        java.util.Map<String, String> params = new java.util.LinkedHashMap<>();
        params.put("type", "1");
        params.put("oid", String.valueOf(oid));
        params.put("segment_index", String.valueOf(segmentIndex));
        String url = BiliRequest.signedUrl(BiliApi.API + "/x/v2/dm/web/seg.so", params);
        byte[] data = Http.getBytes(url, BiliApi.REF_WWW);
        List<Item> items = parseSegmentPayload(data);
        com.dsfish.bilitv.AppLog.i("BiliTV", "danmaku seg oid=" + oid + " seg=" + segmentIndex
                + " count=" + items.size());
        return items;
    }

    /**
     * 分段接口载荷解析与格式校验（纯解析逻辑抽出便于 JVM 直测）：
     * - XML 分支必须先通过 isDanmakuXmlEnvelope 根标签校验（拒绝 <!DOCTYPE html>/<html>/<Error> 等 200 错误页）；
     * - 非 XML 分支走严格 protobuf 解析（JSON/截断/非法 wire 一律抛 IOException）；
     * 校验失败一律抛出异常，让上层走 list.so 回退，绝不把错误页误判成「合法空段」。
     */
    static List<Item> parseSegmentPayload(byte[] data) throws Exception {
        List<Item> items;
        // protobuf 首字段 tag=0x0A 恰好是换行符：若跳过它后第二字节长度恰好是 60（'<'），
        // looksLikeXml 会把整段 protobuf 误判成 XML。因此首字节为 0x0A 时优先按 protobuf 处理。
        int off = (data != null && data.length >= 3 && (data[0] & 0xFF) == 0xEF
                && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) ? 3 : 0;
        boolean startsWithProtoTag = data != null && off < data.length && (data[off] & 0xFF) == 0x0A;
        if (!startsWithProtoTag && looksLikeXml(data)) {
            if (!isDanmakuXmlEnvelope(data)) {
                throw new java.io.IOException("seg.so xml root is not danmaku <i> envelope");
            }
            items = parseXml(new String(data, "UTF-8"));
        } else {
            try {
                items = parseProto(data);
            } catch (java.io.IOException protoError) {
                // 首字节 0x0A 既是 protobuf elems 字段的 tag，也可能是合法 XML 的前导换行：
                // 先按 protobuf 严格解析；仅当解析失败且整段确实是 <i> 弹幕 XML 信封时再回退 XML。
                if (!startsWithProtoTag || !isDanmakuXmlPayload(data)) {
                    throw protoError;
                }
                items = parseXml(new String(data, "UTF-8"));
            }
        }
        Collections.sort(items, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                return a.timeMs < b.timeMs ? -1 : (a.timeMs > b.timeMs ? 1 : 0);
            }
        });
        return items;
    }

    /**
     * 纯字节层校验是否为 B 站弹幕 XML 信封（根元素必须是 <i>）。
     * 支持前置 UTF-8 BOM、空白、<?xml ...?> 声明与 <!-- ... --> 注释；不调用 android.util.Xml，可在 JVM 单测直接运行。
     */
    static boolean isDanmakuXmlEnvelope(byte[] data) {
        if (data == null || data.length == 0) return false;
        int len = Math.min(data.length, 16384);
        final String head;
        try {
            head = new String(data, 0, len, "ISO-8859-1");   // 1 字节对 1 字符，下标与原始字节严格一致
        } catch (Exception e) {
            return false;
        }
        int i = 0;
        if (len >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            i = 3;
        }
        while (i < len) {
            char c = head.charAt(i);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                i++;
                continue;
            }
            if (head.startsWith("<?", i)) {
                int end = head.indexOf("?>", i + 2);
                if (end < 0) return false;
                i = end + 2;
                continue;
            }
            if (head.startsWith("<!--", i)) {
                int end = head.indexOf("-->", i + 4);
                if (end < 0) return false;
                i = end + 3;
                continue;
            }
            if (c != '<') return false;
            // <!DOCTYPE html>（'!' 非字母）、<html>、<Error> 都在这里被拦下；<i> 后必须是合法分隔符
            int nameStart = i + 1;
            if (nameStart >= len) return false;
            char n0 = head.charAt(nameStart);
            if (!((n0 >= 'A' && n0 <= 'Z') || (n0 >= 'a' && n0 <= 'z'))) return false;
            int nameEnd = nameStart + 1;
            while (nameEnd < len) {
                char nc = head.charAt(nameEnd);
                if ((nc >= 'A' && nc <= 'Z') || (nc >= 'a' && nc <= 'z')
                        || (nc >= '0' && nc <= '9') || nc == ':' || nc == '_' || nc == '-') {
                    nameEnd++;
                } else {
                    break;
                }
            }
            if (nameEnd >= len || !"i".equals(head.substring(nameStart, nameEnd))) return false;
            char endCh = head.charAt(nameEnd);
            return endCh == '>' || endCh == '/' || endCh == ' ' || endCh == '\t' || endCh == '\r' || endCh == '\n';
        }
        return false;
    }

    /**
     * 把一段新弹幕按 timeMs 升序合并进已有有序列表（纯 Java 便于单测）。
     * - 不修改入参，返回新列表；
     * - 若 timeMs 相同且文本、mode 也相同则去重；
     * - 只做合并与去重，保持严格非降序时间轴，供二分查找和游标校正使用。
     */
    public static List<Item> mergeSortedItems(List<Item> base, List<Item> extra) {
        List<Item> out = new ArrayList<>();
        if (base == null || base.isEmpty()) {
            if (extra != null) out.addAll(extra);
            return out;
        }
        if (extra == null || extra.isEmpty()) {
            out.addAll(base);
            return out;
        }
        int i = 0, j = 0;
        int n = base.size(), m = extra.size();
        while (i < n && j < m) {
            Item a = base.get(i), b = extra.get(j);
            if (a.timeMs < b.timeMs) {
                out.add(a); i++;
            } else if (b.timeMs < a.timeMs) {
                out.add(b); j++;
            } else {
                // timeMs 相等：保留原列表项，只有内容/类型不同才一并保留新项
                out.add(a);
                i++;
                if (a.mode != b.mode || a.text == null || !a.text.equals(b.text)) {
                    out.add(b);
                    j++;
                } else {
                    j++;
                }
            }
        }
        while (i < n) out.add(base.get(i++));
        while (j < m) out.add(extra.get(j++));
        return out;
    }

    /** 既是 XML 形态、根元素又确实是 B 站弹幕 <i> 信封（带 BOM / 前导空白 / 声明 / 注释均可识别）。 */
    static boolean isDanmakuXmlPayload(byte[] data) {
        return looksLikeXml(data) && isDanmakuXmlEnvelope(data);
    }

    /** 跳过可选 UTF-8 BOM 与空白后以 < 开头就是 XML */
    private static boolean looksLikeXml(byte[] data) {
        if (data == null) return false;
        int start = (data.length >= 3 && (data[0] & 0xFF) == 0xEF
                && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) ? 3 : 0;
        for (int i = start; i < data.length; i++) {
            byte b = data[i];
            if (b == ' ' || b == '\n' || b == '\r' || b == '\t') continue;
            return b == '<';
        }
        return false;
    }

    // ================= protobuf =================
    // DmSegMobileReply { repeated DanmakuElem elems = 1; }
    // DanmakuElem { id=1, progress=2(ms), mode=3, fontsize=4, color=5,
    //               midHash=6, content=7, ctime=8, weight=9, action=10,
    //               pool=11, idStr=12, attr=13 }

    /**
     * 严格解析 DmSegMobileReply：HTTP 200 的 JSON 风控页 / HTML / 截断数据必须抛 IOException，
     * 不能静默返回空列表让上层误判成「该 6 分钟段没有弹幕」而跳过 list.so 回退。
     */
    static List<Item> parseProto(byte[] data) throws java.io.IOException {
        List<Item> out = new ArrayList<>();
        if (data == null || data.length == 0) return out;   // proto3 全空消息编码即 0 字节，属于合法空段
        Reader r = new Reader(data);
        while (r.hasMore()) {
            long tag = r.varint();
            if (tag <= 0 || tag > 0xFFFFFFFFL) {
                throw new java.io.IOException("invalid proto tag varint: " + tag);
            }
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (field <= 0) {
                throw new java.io.IOException("invalid proto field number: " + field);
            }
            if (field == 1 && wire == 2) {
                Item it = parseElem(r.bytes());
                if (it != null) out.add(it);
            } else {
                r.skip(wire);
            }
        }
        return out;
    }

    private static Item parseElem(byte[] data) throws java.io.IOException {
        Reader r = new Reader(data);
        Item it = new Item();
        boolean hasText = false;
        while (r.hasMore()) {
            long tag = r.varint();
            if (tag <= 0 || tag > 0xFFFFFFFFL) {
                throw new java.io.IOException("invalid elem tag varint");
            }
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (field <= 0) throw new java.io.IOException("invalid elem field number");
            switch (field) {
                case 2:  // progress：出现时间（毫秒）
                    it.timeMs = r.varint();
                    break;
                case 3:  // mode
                    it.mode = (int) r.varint();
                    break;
                case 5:  // color
                    it.color = (int) r.varint() & 0xFFFFFF;
                    break;
                case 7:  // content
                    it.text = r.string();
                    hasText = true;
                    break;
                default:
                    r.skip(wire);
                    break;
            }
        }
        if (!hasText || it.text.isEmpty()) return null;
        // 高级弹幕 / 代码弹幕 / BAS 需要专门渲染，直接跳过
        if (it.mode == 7 || it.mode == 8 || it.mode == 9) return null;
        return it;
    }

    /** 极简 protobuf 读取器 */
    private static class Reader {
        private final byte[] buf;
        private int pos;

        Reader(byte[] buf) {
            this.buf = buf;
        }

        boolean hasMore() {
            return pos < buf.length;
        }

        long varint() throws java.io.IOException {
            long result = 0;
            for (int shift = 0; shift <= 63; shift += 7) {
                if (pos >= buf.length) throw new java.io.IOException("truncated varint");
                int b = buf[pos++] & 0xFF;
                result |= ((long) (b & 0x7F)) << shift;
                if ((b & 0x80) == 0) return result;
            }
            throw new java.io.IOException("varint overflow");
        }

        byte[] bytes() throws java.io.IOException {
            long rawLen = varint();
            // 用减法防 int 溢出：pos + rawLen 在长整型外可能绕回负数
            if (rawLen < 0 || rawLen > (long) (buf.length - pos)) {
                throw new java.io.IOException("bad length-delimited size: " + rawLen);
            }
            int len = (int) rawLen;
            byte[] out = new byte[len];
            System.arraycopy(buf, pos, out, 0, len);
            pos += len;
            return out;
        }

        String string() throws java.io.IOException {
            return new String(bytes(), "UTF-8");
        }

        void skip(int wire) throws java.io.IOException {
            switch (wire) {
                case 0:
                    varint();
                    break;
                case 1:
                    if (buf.length - pos < 8) throw new java.io.IOException("truncated fixed64");
                    pos += 8;
                    break;
                case 2:
                    bytes();
                    break;
                case 5:
                    if (buf.length - pos < 4) throw new java.io.IOException("truncated fixed32");
                    pos += 4;
                    break;
                default:
                    // group(3/4) 与保留 wire type(6/7) 在 proto3 DmSegMobileReply 中不会出现；
                    // 非 protobuf 响应（如 JSON 首字节 '{' -> wire 3）在这里直接判非法抛错
                    throw new java.io.IOException("invalid proto wire type: " + wire);
            }
        }
    }

    // ================= XML 兜底 =================
    // <d p="出现秒,模式,字号,颜色,发送时间,池,uid,弹幕id">文本</d>

    private static List<Item> parseXml(String xml) throws Exception {
        List<Item> out = new ArrayList<>();
        if (xml == null || xml.isEmpty()) return out;
        XmlPullParser p = Xml.newPullParser();
        p.setInput(new ByteArrayInputStream(xml.getBytes("UTF-8")), "UTF-8");
        int ev = p.getEventType();
        int guard = 0;
        while (ev != XmlPullParser.END_DOCUMENT && guard++ < 300000) {
            try {
                if (ev == XmlPullParser.START_TAG && "d".equals(p.getName())) {
                    String attr = p.getAttributeValue(null, "p");
                    String text = p.nextText();
                    if (attr != null && text != null && !text.isEmpty()) {
                        String[] parts = attr.split(",");
                        Item it = new Item();
                        try {
                            it.timeMs = (long) (Double.parseDouble(parts[0]) * 1000);
                            it.mode = Integer.parseInt(parts[1]);
                            it.color = Integer.parseInt(parts[3]) & 0xFFFFFF;
                        } catch (Exception ignored) {
                        }
                        it.text = text;
                        if (it.mode != 7 && it.mode != 8 && it.mode != 9) out.add(it);
                    }
                }
                ev = p.next();
            } catch (Exception e) {
                // 个别节点（CDATA / 实体拼接 / 截断）解析不动时，已经拿到的先留着用，
                // 别把整包弹幕一起丢掉
                com.dsfish.bilitv.AppLog.w("BiliTV", "dm xml stop at " + out.size() + ": " + e.getMessage());
                break;
            }
        }
        return out;
    }
}

