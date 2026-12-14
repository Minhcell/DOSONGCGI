package io.github.minhcell.dosong;

import android.content.Context;
import android.os.Build;
import android.telephony.PhoneStateListener;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyDisplayInfo;
import android.telephony.TelephonyManager;

import java.util.List;

/**
 * Xác định đang đo mạng gì (giống G-NetTrack): 2G / 3G / 3G H+ / 4G / 4G+ / 5G NSA / 5G SA.
 * Dùng TelephonyDisplayInfo (Android 11+) để biết 5G NSA và 4G+ (gộp sóng mang).
 */
public class NetType {
    /** Giá trị override từ hệ thống: 0 none, 1 LTE_CA, 2 LTE_ADV_PRO, 3 NR_NSA, 4/5 NR mmWave/Advanced. */
    public static volatile int override = 0;
    public static volatile int dataType = TelephonyManager.NETWORK_TYPE_UNKNOWN;

    private static Object cb;          // TelephonyCallback (API 31+)
    private static PhoneStateListener psl; // API 30

    /** Thế hệ mạng ngắn gọn: 2G, 3G, 4G, 5G. */
    public static String gen(String tech) {
        if (tech == null) return "";
        switch (tech) {
            case "GSM": return "2G";
            case "WCDMA": return "3G";
            case "LTE": return "4G";
            case "NR": return "5G";
        }
        return "";
    }

    /** Nhãn đầy đủ cho cell đang phục vụ, có xét 5G NSA / 4G+ / H+. */
    public static String label(CellSnap serving, List<CellSnap> all) { return label(serving, all, true); }

    /** applyOverride: chỉ SIM đang dùng dữ liệu mới áp nhãn 5G NSA / 4G+ / H+ do hệ thống báo. */
    public static String label(CellSnap serving, List<CellSnap> all, boolean applyOverride) {
        if (serving == null) return "Không có sóng";
        if (!applyOverride) return labelOf(serving.tech);
        switch (serving.tech) {
            case "NR":
                return "5G SA (NR)";
            case "LTE": {
                boolean nrNearby = false;
                if (all != null) for (CellSnap c : all) if ("NR".equals(c.tech)) { nrNearby = true; break; }
                if (override == 3 || override == 4 || override == 5 || nrNearby) return "5G NSA (neo 4G LTE)";
                if (override == 1 || override == 2) return "4G+ (LTE-A)";
                return "4G (LTE)";
            }
            case "WCDMA":
                if (dataType == TelephonyManager.NETWORK_TYPE_HSPAP) return "3G H+ (HSPA+)";
                if (dataType == TelephonyManager.NETWORK_TYPE_HSPA || dataType == TelephonyManager.NETWORK_TYPE_HSDPA
                        || dataType == TelephonyManager.NETWORK_TYPE_HSUPA) return "3G H (HSPA)";
                return "3G (WCDMA)";
            case "GSM":
                if (dataType == TelephonyManager.NETWORK_TYPE_EDGE) return "2G E (EDGE)";
                return "2G (GSM)";
        }
        return serving.tech;
    }

    /** Nhãn cho điểm đã lưu (chỉ còn biết công nghệ). */
    public static String labelOf(String tech) {
        if (tech == null) return "";
        switch (tech) {
            case "NR": return "5G (NR)";
            case "LTE": return "4G (LTE)";
            case "WCDMA": return "3G (WCDMA)";
            case "GSM": return "2G (GSM)";
        }
        return tech;
    }

    public static void start(Context ctx, TelephonyManager tm) {
        if (tm == null) return;
        try { dataType = tm.getDataNetworkType(); } catch (Exception ignored) { }
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                Cb31 c = new Cb31();
                tm.registerTelephonyCallback(ctx.getMainExecutor(), c);
                cb = c;
            } else if (Build.VERSION.SDK_INT >= 30) {
                psl = new PhoneStateListener() {
                    @Override public void onDisplayInfoChanged(TelephonyDisplayInfo d) {
                        override = d.getOverrideNetworkType();
                        dataType = d.getNetworkType();
                    }
                };
                tm.listen(psl, PhoneStateListener.LISTEN_DISPLAY_INFO_CHANGED);
            }
        } catch (Exception ignored) {
            // thiếu quyền READ_PHONE_STATE: vẫn chạy, chỉ không biết 5G NSA / 4G+
        }
    }

    public static void stop(TelephonyManager tm) {
        if (tm == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 31 && cb != null) tm.unregisterTelephonyCallback((TelephonyCallback) cb);
            if (psl != null) tm.listen(psl, PhoneStateListener.LISTEN_NONE);
        } catch (Exception ignored) { }
        cb = null;
        psl = null;
    }

    /** Cập nhật loại mạng dữ liệu mỗi giây (dự phòng khi không có callback). */
    public static void poll(TelephonyManager tm) {
        if (cb != null || psl != null || tm == null) return;
        try { dataType = tm.getDataNetworkType(); } catch (Exception ignored) { }
    }

    private static class Cb31 extends TelephonyCallback implements TelephonyCallback.DisplayInfoListener {
        @Override public void onDisplayInfoChanged(TelephonyDisplayInfo d) {
            override = d.getOverrideNetworkType();
            dataType = d.getNetworkType();
        }
    }
}
