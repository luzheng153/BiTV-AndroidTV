package com.dsfish.bilitv.player;

import android.app.Activity;
import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.model.CardItem;

import java.util.List;

/**
 * 播放页播放列表面板（只显示分 P / 合集 / 番剧剧集，不再显示相关视频）。
 *
 * 职责：分 P / 合集剧集列表、整页翻页、面板显示与标题；相关推荐数据由
 * PlaylistRelatedController 负责（仅供自动连播 / 跳过充电专属 / 预取），自动连播倒计时由 PlaylistAutoNextController 负责。
 * 不直接改播放器状态：切集/换视频通过 Host 回到 PlayerActivity 处理。
 */
final class PlaylistController {

    interface Host {
        boolean isVideoMode();

        boolean isPgcMode();

        String getBvid();

        void playPage(int page);

        void playVideo(String bvid, String title);

        /** 原地重播当前视频/当前 P（seek 回 0 继续播，不重新取流） */
        void replayCurrent();

        boolean isPlaybackEnded();

        void setUpMid(long mid);

        void showHud(String text);

        void hideHudNow();

        boolean isAlive();
    }

    interface OnFirstRelated {
        void onFirstRelated(CardItem item);
    }

    /** 预取目标：下一 P 的 cid，或合集下一集的 bvid（换视频时 cid 由新视频自己决定）。 */
    static final class NextTarget {
        final String bvid;
        final long cid;

        NextTarget(String bvid, long cid) {
            this.bvid = bvid;
            this.cid = cid;
        }
    }

    /** 播放列表分页由 PlaylistPageRows 处理，这里只保留对外入口。 */

    private final Activity activity;
    private final View playerView;
    private final Host host;
    private final PlaylistRelatedController related;
    private final PlaylistAutoNextController autoNext;
    private final PlaylistPages pages = new PlaylistPages();
    private final PlaylistPageRows pageRows;

    private final LinearLayout nextPanel;
    private final LinearLayout nextItems;
    private final TextView nextTitle;
    private final TextView nextPageView;
    private final TextView nextHint;

    PlaylistController(Activity activity, View root, View playerView, Host host) {
        this.activity = activity;
        this.playerView = playerView;
        this.host = host;
        nextPanel = root.findViewById(R.id.next_panel);
        nextItems = root.findViewById(R.id.next_items);
        nextTitle = root.findViewById(R.id.next_title);
        nextPageView = root.findViewById(R.id.next_page);
        nextHint = root.findViewById(R.id.next_hint);
        pageRows = new PlaylistPageRows(activity, nextItems,
                root.findViewById(R.id.next_scroll), nextPageView, pages,
                new PlaylistPageRows.Host() {
                    @Override
                    public void playPage(int page) {
                        PlaylistController.this.host.playPage(page);
                    }

                    @Override
                    public boolean turnPrevPageOnUpAtTop() {
                        return PlaylistController.this.turnPrevPageOnUpAtTop();
                    }

                    @Override
                    public boolean turnNextPageOnDownAtBottom() {
                        return PlaylistController.this.turnNextPageOnDownAtBottom();
                    }
                });
        this.related = new PlaylistRelatedController(activity,
                new PlaylistRelatedController.Host() {
                    @Override
                    public boolean isVideoMode() {
                        return PlaylistController.this.host.isVideoMode();
                    }

                    @Override
                    public String getBvid() {
                        return PlaylistController.this.host.getBvid();
                    }

                    @Override
                    public boolean isAlive() {
                        return PlaylistController.this.host.isAlive();
                    }
                });
        this.autoNext = new PlaylistAutoNextController(new PlaylistAutoNextController.Host() {
            @Override
            public boolean isAlive() {
                return PlaylistController.this.host.isAlive();
            }

            @Override
            public boolean isVideoMode() {
                // 自动连播对普通视频（分P/合集/相关）与番剧剧集都开放
                return PlaylistController.this.host.isVideoMode() || PlaylistController.this.host.isPgcMode();
            }

            @Override
            public boolean hasNextItem() {
                return PlaylistController.this.hasNextItem();
            }

            @Override
            public int listSize() {
                return PlaylistController.this.getPageCount();
            }

            @Override
            public String nextItemTitle() {
                return pages.nextItemTitle();
            }

            @Override
            public void playNextInList() {
                PlaylistController.this.playNextInList();
            }

            @Override
            public void playFirstInList() {
                PlaylistController.this.playFirstInList();
            }

            @Override
            public void replayCurrent() {
                PlaylistController.this.host.replayCurrent();
            }

            @Override
            public boolean canPlayRelated() {
                return PlaylistController.this.host.isVideoMode();
            }

            @Override
            public void playVideo(String bvid, String title) {
                PlaylistController.this.host.playVideo(bvid, title);
            }

            @Override
            public boolean isPlaybackEnded() {
                return PlaylistController.this.host.isPlaybackEnded();
            }

            @Override
            public void fetchFirstRelated(PlaylistAutoNextController.RelatedTargetCallback cb) {
                related.requestFirstRelated(new PlaylistRelatedController.OnFirstRelated() {
                    @Override
                    public void onFirstRelated(CardItem item) {
                        if (cb == null) return;
                        cb.onTarget(item == null ? null : item.bvid,
                                item == null ? null : item.title);
                    }
                });
            }

            @Override
            public void showAutoNextTitle(String title) {
                if (nextTitle != null && title != null) nextTitle.setText(title);
                // 播放结束后不再自动弹出播放列表面板：倒计时提示改用顶部 HUD 显示
                if (title != null) PlaylistController.this.host.showHud(title);
            }

            @Override
            public void hideAutoNextHud() {
                PlaylistController.this.host.hideHudNow();
            }
        });
    }

    boolean isPanelVisible() {
        return nextPanel != null && nextPanel.getVisibility() == View.VISIBLE;
    }

    int getPanelLeft() {
        return nextPanel == null ? 0 : nextPanel.getLeft();
    }

    boolean isRelatedTag(Object tag) {
        // 播放列表面板已移除相关视频模块，面板内不再有相关视频行
        return false;
    }

    int getCurPage() {
        return pages.curPage();
    }

    int getPageCount() {
        return pages.size();
    }

    boolean isPagesSeason() {
        return pages.isSeason();
    }

    void setCurPage(int page) {
        pages.setCurPage(page);
    }

    /** 全量滚动列表使用分页展示：当前页从 1 开始。 */
    int getListPage() {
        return pageRows.getListPage();
    }

    /** 当前播放内容的完整标题：合集时带上「第 N 集 分集名」。 */
    String fullTitle(String title) {
        return pages.fullTitle(title);
    }

    /** 播放列表面板：普通视频仅展示分 P / 合集列表；番剧 / 影视为全季剧集列表。 */
    void show(String titleText) {
        if (nextPanel == null) return;
        boolean isPgc = host.isPgcMode();
        if (!host.isVideoMode() && !isPgc) {
            if ("播放列表".equals(titleText)) host.showHud("直播没有播放列表");
            return;
        }
        if (!isPgc && pages.size() <= 1) {
            // 单 P / 合集还没加载完：没有可分集列表，不再用相关视频填充面板
            host.showHud(pages.isEmpty() ? "播放列表加载中，请稍后再试" : "该视频没有播放列表");
            return;
        }
        // 用户手动打开面板时取消正在进行的自动连播倒计时，避免选到一半自动跳走
        stopAutoNext();
        if (pages.size() > 1) {
            if (isPgc) {
                titleText = "选集 · 第 " + pages.curPage() + " / " + pages.size() + " 集";
            } else {
                String unit = pages.isSeason()
                        ? " 集（当前 第" + pages.curPage() + "集）"
                        : " P（当前 P" + pages.curPage() + "）";
                titleText = "播放列表 · 共 " + pages.size() + unit;
            }
        } else {
            titleText = pages.isEmpty() ? "剧集列表加载中…" : "播放列表 · 单集剧集";
        }
        nextTitle.setText(titleText);
        if (nextPageView != null) {
            nextPageView.setVisibility(pages.size() > 1 ? View.VISIBLE : View.GONE);
        }
        if (nextHint != null) {
            nextHint.setText(pages.size() > 1
                    ? "上下键选集 · 左右键翻页 · 菜单键关闭"
                    : "菜单键关闭");
        }
        // 打开时定位到当前集所在页；用户手动翻过页则记住上次翻到的页
        pageRows.prepareForShow();
        fillNextRows();
        // 播放页 / 直播页不加任何过渡动画：面板直接显示（保持原效果）
        nextPanel.setVisibility(View.VISIBLE);
        // 焦点默认落在当前 P 上，方便就近选下一集
        View focus = null;
        for (int i = 0; i < nextItems.getChildCount(); i++) {
            View v = nextItems.getChildAt(i);
            if (v.getTag() != null && Boolean.TRUE.equals(v.getTag())) {
                focus = v;
                break;
            }
        }
        if (focus == null) focus = firstFocusableInNextItems();
        if (focus != null) focus.requestFocus();
    }

    void hide() {
        if (nextPanel == null) return;
        stopAutoNext();
        nextPanel.setVisibility(View.GONE);
        if (playerView != null) playerView.requestFocus();
    }

    /** 还有没有下一 P（单 P / 最后一个 P 都没有下一条）。 */
    boolean hasNextItem() {
        return pages.hasNextItem();
    }

    /**
     * 当前视频的下一 P / 合集下一集。与 playNextInList 的跳转规则保持一致：
     * 同一视频的分P带 cid；合集下一集走 playVideo(bvid)，cid 置 0。
     */
    NextTarget nextPageTarget() {
        BiliApi.Pg g = pages.nextPage();
        if (g == null) return null;
        if (!TextUtils.isEmpty(g.bvid)) {
            return new NextTarget(g.bvid, 0);
        }
        if (TextUtils.isEmpty(pages.bvid())) return null;
        return new NextTarget(pages.bvid(), g.cid);
    }

    /** 单 P / 最后一 P 播完后，下一条是相关推荐第一条；这里提前触发相关推荐加载并回调第一条。 */
    void requestFirstRelated(final OnFirstRelated cb) {
        if (cb == null) return;
        related.requestFirstRelated(new PlaylistRelatedController.OnFirstRelated() {
            @Override
            public void onFirstRelated(CardItem item) {
                cb.onFirstRelated(item);
            }
        });
    }

    /** 同 requestFirstRelated，但跳过 exclude 里的 bvid（充电专属自动跳过期用）。 */
    void requestFirstRelatedExcluding(final OnFirstRelated cb, final java.util.Set<String> exclude) {
        if (cb == null) return;
        related.requestFirstRelatedExcluding(new PlaylistRelatedController.OnFirstRelated() {
            @Override
            public void onFirstRelated(CardItem item) {
                cb.onFirstRelated(item);
            }
        }, exclude);
    }

    /** 播完后的自动连播策略（不再自动弹出播放列表面板）。 */
    void onPlaybackEnded() {
        autoNext.onPlaybackEnded();
    }

    void stopAutoNext() {
        autoNext.stop();
    }

    /** 播完（或用户没操作）时切下一条：只按 P 顺序走。 */
    private void playNextInList() {
        if (pages.hasNextItem()) {
            host.playPage(pages.curPage() + 1);
            return;
        }
        stopAutoNext();
        if (nextTitle != null) nextTitle.setText("没有下一条了");
    }

    /** 列表循环回到第 1 集；如果当前已经记在第 1 集则原地重播兜底。 */
    private void playFirstInList() {
        if (pages.isEmpty()) return;
        if (pages.curPage() == 1) {
            host.replayCurrent();
            return;
        }
        host.playPage(1);
    }

    private void fillNextRows() {
        fillNextRows(-1);
    }

    private void fillNextRows(int focusRowIndex) {
        nextItems.removeAllViews();
        // 只显示分 P / 合集 / 番剧剧集列表；相关视频已从播放列表面板移除
        if (pages.size() > 1) {
            pageRows.fillRows(focusRowIndex);
            return;
        }
        if (nextPageView != null) nextPageView.setVisibility(View.GONE);
        if (nextItems != null) {
            String noteText;
            if (host.isVideoMode()) {
                noteText = "没有播放列表";
            } else {
                noteText = pages.isEmpty() ? "剧集列表正在加载，请稍后再按方向键查看" : "当前正在播放本季唯一剧集";
            }
            TextView note = new TextView(activity);
            note.setText(noteText);
            note.setTextSize(14);
            note.setTextColor(0xFFFF9EC4);
            note.setPadding(dp(12), dp(14), dp(12), dp(12));
            note.setFocusable(false);
            nextItems.addView(note);
        }
    }

    private int dp(float v) {
        return Math.round(v * activity.getResources().getDisplayMetrics().density);
    }

    private View firstFocusableInNextItems() {
        if (nextItems == null) return null;
        for (int i = 0; i < nextItems.getChildCount(); i++) {
            View v = nextItems.getChildAt(i);
            if (v.isFocusable()) return v;
        }
        return null;
    }

    /** 播放列表左右翻页：翻到新页后固定聚焦该页第 0 行（同步与 post 一致，避免当前集异步抢焦点）。 */
    void turnListPage(boolean next) {
        if (!pageRows.turnPage(next)) return;
        fillNextRows(0);
        if (nextItems.getChildCount() > 0) nextItems.getChildAt(0).requestFocus();
    }

    /**
     * 面板打开、焦点落在非第 1 页的第 0 行剧集时，按上键翻到上一页并聚焦上一页末行
     * （如第 2 页「第15集」按上 → 第 1 页「第14集」）。返回 true 表示已翻页消费。
     */
    boolean turnPrevPageOnUpAtTop() {
        if (!isPanelVisible() || pageRows.getListPage() <= 0 || nextItems == null) return false;
        View f = activity.getCurrentFocus();
        if (f == null || isRelatedTag(f.getTag()) || nextItems.indexOfChild(f) != 0) return false;
        if (!pageRows.turnPage(false)) return false;
        int lastIdx = PlaylistPages.lastRowIndexInListPage(
                pageRows.getListPage(), pages.size(), PlaylistPages.PAGE_SIZE);
        fillNextRows(lastIdx);
        View target = nextItems.getChildAt(lastIdx);
        if (target != null) target.requestFocus();
        return true;
    }

    /**
     * 面板打开、焦点落在非末页最后一行剧集时，按下键翻到下一页并聚焦下一页首行
     * （如第 1 页「第14集」按上翻回后，按下 → 第 2 页「第15集」）。返回 true 表示已翻页消费。
     * 最后一页末行不拦截，下键由末行自锁留在面板内（面板已无相关视频）。
     */
    boolean turnNextPageOnDownAtBottom() {
        if (!isPanelVisible() || nextItems == null) return false;
        View f = activity.getCurrentFocus();
        if (f == null || isRelatedTag(f.getTag())) return false;
        int lastIdx = PlaylistPages.lastRowIndexInListPage(
                pageRows.getListPage(), pages.size(), PlaylistPages.PAGE_SIZE);
        if (nextItems.indexOfChild(f) != lastIdx) return false;
        if (!pageRows.turnPage(true)) return false;
        fillNextRows(0);
        View target = nextItems.getChildAt(0);
        if (target != null) target.requestFocus();
        return true;
    }

    /** 取流成功后刷新分 P / 合集列表。 */
    void onPagesLoaded(String bvid, long oid, List<BiliApi.Pg> loadedPages) {
        if (!pages.setLoaded(bvid, oid, loadedPages)) return;
        pageRows.onPagesLoaded();
    }

    /** 番剧 / 影视：刷新整季剧集列表并同步当前集位置（同季换集保留列表与翻页状态）。 */
    void onPgcPagesLoaded(long currentEpId, List<BiliApi.Pg> loadedPages) {
        if (!pages.setPgcLoaded(currentEpId, loadedPages)) return;
        pageRows.onPagesLoaded();
    }

    /** 换了一个视频：清空旧分 P 与相关推荐，取消自动连播。 */
    void resetForVideo() {
        pages.clear();
        pageRows.resetForVideo();
        related.resetForVideo();
        stopAutoNext();
    }

    /** 取当前页的分 P 列表，供 Activity 切 P 使用。 */
    BiliApi.Pg findPage(int page) {
        return pages.findPage(page);
    }

    boolean isPagesEmpty() {
        return pages.isEmpty();
    }

    void destroy() {
        related.destroy();
        autoNext.destroy();
    }
}