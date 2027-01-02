package com.dsfish.bilitv.ui;

import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.util.Async;

import java.util.ArrayList;
import java.util.List;

/**
 * UP 主空间横向菜单（全部视频投稿 + 各合集 / 系列）与合集列表加载。
 * 菜单只管理标签、选中态与焦点，列表重拉通过 Host 转交列表控制器。
 */
final class SpaceCollectionMenuController {

    interface Host {
        long getMid();

        int getListItemCount();

        boolean isListLoading();

        void resetList();

        void loadMoreList();

        void setFocusListWhenLoaded(boolean value);
    }

    private final AppCompatActivity activity;
    private final Host host;
    private final HorizontalScrollView subMenuScroll;
    private final LinearLayout subMenuContainer;
    private final TextView tabVideos;

    /** selectedCollection == null 表示「全部视频投稿」，否则是对应合集 / 系列 */
    private final List<BiliApi.UpCollection> collections = new ArrayList<>();
    private final List<TextView> collectionTabs = new ArrayList<>();
    private BiliApi.UpCollection selectedCollection;
    private boolean collectionsLoaded = false;
    private boolean collectionsLoading = false;
    private Async.Job collectionsJob;

    SpaceCollectionMenuController(AppCompatActivity activity, Host host) {
        this.activity = activity;
        this.host = host;
        subMenuScroll = activity.findViewById(R.id.submenu_scroll);
        subMenuContainer = activity.findViewById(R.id.submenu_container);
        tabVideos = activity.findViewById(R.id.tab_videos);
        // ScrollView / HorizontalScrollView 构造时会强制 setFocusable(true)，覆盖 XML 的 focusable=false。
        // 不在这里关掉的话，顶部菜单按右键时焦点会落到横向滚动容器自身（无可见焦点框）导致焦点消失。
        subMenuScroll.setFocusable(false);
        subMenuScroll.setFocusableInTouchMode(false);
        bindVideosTab();
        updateMenuStyles();
    }

    BiliApi.UpCollection getSelectedCollection() {
        return selectedCollection;
    }

    void onResumeCheck() {
        if (!collectionsLoaded && !collectionsLoading) loadCollections();
    }

    private void bindVideosTab() {
        tabVideos.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectVideos();
            }
        });
        tabVideos.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                FocusEffect.scale(v, hasFocus);
                if (hasFocus) revealMenuItem(v);
            }
        });
        bindMenuKeyNavigation(tabVideos);
    }

    /**
     * 顶部菜单行内左右键手动移动焦点：合集标签数量多时容器很宽，
     * Android 6 FocusFinder 计算距离会 int 溢出，父级 HorizontalScrollView 会把右键当成滚动整页，
     * 焦点停在已滚出屏幕的标签上导致「焦点消失」。这里直接按标签顺序移动焦点。
     */
    private void bindMenuKeyNavigation(final View item) {
        item.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (keyCode != KeyEvent.KEYCODE_DPAD_LEFT
                        && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) {
                    return false;
                }
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    moveMenuFocus(v, keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                }
                return true;
            }
        });
    }

    private void moveMenuFocus(View current, int delta) {
        int index;
        if (current == tabVideos) {
            index = 0;
        } else {
            int i = collectionTabs.indexOf(current);
            if (i < 0) return;
            index = i + 1;
        }
        int target = SpaceRules.nextMenuTargetIndex(index, collectionTabs.size(), delta);
        if (target < 0) return;
        View next = target == 0 ? tabVideos : collectionTabs.get(target - 1);
        if (next != null) next.requestFocus();
    }

    private void selectVideos() {
        if (selectedCollection == null) {
            if (host.getListItemCount() == 0 && !host.isListLoading()) host.loadMoreList();
            return;
        }
        selectedCollection = null;
        updateMenuStyles();
        host.setFocusListWhenLoaded(false);
        host.resetList();
        host.loadMoreList();
    }

    private void selectCollection(BiliApi.UpCollection target, boolean reload) {
        if (target == null) return;
        boolean changed = selectedCollection == null
                || !selectedCollection.key().equals(target.key());
        selectedCollection = target;
        updateMenuStyles();
        if (!reload) return;
        // 同一菜单项且已有内容时不重复清空；空态 / 失败后再点则重试
        if (!SpaceRules.shouldReloadCollection(changed, host.getListItemCount())) return;
        host.setFocusListWhenLoaded(false);
        host.resetList();
        host.loadMoreList();
    }

    void loadCollections() {
        if (collectionsLoading) return;
        if (collectionsJob != null) collectionsJob.cancel();
        collectionsLoading = true;
        collectionsLoaded = false;
        collections.clear();
        clearCollectionTabs();

        collectionsJob = Async.go(activity, new Async.Task<List<BiliApi.UpCollection>>() {
            @Override
            public List<BiliApi.UpCollection> run() throws Exception {
                return BiliApi.upCollections(host.getMid());
            }
        }, new Async.Callback<List<BiliApi.UpCollection>>() {
            @Override
            public void onSuccess(List<BiliApi.UpCollection> list) {
                collectionsLoading = false;
                collectionsJob = null;
                if (!isAlive()) return;
                collectionsLoaded = true;
                collections.clear();
                if (list != null) collections.addAll(list);
                buildCollectionMenu();
                if (selectedCollection != null
                        && !SpaceRules.containsCollection(collections, selectedCollection)) {
                    selectedCollection = null;
                    updateMenuStyles();
                    host.resetList();
                    host.loadMoreList();
                }
            }

            @Override
            public void onError(Exception e) {
                collectionsLoading = false;
                collectionsJob = null;
                if (!isAlive()) return;
                // 合集 / 系列加载失败时保留「全部视频投稿」正常可用，不打断当前列表
                collectionsLoaded = false;
            }
        });
    }

    private void clearCollectionTabs() {
        collectionTabs.clear();
        for (int i = subMenuContainer.getChildCount() - 1; i >= 0; i--) {
            if (subMenuContainer.getChildAt(i) != tabVideos) {
                subMenuContainer.removeViewAt(i);
            }
        }
    }

    private void buildCollectionMenu() {
        clearCollectionTabs();
        for (int i = 0; i < collections.size(); i++) {
            final BiliApi.UpCollection c = collections.get(i);
            TextView tv = new TextView(activity);
            tv.setText(c.menuLabel());
            tv.setTextSize(18);
            tv.setTextColor(tabVideos.getCurrentTextColor());
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setMaxWidth(dp(320));
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(14), dp(4), dp(14), dp(4));
            tv.setBackgroundResource(R.drawable.bg_tab);
            tv.setFocusable(true);
            tv.setFocusableInTouchMode(false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            tv.setLayoutParams(lp);
            tv.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    FocusEffect.scale(v, hasFocus);
                    if (hasFocus) revealMenuItem(v);
                }
            });
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (collectionsLoading) return;
                    selectCollection(c, true);
                }
            });
            bindMenuKeyNavigation(tv);
            subMenuContainer.addView(tv);
            collectionTabs.add(tv);
        }
        updateMenuStyles();
    }

    private void revealMenuItem(final View item) {
        if (subMenuScroll == null || item == null) return;
        subMenuScroll.post(new Runnable() {
            @Override
            public void run() {
                if (!isAlive()) return;
                int margin = dp(48);
                int left = item.getLeft() - margin;
                int right = item.getRight() + margin;
                int viewLeft = subMenuScroll.getScrollX();
                int viewRight = viewLeft + subMenuScroll.getWidth();
                if (left < viewLeft) {
                    subMenuScroll.smoothScrollTo(Math.max(0, left), 0);
                } else if (right > viewRight) {
                    subMenuScroll.smoothScrollTo(Math.max(0, right - subMenuScroll.getWidth()), 0);
                }
            }
        });
    }

    private void updateMenuStyles() {
        boolean videos = selectedCollection == null;
        tabVideos.setSelected(videos);
        tabVideos.setAlpha(videos ? 1.0f : 0.55f);
        for (int i = 0; i < collectionTabs.size() && i < collections.size(); i++) {
            boolean active = selectedCollection != null
                    && collections.get(i).key().equals(selectedCollection.key());
            TextView tv = collectionTabs.get(i);
            tv.setSelected(active);
            tv.setAlpha(active ? 1.0f : 0.55f);
        }
    }

    private int selectedCollectionIndex() {
        if (selectedCollection == null) return -1;
        for (int i = 0; i < collections.size(); i++) {
            if (collections.get(i).key().equals(selectedCollection.key())) return i;
        }
        return -1;
    }

    void restoreMenuFocusIfLost() {
        View focused = activity.getCurrentFocus();
        if (focused != null && focused.getVisibility() == View.VISIBLE) return;
        int idx = selectedCollectionIndex();
        if (idx >= 0 && idx < collectionTabs.size()) {
            collectionTabs.get(idx).requestFocus();
        } else {
            tabVideos.requestFocus();
        }
    }

    private int dp(int value) {
        return Math.round(activity.getResources().getDisplayMetrics().density * value);
    }

    private boolean isAlive() {
        return !activity.isFinishing() && !activity.isDestroyed();
    }

    void cancel() {
        if (collectionsJob != null) collectionsJob.cancel();
        collectionsJob = null;
    }
}
