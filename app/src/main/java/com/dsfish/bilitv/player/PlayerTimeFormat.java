package com.dsfish.bilitv.player;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 播放页时间文案格式。 */
final class PlayerTimeFormat {

    /** 秒 → 有小时显示 xx:yy:zz，小时为 0 时只显示 yy:zz。 */
    static String fmtMinSec(long sec) {
        if (sec < 0) sec = 0;
        if (sec >= 3600) {
            return String.format(Locale.US, "%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60);
        }
        return String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60);
    }

    /** 视频上传时间（unix 秒）→ yyyy-MM-dd；无效值返回空串。 */
    static String fmtUploadDate(long pubdateSec) {
        if (pubdateSec <= 0) return "";
        return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
                .format(new Date(pubdateSec * 1000L));
    }

    private PlayerTimeFormat() {
    }
}