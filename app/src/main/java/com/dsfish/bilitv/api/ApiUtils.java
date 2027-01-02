package com.dsfish.bilitv.api;

import android.text.TextUtils;
import org.json.JSONObject;

import java.util.Locale;

final class ApiUtils {
    static String shortUrl(String u) {
        if (u == null) return "";
        int q = u.indexOf('?');
        String base = q > 0 ? u.substring(0, q) : u;
        return base.length() > 70 ? base.substring(0, 70) : base;
    }

    static String fixPic(String url) {
        if (TextUtils.isEmpty(url)) return "";
        if (url.startsWith("//")) return "https:" + url;
        if (url.startsWith("http://")) return "https://" + url.substring(7);
        return url;
    }

    static String firstNonEmpty(String... ss) {
        for (String s : ss) {
            if (!TextUtils.isEmpty(s)) return s;
        }
        return "";
    }

    static long firstPositive(long... vs) {
        for (long v : vs) {
            if (v > 0) return v;
        }
        return 0;
    }

    /**
     * 空间页（投稿 / 合集 / 系列）条目的上传时间（unix 秒）。
     * 投稿 vlist 用 created；合集、系列和投稿兜底接口的 archives 用 pubdate（缺失时退回 ctime）。
     */
    static long spacePubAt(JSONObject it) {
        if (it == null) return 0;
        return firstPositive(it.optLong("created"), it.optLong("pubdate"), it.optLong("ctime"));
    }

    public static String formatCount(long n) {
        if (n >= 100_000_000L) return String.format(Locale.US, "%.1f亿", n / 100_000_000.0);
        if (n >= 10_000L) return String.format(Locale.US, "%.1f万", n / 10_000.0);
        return String.valueOf(n);
    }

    /**
     * 播放量文案。动态等接口给的是**字符串**，热门视频还会是 "1.2万" 这种，
     * 直接用 optLong 解析会抛 NumberFormatException 变成 0（这就是「0 次播放」的来源）。
     * 所以这里按字符串原样处理，0 或 "-" 一律不显示。
     */
    public static String playText(JSONObject stat) {
        if (stat == null) return "";
        Object raw = stat.opt("play");
        if (raw == null) return "";
        String s;
        if (raw instanceof Number) {
            long n = ((Number) raw).longValue();
            if (n <= 0) return "";
            s = formatCount(n);
        } else {
            s = String.valueOf(raw).trim();
            if (TextUtils.isEmpty(s) || "-".equals(s) || "0".equals(s)) return "";
        }
        return s + "次观看";
    }

    /** 视频时长格式：有小时显示 xx:yy:zz（时:分:秒，各两位），小时为 0 时只显示 yy:zz（分:秒）。 */
    public static String formatDuration(long sec) {
        if (sec <= 0) return "";
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        if (h > 0) return String.format(Locale.US, "%02d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    /** 把接口里的 "mm:ss" / "hh:mm:ss" 时长字符串统一成 xx:yy:zz；解析失败原样返回。 */
    public static String formatDurationText(String raw) {
        if (raw == null) return "";
        String text = raw.trim();
        if (text.isEmpty()) return "";
        try {
            String[] p = text.split(":");
            long sec;
            if (p.length == 2) {
                sec = Long.parseLong(p[0]) * 60 + Long.parseLong(p[1]);
            } else if (p.length == 3) {
                sec = Long.parseLong(p[0]) * 3600 + Long.parseLong(p[1]) * 60 + Long.parseLong(p[2]);
            } else {
                return text;
            }
            return sec > 0 ? formatDuration(sec) : text;
        } catch (Exception e) {
            return text;
        }
    }

}
