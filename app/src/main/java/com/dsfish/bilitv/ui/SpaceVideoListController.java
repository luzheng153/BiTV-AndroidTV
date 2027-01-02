package com.dsfish.bilitv.ui;

import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.player.PlayerActivity;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.Sp;

/**
 * UP 主空间投稿 / 合集视频列表：分页加载、空态意图（登录 / 重试 / 纯提示）、
 * 请求序号防串台与首行焦点落点。菜单选中项通过 Host 读取。
 */
final class SpaceVideoListController {

    interface Host {
        long getMid();

        String getUpName();

        BiliApi.UpCollection getSelectedCollection();

        void onOpenLogin();

        void onRestoreMenuFocus();
    }

    private static final int SPAN = 4;
    /** 空态按确定键的意图：由显示空态的调用方指定，不再根据当前菜单 / 是否登录反推 */
    private static final int EMPTY_NONE = 0;
    private static final int EMPTY_RETRY = 1;
    private static final int EMPTY_LOGIN = 2;

    private final AppCompatActivity activity;
    private final Host host;
    private final RecyclerView recycler;
    private final TextView emptyView;
    private final CardAdapter adapter;

    private int pageNo = 1;
    private boolean loading = false;
    private boolean hasMore = true;
    private boolean firstLoad = true;
    private Async.Job listJob;
    private int emptyMode = EMPTY_NONE;
    /** 仅在进入空间首屏时让列表自动拿焦点；切换菜单时焦点留在菜单上 */
    private boolean focusListWhenLoaded = true;
    /** 列表请求代号：切换菜单 / 重载后旧请求结果直接丢弃 */
    private int listSeq = 0;

    SpaceVideoListController(AppCompatActivity activity, Host host) {
        this.activity = activity;
        this.host = host;
        recycler = activity.findViewById(R.id.recycler);
        emptyView = activity.findViewById(R.id.empty_view);

        adapter = new CardAdapter(activity, false, new CardAdapter.OnItemClick() {
            @Override
            public void onClick(CardItem item) {
                if (item.type == CardItem.TYPE_VIDEO && !TextUtils.isEmpty(item.bvid)) {
                    PlayerActivity.startVideo(activity, item.bvid, item.title, item.mid, 0, 0);
                }
            }
        });
        recycler.setLayoutManager(new GridLayoutManager(activity, SPAN));
        recycler.setAdapter(adapter);
        recycler.setItemAnimator(null);
        recycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView rv, int dx, int dy) {
                if (dy <= 0) return;
                LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
                if (lm == null) return;
                int last = lm.findLastVisibleItemPosition();
                if (last >= adapter.getItemCount() - 5) {
                    loadMore();
                }
            }
        });

        emptyView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switch (emptyMode) {
                    case EMPTY_LOGIN:
                        host.onOpenLogin();
                        break;
                    case EMPTY_RETRY:
                        retryList();
                        break;
                    default:
                        break;
                }
            }
        });
    }

    int getItemCount() {
        return adapter.getItemCount();
    }

    boolean isListLoading() {
        return loading;
    }

    void setFocusListWhenLoaded(boolean value) {
        focusListWhenLoaded = value;
    }

    void loadMore() {
        if (loading || !hasMore) return;
        final BiliApi.UpCollection coll = host.getSelectedCollection();
        final boolean collectionMode = coll != null;
        // 「全部视频投稿」接口对未登录游客返回 HTTP 412；合集和系列接口游客也能看，不拦登录
        if (SpaceRules.loadBlockReason(loading, hasMore, collectionMode,
                collectionMode ? coll.id : 0, Sp.isLogin()) == SpaceRules.LOAD_NEED_LOGIN) {
            firstLoad = false;
            if (adapter.getItemCount() == 0) {
                showEmpty(UiTexts.loginRequired("投稿列表"), EMPTY_LOGIN);
                emptyView.requestFocus();
            }
            return;
        }
        if (collectionMode && coll.id <= 0) return;

        loading = true;
        if (firstLoad) showEmpty(activity.getString(R.string.loading), EMPTY_NONE);

        final int pn = pageNo;
        final int seq = listSeq;
        if (listJob != null) listJob.cancel();
        listJob = Async.go(activity, new Async.Task<BiliApi.Page>() {
            @Override
            public BiliApi.Page run() throws Exception {
                if (collectionMode) {
                    return BiliApi.upCollectionVideos(host.getMid(), coll, pn);
                }
                return BiliApi.upVideos(host.getMid(), pn);
            }
        }, new Async.Callback<BiliApi.Page>() {
            @Override
            public void onSuccess(BiliApi.Page page) {
                if (!isAlive() || seq != listSeq) return;
                loading = false;
                firstLoad = false;
                if (page.items.isEmpty() && adapter.getItemCount() == 0) {
                    // 空结果没有下一页：不能保留 hasMore=true，否则点空态会拿同一页反复请求
                    hasMore = page.hasMore;
                    String empty = collectionMode
                            ? UiTexts.collectionEmptyText(coll.season)
                            : UiTexts.noUpVideos();
                    showEmpty(empty, EMPTY_NONE);
                    return;
                }
                hideEmpty();
                if (collectionMode && !TextUtils.isEmpty(host.getUpName())) {
                    for (CardItem it : page.items) {
                        if (TextUtils.isEmpty(it.author)) it.author = host.getUpName();
                    }
                }
                adapter.addAll(page.items);
                hasMore = page.hasMore;
                pageNo = pn + 1;
                if (focusListWhenLoaded && adapter.getItemCount() == page.items.size()) {
                    focusListWhenLoaded = false;
                    focusFirstItem();
                } else if (!focusListWhenLoaded && adapter.getItemCount() == page.items.size()) {
                    host.onRestoreMenuFocus();
                }
            }

            @Override
            public void onError(Exception e) {
                if (!isAlive() || seq != listSeq) return;
                loading = false;
                firstLoad = false;
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                if (adapter.getItemCount() == 0) {
                    showEmpty(UiTexts.loadFailed(activity, msg), EMPTY_RETRY);
                    focusEmptyIfNeeded();
                } else {
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    void resetList() {
        if (listJob != null) {
            listJob.cancel();
            listJob = null;
        }
        listSeq++;
        loading = false;
        firstLoad = true;
        hasMore = true;
        pageNo = 1;
        adapter.clear();
        recycler.scrollToPosition(0);
    }

    /** 空态页按确定重试：重置分页后从第 1 页重新拉当前菜单 */
    private void retryList() {
        if (loading) return;
        if (host.getSelectedCollection() == null && !Sp.isLogin()) {
            showEmpty(UiTexts.loginRequired("投稿列表"), EMPTY_LOGIN);
            emptyView.requestFocus();
            return;
        }
        resetList();
        focusListWhenLoaded = true;
        hideEmpty();
        loadMore();
    }

    /** 登录 / 退出切换且当前不在合集里：全部投稿重拉或展示登录引导 */
    void reloadAfterLoginChange(boolean loginNow) {
        resetList();
        if (loginNow) {
            focusListWhenLoaded = true;
            hideEmpty();
            loadMore();
        } else {
            firstLoad = false;
            showEmpty(UiTexts.loginRequired("投稿列表"), EMPTY_LOGIN);
            emptyView.requestFocus();
        }
    }

    private void showEmpty(String text, int mode) {
        emptyMode = mode;
        emptyView.setText(text);
        emptyView.setVisibility(View.VISIBLE);
        recycler.setVisibility(View.GONE);
    }

    private void hideEmpty() {
        emptyMode = EMPTY_NONE;
        emptyView.setVisibility(View.GONE);
        recycler.setVisibility(View.VISIBLE);
    }

    /** 失败空态出现后把焦点放到空态上；只从空焦点 / 列表 / 空态本身接管，不抢菜单的焦点 */
    private void focusEmptyIfNeeded() {
        View f = activity.getCurrentFocus();
        if (f == null || f == recycler || f == emptyView
                || recycler.findContainingItemView(f) != null) {
            emptyView.requestFocus();
        }
    }

    private void focusFirstItem() {
        RecyclerView.LayoutManager lm = recycler.getLayoutManager();
        if (lm == null || adapter.getItemCount() == 0) {
            recycler.requestFocus();
            return;
        }
        View v = lm.findViewByPosition(0);
        if (v != null) {
            v.requestFocus();
        } else {
            recycler.scrollToPosition(0);
            recycler.post(new Runnable() {
                @Override
                public void run() {
                    RecyclerView.LayoutManager lm2 = recycler.getLayoutManager();
                    if (lm2 != null) {
                        View v2 = lm2.findViewByPosition(0);
                        if (v2 != null) v2.requestFocus();
                    }
                }
            });
        }
    }

    private boolean isAlive() {
        return !activity.isFinishing() && !activity.isDestroyed();
    }

    void cancelAll() {
        if (listJob != null) listJob.cancel();
        listJob = null;
        listSeq++;
    }
}
