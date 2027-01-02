package com.dsfish.bilitv.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.api.Http;
import com.dsfish.bilitv.util.Anim;
import com.dsfish.bilitv.util.Sp;

/**
 * UP 主个人空间：只负责生命周期、页面跳转与三个子控制器之间的薄协调。
 * - 头部名片 / 关注 / 直播角标：{@link SpaceHeaderController}
 * - 顶部横向菜单与合集元数据：{@link SpaceCollectionMenuController}
 * - 投稿 / 合集分页列表与空态：{@link SpaceVideoListController}
 */
public class SpaceActivity extends AppCompatActivity {

    public static final String EXTRA_MID = "mid";
    public static final String EXTRA_NAME = "name";

    private long mid;
    private String upName;
    private boolean lastLoginState;
    private RecyclerView recycler;

    private SpaceHeaderController headerController;
    private SpaceCollectionMenuController menuController;
    private SpaceVideoListController videoListController;

    public static void start(Context c, long mid, String name) {
        if (mid <= 0) {
            Toast.makeText(c, "无法获取 UP 主信息", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(c, SpaceActivity.class);
        i.putExtra(EXTRA_MID, mid);
        i.putExtra(EXTRA_NAME, name);
        c.startActivity(i);
        Anim.open(c, Anim.PAGE_IN);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_space);

        Http.ensureBuvid();
        lastLoginState = Sp.isLogin();
        mid = getIntent().getLongExtra(EXTRA_MID, 0);
        upName = getIntent().getStringExtra(EXTRA_NAME);
        recycler = findViewById(R.id.recycler);

        videoListController = new SpaceVideoListController(this,
                new SpaceVideoListController.Host() {
                    @Override
                    public long getMid() {
                        return mid;
                    }

                    @Override
                    public String getUpName() {
                        return upName;
                    }

                    @Override
                    public BiliApi.UpCollection getSelectedCollection() {
                        return menuController.getSelectedCollection();
                    }

                    @Override
                    public void onOpenLogin() {
                        openLogin();
                    }

                    @Override
                    public void onRestoreMenuFocus() {
                        menuController.restoreMenuFocusIfLost();
                    }
                });

        menuController = new SpaceCollectionMenuController(this,
                new SpaceCollectionMenuController.Host() {
                    @Override
                    public long getMid() {
                        return mid;
                    }

                    @Override
                    public int getListItemCount() {
                        return videoListController.getItemCount();
                    }

                    @Override
                    public boolean isListLoading() {
                        return videoListController.isListLoading();
                    }

                    @Override
                    public void resetList() {
                        videoListController.resetList();
                    }

                    @Override
                    public void loadMoreList() {
                        videoListController.loadMore();
                    }

                    @Override
                    public void setFocusListWhenLoaded(boolean value) {
                        videoListController.setFocusListWhenLoaded(value);
                    }
                });

        headerController = new SpaceHeaderController(this, new SpaceHeaderController.Host() {
            @Override
            public long getMid() {
                return mid;
            }

            @Override
            public void onOpenLogin() {
                openLogin();
            }

            @Override
            public void onUpNameResolved(String resolvedName) {
                upName = resolvedName;
            }
        });
        headerController.setInitialName(upName);

        headerController.loadUpInfo();
        headerController.loadLiveStatus();
        videoListController.loadMore();
        // 合集 / 系列列表独立加载，不阻塞「全部视频投稿」首屏
        menuController.loadCollections();
    }

    private void openLogin() {
        startActivity(new Intent(SpaceActivity.this, LoginActivity.class));
        Anim.open(SpaceActivity.this, Anim.PAGE_IN);
    }

    @Override
    protected void onResume() {
        super.onResume();
        menuController.onResumeCheck();
        boolean loginNow = Sp.isLogin();
        if (loginNow == lastLoginState) return;
        lastLoginState = loginNow;
        headerController.onAccountChanged();
        // 合集 / 系列不依赖登录；正在看合集时保持当前菜单与列表
        if (menuController.getSelectedCollection() != null) return;
        videoListController.reloadAfterLoginChange(loginNow);
    }

    /** v2.7：鼠标滚轮滚 UP 主视频网格 */
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (TouchSupport.handleWheel(this, ev, recycler)) return true;
        return super.dispatchGenericMotionEvent(ev);
    }

    @Override
    protected void onDestroy() {
        headerController.cancelAll();
        videoListController.cancelAll();
        menuController.cancel();
        super.onDestroy();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            Anim.backOut(this);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
