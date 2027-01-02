package com.dsfish.bilitv.ui;

import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.player.PlayerActivity;
import com.dsfish.bilitv.util.Anim;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.Sp;

/**
 * UP 主空间头部：头像 / 昵称 / 签名 / 粉丝数名片、关注按钮（乐观切换 + 失败回滚）、
 * 直播入口角标与返回按钮。业务请求与状态归属清晰，页面只负责转发生命周期。
 */
final class SpaceHeaderController {

    interface Host {
        long getMid();

        void onOpenLogin();

        void onUpNameResolved(String upName);
    }

    /** UP 主头像：圆形裁切（与视频详情页头像同款参数） */
    private static final RequestOptions SPACE_AVATAR_OPT = new RequestOptions()
            .override(160, 160)
            .circleCrop()
            .format(DecodeFormat.PREFER_RGB_565)
            .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
            .placeholder(R.drawable.bg_face)
            .error(R.drawable.bg_face);

    private final AppCompatActivity activity;
    private final Host host;
    private final ImageView face;
    private final View faceBox;
    private final TextView liveBadge;
    private final TextView nameText;
    private final TextView signText;
    private final TextView statText;
    private final TextView btnFollow;

    private Async.Job upInfoJob;
    private Async.Job liveStatusJob;
    private Async.Job followJob;
    /** 当前登录账号是否已关注该 UP 主（用于乐观切换与失败回滚） */
    private boolean following = false;
    /** 名片接口返回前按钮保持不可见，避免把已关注的 UP 主先误显示成「关注」 */
    private boolean followStateKnown = false;
    /** 关注 / 取关请求进行中，防止连续点击把两次相反操作并发出去 */
    private boolean followBusy = false;

    SpaceHeaderController(AppCompatActivity activity, Host host) {
        this.activity = activity;
        this.host = host;
        face = activity.findViewById(R.id.face);
        faceBox = activity.findViewById(R.id.face_box);
        liveBadge = activity.findViewById(R.id.live_badge);
        nameText = activity.findViewById(R.id.name);
        signText = activity.findViewById(R.id.sign);
        statText = activity.findViewById(R.id.stat);
        btnFollow = activity.findViewById(R.id.btn_follow);
        TextView btnBack = activity.findViewById(R.id.btn_back);

        // 文案统一使用「直播中」（原此处写死「正在直播」，与角标和卡片 badge 不一致）
        liveBadge.setText(UiTexts.LIVE_BADGE_TEXT);

        btnFollow.setOnFocusChangeListener(FocusEffect.INSTANCE);
        btnFollow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onFollowClicked();
            }
        });
        btnBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Anim.backOut(activity);
            }
        });
        btnBack.setOnFocusChangeListener(FocusEffect.INSTANCE);
    }

    void setInitialName(String upName) {
        if (!TextUtils.isEmpty(upName)) nameText.setText(upName);
    }

    void loadUpInfo() {
        if (upInfoJob != null) upInfoJob.cancel();
        // 刷新 / 切换账号后，在新状态返回前不让旧按钮承接点击
        followStateKnown = false;
        btnFollow.setVisibility(View.INVISIBLE);
        upInfoJob = Async.go(activity, new Async.Task<BiliApi.Up>() {
            @Override
            public BiliApi.Up run() throws Exception {
                return BiliApi.upInfo(host.getMid());
            }
        }, new Async.Callback<BiliApi.Up>() {
            @Override
            public void onSuccess(BiliApi.Up up) {
                if (!isAlive()) return;
                if (!TextUtils.isEmpty(up.name)) {
                    nameText.setText(up.name);
                    host.onUpNameResolved(up.name);
                }
                if (!TextUtils.isEmpty(up.sign)) {
                    signText.setText(up.sign);
                    signText.setVisibility(View.VISIBLE);
                } else {
                    signText.setVisibility(View.GONE);
                }
                statText.setText(SpaceRules.statSummary(up.fans, up.archiveCount));
                if (!TextUtils.isEmpty(up.face)) {
                    Glide.with(activity).load(up.face).apply(SPACE_AVATAR_OPT).into(face);
                }
                if (isSelf(host.getMid())) {
                    btnFollow.setVisibility(View.GONE);
                } else {
                    setFollowingUi(up.following);
                    followStateKnown = true;
                    btnFollow.setVisibility(View.VISIBLE);
                }
            }

            @Override
            public void onError(Exception e) {
                // 头部信息失败不影响视频列表；按钮回到未关注兜底，避免永远不可见
                if (!isSelf(host.getMid())) {
                    setFollowingUi(false);
                    followStateKnown = true;
                    btnFollow.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    /** 查这个 UP 主是否在直播：在播就把头像下方的粉色「直播中」角标亮起来并开放点击 */
    void loadLiveStatus() {
        if (liveStatusJob != null) liveStatusJob.cancel();
        liveStatusJob = Async.go(activity, new Async.Task<BiliApi.UpLive>() {
            @Override
            public BiliApi.UpLive run() throws Exception {
                return BiliApi.upLiveStatus(host.getMid());
            }
        }, new Async.Callback<BiliApi.UpLive>() {
            @Override
            public void onSuccess(BiliApi.UpLive live) {
                if (!isAlive()) return;
                if (live == null || !live.living || live.roomId <= 0) return;
                final long roomId = live.roomId;
                final String title = TextUtils.isEmpty(live.title) ? "直播间" : live.title;
                liveBadge.setText(UiTexts.LIVE_BADGE_TEXT);
                liveBadge.setVisibility(View.VISIBLE);
                faceBox.setFocusable(true);
                faceBox.setFocusableInTouchMode(false);
                faceBox.setContentDescription(UiTexts.liveEntryContentDescription());
                faceBox.setOnFocusChangeListener(FocusEffect.INSTANCE);
                faceBox.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        PlayerActivity.startLive(activity, roomId, title, host.getMid());
                    }
                });
            }

            @Override
            public void onError(Exception e) {
                // 查不到直播状态就当没在播，不影响页面
            }
        });
    }

    /** 登录 / 退出切换后：关注关系随账号变化，重新拉一次名片与按钮状态 */
    void onAccountChanged() {
        if (followJob != null) {
            followJob.cancel();
            followJob = null;
        }
        followBusy = false;
        loadUpInfo();
    }

    private void setFollowingUi(boolean followed) {
        following = followed;
        btnFollow.setText(UiTexts.followButtonText(followed));
        btnFollow.setBackgroundResource(followed
                ? R.drawable.bg_followed : R.drawable.bg_follow);
        btnFollow.setContentDescription(UiTexts.followContentDescription(followed));
    }

    private void onFollowClicked() {
        if (followBusy || !followStateKnown) return;
        if (!Sp.isLogin()) {
            host.onOpenLogin();
            return;
        }

        final long mid = host.getMid();
        final boolean previous = following;
        final boolean target = !previous;
        // 先立即切换按钮，再在后台提交；失败时回滚并提示
        setFollowingUi(target);
        followBusy = true;

        if (followJob != null) followJob.cancel();
        followJob = Async.go(activity, new Async.Task<Void>() {
            @Override
            public Void run() throws Exception {
                BiliApi.modifyFollow(mid, target);
                return null;
            }
        }, new Async.Callback<Void>() {
            @Override
            public void onSuccess(Void ignored) {
                followBusy = false;
                followJob = null;
                Toast.makeText(activity,
                        UiTexts.followToastText(target), Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(Exception e) {
                followBusy = false;
                followJob = null;
                setFollowingUi(previous);
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private boolean isSelf(long targetMid) {
        return SpaceRules.isSelf(targetMid, Sp.get("uid", ""));
    }

    private boolean isAlive() {
        return !activity.isFinishing() && !activity.isDestroyed();
    }

    void cancelAll() {
        if (upInfoJob != null) upInfoJob.cancel();
        if (liveStatusJob != null) liveStatusJob.cancel();
        if (followJob != null) followJob.cancel();
        upInfoJob = null;
        liveStatusJob = null;
        followJob = null;
    }
}
