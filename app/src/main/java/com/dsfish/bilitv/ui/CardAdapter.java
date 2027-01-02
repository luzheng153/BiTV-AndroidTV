package com.dsfish.bilitv.ui;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.dsfish.bilitv.R;
import com.dsfish.bilitv.model.CardItem;

import java.util.ArrayList;
import java.util.List;

/** 通用卡片适配器：推荐 / 直播 / 动态共用 */
public class CardAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public interface OnItemClick {
        void onClick(CardItem item);
    }

    /** v3.0.1：卡片拿到焦点时的回调（主界面用来把列表往上顶一点，露出卡片底部光圈） */
    public interface OnCardFocus {
        void onCardFocus(View card);
    }

    private static final int VT_CARD = 0;
    private static final int VT_DYNAMIC = 1;
    private static final int VT_ZONE = 2;

    /** 局部刷新 payload：只更新标题 / 作者 / 时长 / 角标 / 副标题文字，不重新加载封面。 */
    static final Object PAYLOAD_TEXT_ONLY = new Object();

    private final Context ctx;
    private final List<CardItem> data = new ArrayList<>();
    private final OnItemClick click;
    private static final FocusEffect FOCUS_EFFECT = FocusEffect.INSTANCE;
    private boolean dynamicMode;
    private OnCardFocus cardFocus;

    public void setOnCardFocus(OnCardFocus l) {
        this.cardFocus = l;
    }

    public CardAdapter(Context ctx, boolean dynamicMode, OnItemClick click) {
        this.ctx = ctx;
        this.dynamicMode = dynamicMode;
        this.click = click;
    }

    public void setDynamicMode(boolean d) {
        this.dynamicMode = d;
    }

    public List<CardItem> getData() {
        return data;
    }

    public void clear() {
        int count = data.size();
        if (count == 0) return;
        data.clear();
        notifyItemRangeRemoved(0, count);
    }

    /** 分页追加：只通知新增区间，已经显示 / 绑定的卡片不重绑。 */
    public void addAll(List<CardItem> items) {
        if (items == null || items.isEmpty()) return;
        int start = data.size();
        data.addAll(items);
        notifyItemRangeInserted(start, items.size());
    }

    /**
     * 增量替换整份列表：前缀相同的卡片尽量原地保留，文字变化走 payload 局部刷新，
     * 仅新增 / 删除尾部区间；只有顺序错位或无稳定 key 时才回退 clear + addAll。
     * 用于后台刷新第 1 页、缓存恢复、收藏夹 / 番剧列表重建等避免整列表重绑。
     */
    public void replaceIncremental(List<CardItem> items) {
        if (items == data) return;
        if (items == null || items.isEmpty()) {
            clear();
            return;
        }
        int oldSize = data.size();
        if (oldSize == 0) {
            addAll(items);
            return;
        }
        // 只对带相对时间的卡片计算当前尾文案：时间戳没变但跨天时也要触发 payload 刷新。
        ArrayList<String> newTails = new ArrayList<>(items.size());
        for (int k = 0; k < items.size(); k++) {
            CardItem it = items.get(k);
            newTails.add(it != null && (it.watchAt > 0 || it.pubAt > 0) ? feedTail(it) : null);
        }
        CardListDiff.ApplyResult result = CardListDiff.apply(data, items, newTails);
        if (result.fallbackReplace) {
            clear();
            addAll(items);
            return;
        }
        for (CardListDiff.Op op : result.ops) {
            if (op.kind == CardListDiff.OP_CHANGE_TEXT) {
                notifyItemRangeChanged(op.start, op.count, PAYLOAD_TEXT_ONLY);
            } else if (op.kind == CardListDiff.OP_CHANGE_FULL) {
                notifyItemRangeChanged(op.start, op.count);
            } else if (op.kind == CardListDiff.OP_INSERT) {
                notifyItemRangeInserted(op.start, op.count);
            } else if (op.kind == CardListDiff.OP_REMOVE) {
                notifyItemRangeRemoved(op.start, op.count);
            }
        }
    }

    /** 按位置移除一条（推荐负反馈成功后使用），越界时忽略。 */
    public CardItem removeAt(int position) {
        if (position < 0 || position >= data.size()) return null;
        CardItem removed = data.remove(position);
        notifyItemRemoved(position);
        return removed;
    }

    @Override
    public int getItemViewType(int position) {
        CardItem it = data.get(position);
        if (it.type == CardItem.TYPE_ZONE) return VT_ZONE;
        if (dynamicMode) return VT_DYNAMIC;
        return VT_CARD;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layout;
        if (viewType == VT_DYNAMIC) layout = R.layout.item_dynamic;
        else if (viewType == VT_ZONE) layout = R.layout.item_zone;
        else layout = R.layout.item_card;
        View v = LayoutInflater.from(ctx).inflate(layout, parent, false);
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View view, boolean hasFocus) {
                FOCUS_EFFECT.onFocusChange(view, hasFocus);
                if (hasFocus && cardFocus != null) cardFocus.onCardFocus(view);
            }
        });
        final RecyclerView.ViewHolder holder;
        if (viewType == VT_DYNAMIC) holder = new DynHolder(v);
        else if (viewType == VT_ZONE) holder = new ZoneHolder(v);
        else holder = new CardHolder(v);
        // 监听器随 ViewHolder 复用，点击时按当前位置取卡片，避免每次绑定都 new 一个监听器
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                int pos = holder.getBindingAdapterPosition();
                if (pos == RecyclerView.NO_POSITION || pos >= data.size()) return;
                // v2.7：手指 / 鼠标点到哪张，焦点就跟到哪张，遥控器可以接着从这儿走
                view.requestFocusFromTouch();
                if (click != null) click.onClick(data.get(pos));
            }
        });
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        CardItem item = data.get(position);
        if (holder instanceof CardHolder) {
            ((CardHolder) holder).bind(item);
        } else if (holder instanceof DynHolder) {
            ((DynHolder) holder).bind(item);
        } else if (holder instanceof ZoneHolder) {
            ((ZoneHolder) holder).bind(item);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position,
                                 @NonNull List<Object> payloads) {
        if (!payloads.isEmpty() && payloads.contains(PAYLOAD_TEXT_ONLY)) {
            CardItem item = data.get(position);
            if (holder instanceof CardHolder) {
                ((CardHolder) holder).bindText(item);
            } else if (holder instanceof DynHolder) {
                ((DynHolder) holder).bindText(item);
            } else if (holder instanceof ZoneHolder) {
                ((ZoneHolder) holder).bind(item);
            }
            return;
        }
        onBindViewHolder(holder, position);
    }

    @Override
    public int getItemCount() {
        return data.size();
    }

    /**
     * 列表封面：在 1080P、320dpi 四列网格下卡片封面约 416×234px（208×117dp），
     * 动态封面 400×224px，按 480×270 采样并使用 RGB_565，避免把 1080P 原图整张解码进内存。
     */
    private static final RequestOptions IMG_OPT = new RequestOptions()
            .override(480, 270)
            .format(DecodeFormat.PREFER_RGB_565)
            .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
            .placeholder(R.drawable.bg_card)
            .error(R.drawable.bg_card);

    /** 字体是否支持该字符：0=未知 1=支持 2=不支持。byte[] 直接按下标读，避免 HashMap<Character> 每次装箱。 */
    private static final byte[] GLYPH_STATE = new byte[65536];
    private static android.text.TextPaint glyphPaint;

    private static boolean hasGlyph(char c) {
        synchronized (GLYPH_STATE) {
            byte cached = GLYPH_STATE[c];
            if (cached == 1) return true;
            if (cached == 2) return false;
            if (glyphPaint == null) {
                glyphPaint = new android.text.TextPaint();
                glyphPaint.setTextSize(24);
            }
            boolean r;
            try {
                // Paint.hasGlyph 是 API 23 新增；Android 5（API 21/22）无法可靠判断缺字，
                // 保留原字符而不是误删。
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                    r = glyphPaint.hasGlyph(String.valueOf(c));
                } else {
                    r = true;
                }
            } catch (Throwable t) {
                r = true;   // 异常时不误删
            }
            GLYPH_STATE[c] = (byte) (r ? 1 : 2);
            return r;
        }
    }

    interface GlyphLookup {
        boolean ok(char c);
    }

    /** 已清洗字符串缓存（800 条上限）：滚动回已绑定过的卡片时不再逐字符扫描和分配 StringBuilder。 */
    private static final android.util.LruCache<String, String> CLEAN_CACHE =
            new android.util.LruCache<String, String>(800) {
                @Override
                protected int sizeOf(String key, String value) {
                    return 1;
                }
            };

    /**
     * 清理字体显示不出来的字符（emoji、生僻符号、零宽字符等），
     * 否则 Android 6 的中文字体会把它们渲染成方框。
     */
    static String clean(String s) {
        if (s == null || s.isEmpty()) return "";
        String hit = CLEAN_CACHE.get(s);
        if (hit != null) return hit;
        String out = cleanFiltered(s, new GlyphLookup() {
            @Override
            public boolean ok(char c) {
                return hasGlyph(c);
            }
        });
        CLEAN_CACHE.put(s, out);
        return out;
    }

    /** 纯 Java 清洗逻辑（不依赖 TextUtils/TextPaint，供 JVM 单测直接验证）。 */
    static String cleanFiltered(String s, GlyphLookup lookup) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isSurrogate(c)) continue;                 // emoji
            if (c < 0x20 || (c >= 0x7F && c < 0xA0)) continue;      // 控制字符
            if (c >= 0x200B && c <= 0x200F) continue;               // 零宽字符
            if (c >= 0xFE00 && c <= 0xFE0F) continue;               // 变体选择符
            if (c == 0xFEFF || c == 0xFFFD) continue;
            if (c > 0x7F && lookup != null && !lookup.ok(c)) continue;
            sb.append(c);
        }
        return sb.toString().trim();
    }

    private static final Object TIME_TEXT_LOCK = new Object();
    private static long timeTextMinute = Long.MIN_VALUE;
    private static final java.util.HashMap<Long, String> WATCH_TEXT_CACHE = new java.util.HashMap<>();
    private static final java.util.HashMap<Long, String> PUB_TEXT_CACHE = new java.util.HashMap<>();
    private static final ThreadLocal<java.util.Calendar[]> CALS = new ThreadLocal<java.util.Calendar[]>() {
        @Override
        protected java.util.Calendar[] initialValue() {
            return new java.util.Calendar[]{java.util.Calendar.getInstance(), java.util.Calendar.getInstance()};
        }
    };

    static void loadImage(Context c, ImageView iv, String url) {
        if (c == null || iv == null) return;
        if (TextUtils.isEmpty(url)) {
            Glide.with(c).clear(iv);
            iv.setImageDrawable(null);
            return;
        }
        Glide.with(c).load(url).apply(IMG_OPT).into(iv);
    }

    /**
     * 卡片副标题尾部文案：
     * 历史（watchAt>0）保持只显示最后观看时间；直播卡片保持原逻辑只显示 duration；
     * 视频卡片同时显示上传时间与播放量（两者都有时用「 · 」连接）。
     */
    static String feedTail(CardItem it) {
        if (it == null) return "";
        if (it.watchAt > 0) return watchTimeText(it.watchAt);
        String views = clean(it.duration);
        if (!it.isLive() && views.endsWith("次观看")) {
            // 视频卡片播放量简称「x次」：如 5260次观看 -> 5260次
            views = views.substring(0, views.length() - 3) + "次";
        }
        String pub = (!it.isLive() && it.pubAt > 0) ? pubTimeText(it.pubAt) : "";
        if (!TextUtils.isEmpty(pub) && !TextUtils.isEmpty(views)) return pub + " · " + views;
        return !TextUtils.isEmpty(pub) ? pub : views;
    }

    /**
     * 最后观看时间的口语化写法：
     * 今天 20:15 / 昨天 09:30 / 12月05日 / 2025-12-05
     */
    static String watchTimeText(long sec) {
        if (sec <= 0) return "";
        long bucket = System.currentTimeMillis() / 60_000L;
        synchronized (TIME_TEXT_LOCK) {
            if (bucket != timeTextMinute) {
                timeTextMinute = bucket;
                WATCH_TEXT_CACHE.clear();
                PUB_TEXT_CACHE.clear();
            }
            String hit = WATCH_TEXT_CACHE.get(sec);
            if (hit != null) return hit;
            String out = watchTimeTextUncached(sec, bucket);
            WATCH_TEXT_CACHE.put(sec, out);
            return out;
        }
    }

    private static String watchTimeTextUncached(long sec, long bucketMin) {
        java.util.Calendar[] pair = CALS.get();
        java.util.Calendar now = pair[0];
        java.util.Calendar t = pair[1];
        now.setTimeInMillis(bucketMin * 60_000L);
        t.setTimeInMillis(sec * 1000L);
        String hm = String.format(java.util.Locale.US, "%02d:%02d",
                t.get(java.util.Calendar.HOUR_OF_DAY), t.get(java.util.Calendar.MINUTE));
        boolean sameYear = now.get(java.util.Calendar.YEAR) == t.get(java.util.Calendar.YEAR);
        if (sameYear
                && now.get(java.util.Calendar.DAY_OF_YEAR) == t.get(java.util.Calendar.DAY_OF_YEAR)) {
            return "今天 " + hm;
        }
        now.add(java.util.Calendar.DAY_OF_YEAR, -1);
        if (sameYear
                && now.get(java.util.Calendar.YEAR) == t.get(java.util.Calendar.YEAR)
                && now.get(java.util.Calendar.DAY_OF_YEAR) == t.get(java.util.Calendar.DAY_OF_YEAR)) {
            return "昨天 " + hm;
        }
        int m = t.get(java.util.Calendar.MONTH) + 1;
        int d = t.get(java.util.Calendar.DAY_OF_MONTH);
        if (sameYear) {
            return String.format(java.util.Locale.US, "%d月%02d日", m, d);
        }
        return String.format(java.util.Locale.US, "%d-%02d-%02d", t.get(java.util.Calendar.YEAR), m, d);
    }

    /**
     * 搜索结果里的发布时间：尽量短，副标题一行放得下。
     * 今天 HH:mm / 昨天 HH:mm / 3天前 / 2个月前 / 2024-05-01
     */
    static String pubTimeText(long sec) {
        if (sec <= 0) return "";
        long bucket = System.currentTimeMillis() / 60_000L;
        synchronized (TIME_TEXT_LOCK) {
            if (bucket != timeTextMinute) {
                timeTextMinute = bucket;
                WATCH_TEXT_CACHE.clear();
                PUB_TEXT_CACHE.clear();
            }
            String hit = PUB_TEXT_CACHE.get(sec);
            if (hit != null) return hit;
            String out = pubTimeTextUncached(sec, bucket);
            PUB_TEXT_CACHE.put(sec, out);
            return out;
        }
    }

    private static String pubTimeTextUncached(long sec, long bucketMin) {
        long days = (bucketMin * 60_000L - sec * 1000L) / 86400000L;
        if (days < 0) days = 0;
        if (days <= 3) {
            java.util.Calendar c = CALS.get()[0];
            c.setTimeInMillis(sec * 1000L);
            String hm = String.format(java.util.Locale.US, "%02d:%02d",
                    c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE));
            if (days == 0) return "今天 " + hm;
            if (days == 1) return "昨天 " + hm;
            return days + "天前";
        }
        java.util.Calendar[] pair = CALS.get();
        java.util.Calendar t = pair[0];
        t.setTimeInMillis(sec * 1000L);
        int m = t.get(java.util.Calendar.MONTH) + 1;
        int d = t.get(java.util.Calendar.DAY_OF_MONTH);
        int y = t.get(java.util.Calendar.YEAR);
        java.util.Calendar now = pair[1];
        now.setTimeInMillis(bucketMin * 60_000L);
        int thisYear = now.get(java.util.Calendar.YEAR);
        if (y == thisYear) {
            return String.format(java.util.Locale.US, "%02d-%02d", m, d);
        }
        return String.format(java.util.Locale.US, "%04d-%02d-%02d", y, m, d);
    }

    // ================= 卡片式（推荐/直播） =================

    static class CardHolder extends RecyclerView.ViewHolder {
        ImageView cover;
        TextView badge, duration, title, sub;

        CardHolder(View v) {
            super(v);
            cover = v.findViewById(R.id.cover);
            badge = v.findViewById(R.id.badge);
            duration = v.findViewById(R.id.duration);
            title = v.findViewById(R.id.title);
            sub = v.findViewById(R.id.sub);
        }

        void bind(CardItem it) {
            loadImage(itemView.getContext(), cover, it.cover);
            bindText(it);
        }

        /** payload 局部刷新：封面 URL 未变时跳过 Glide，只更新文字与角标。 */
        void bindText(CardItem it) {
            title.setText(clean(it.title));
            StringBuilder s = new StringBuilder();
            if (!TextUtils.isEmpty(it.author)) s.append(clean(it.author));
            // 副标题：历史显示最后观看时间；视频卡片同时显示上传时间与播放量；直播卡片保持原样
            String tail = feedTail(it);
            if (it.watchAt > 0 || it.pubAt > 0) it.renderedTail = tail;
            if (!TextUtils.isEmpty(tail)) {
                if (s.length() > 0) s.append(" · ");
                s.append(tail);
            }
            sub.setText(s.toString());

            if (it.isLive()) {
                // 直播间：右上角分区角标，右下观看人数
                badge.setVisibility(View.VISIBLE);
                badge.setText(it.badge);
                duration.setVisibility(TextUtils.isEmpty(it.duration) ? View.GONE : View.VISIBLE);
                duration.setText(it.duration);
            } else {
                // 视频：右下显示时长；右上角显示排行榜名次或番剧/会员角标
                if (it.rank > 0) {
                    badge.setVisibility(View.VISIBLE);
                    badge.setText("No." + it.rank);
                } else if (!TextUtils.isEmpty(it.corner)) {
                    badge.setVisibility(View.VISIBLE);
                    badge.setText(clean(it.corner));
                } else {
                    badge.setVisibility(View.GONE);
                }
                duration.setVisibility(TextUtils.isEmpty(it.badge) ? View.GONE : View.VISIBLE);
                duration.setText(it.badge);
            }
        }
    }

    // ================= 分区入口 =================

    static class ZoneHolder extends RecyclerView.ViewHolder {
        TextView zoneName;

        ZoneHolder(View v) {
            super(v);
            zoneName = v.findViewById(R.id.zone_name);
        }

        void bind(CardItem it) {
            zoneName.setText(clean(it.title));
        }
    }

    // ================= 动态式 =================

    static class DynHolder extends RecyclerView.ViewHolder {
        TextView author, text, title, sub;
        ImageView cover;
        View mediaBox;

        DynHolder(View v) {
            super(v);
            author = v.findViewById(R.id.author);
            text = v.findViewById(R.id.text);
            title = v.findViewById(R.id.title);
            sub = v.findViewById(R.id.sub);
            cover = v.findViewById(R.id.cover);
            mediaBox = v.findViewById(R.id.media_box);
        }

        void bind(CardItem it) {
            bindText(it);
            // 无媒体纯文字动态不显示封面区域，直接跳过 Glide
            if (it.type == CardItem.TYPE_TEXT && TextUtils.isEmpty(it.cover)) {
                mediaBox.setVisibility(View.GONE);
                return;
            }
            mediaBox.setVisibility(View.VISIBLE);
            loadImage(itemView.getContext(), cover, it.cover);
        }

        /** payload 局部刷新：封面 URL 未变时跳过 Glide，只更新作者、正文、标题与副标题。 */
        void bindText(CardItem it) {
            author.setText(clean(it.author));
            if (TextUtils.isEmpty(it.text)) {
                text.setVisibility(View.GONE);
            } else {
                text.setVisibility(View.VISIBLE);
                text.setText(clean(it.text));
            }

            if (it.type == CardItem.TYPE_TEXT && TextUtils.isEmpty(it.cover)) {
                mediaBox.setVisibility(View.GONE);
                return;
            }
            title.setText(clean(it.title));

            StringBuilder s = new StringBuilder();
            String tail = feedTail(it);
            if (it.watchAt > 0 || it.pubAt > 0) it.renderedTail = tail;
            if (it.isLive()) {
                s.append(clean(it.badge)).append(" · ");
                if (!TextUtils.isEmpty(it.duration)) s.append(clean(it.duration));
            } else {
                if (!TextUtils.isEmpty(tail)) s.append(tail);
                else if (!TextUtils.isEmpty(it.badge)) s.append(clean(it.badge));
            }
            sub.setText(s.toString());
        }
    }
}
