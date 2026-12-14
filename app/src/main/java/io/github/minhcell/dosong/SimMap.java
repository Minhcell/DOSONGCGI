package io.github.minhcell.dosong;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.telephony.CellInfo;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Gán cell đang phục vụ cho đúng SIM (khe 1 / khe 2).
 * Cách 1: hai SIM khác nhà mạng → so mã mạng (MNC) của cell với MNC của SIM.
 * Cách 2: cùng nhà mạng → hỏi riêng từng SIM (TelephonyManager theo SIM) để biết cell nào của SIM nào.
 * Cách 3: không đọc được thông tin SIM → xếp theo thứ tự hệ thống trả về.
 */
public final class SimMap {
    private SimMap() { }

    public static class Sim {
        public int slot;        // 1 hoặc 2
        public int subId;
        public int mnc = -1;
        public String carrier = "";
    }

    public static boolean hasPhonePerm(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED;
    }

    private static List<Sim> cache;
    private static long cacheT;

    public static synchronized void invalidate() { cache = null; }

    /** Danh sách SIM đang hoạt động (lưu tạm 5 giây cho đỡ tốn). */
    public static synchronized List<Sim> sims(Context c) {
        long now = System.currentTimeMillis();
        if (cache != null && now - cacheT < 5000) return cache;
        cache = readSims(c);
        cacheT = now;
        return cache;
    }

    @SuppressWarnings("deprecation")
    private static List<Sim> readSims(Context c) {
        List<Sim> out = new ArrayList<>();
        if (!hasPhonePerm(c)) return out;
        try {
            SubscriptionManager sm = (SubscriptionManager) c.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE);
            List<SubscriptionInfo> list = sm == null ? null : sm.getActiveSubscriptionInfoList();
            if (list == null) return out;
            for (SubscriptionInfo i : list) {
                Sim s = new Sim();
                s.slot = i.getSimSlotIndex() + 1;
                s.subId = i.getSubscriptionId();
                try {
                    if (Build.VERSION.SDK_INT >= 29) s.mnc = Integer.parseInt(i.getMncString());
                    else s.mnc = i.getMnc();
                } catch (Exception ignored) { }
                CharSequence cn = i.getCarrierName();
                s.carrier = s.mnc >= 0 && !CellSnap.netName(s.mnc).startsWith("Mạng") ? CellSnap.netName(s.mnc)
                        : (cn == null ? "" : cn.toString());
                if (s.slot >= 1 && s.slot <= 2) out.add(s);
            }
            Collections.sort(out, (a, b) -> a.slot - b.slot);
        } catch (Exception ignored) { }
        return out;
    }

    /** Khe SIM đang dùng dữ liệu di động (để áp dụng nhãn 5G NSA / 4G+ đúng SIM), 0 = không rõ. */
    public static int dataSlot(Context c) {
        try {
            int id = SubscriptionManager.getDefaultDataSubscriptionId();
            for (Sim s : sims(c)) if (s.subId == id) return s.slot;
        } catch (Exception ignored) { }
        return 0;
    }

    private static boolean same(CellSnap a, CellSnap b) {
        return a.tech.equals(b.tech) && a.ci == b.ci && a.pci == b.pci;
    }

    /** Gán c.sim cho các cell đang phục vụ; bổ sung cell của SIM còn thiếu nếu hệ thống chỉ trả về 1 SIM. */
    public static void assign(Context ctx, TelephonyManager tm, List<CellSnap> snaps) {
        List<Sim> sims = sims(ctx);
        List<CellSnap> regs = new ArrayList<>();
        for (CellSnap c : snaps) { c.sim = 0; if (c.registered) regs.add(c); }

        boolean diffMnc = sims.size() >= 2 && sims.get(0).mnc >= 0 && sims.get(1).mnc >= 0 && sims.get(0).mnc != sims.get(1).mnc;
        if (diffMnc) {
            for (CellSnap c : regs)
                for (Sim s : sims) if (c.mnc == s.mnc && !taken(regs, s.slot)) { c.sim = s.slot; break; }
        }
        // cùng nhà mạng hoặc còn cell chưa gán: hỏi riêng từng SIM
        if (sims.size() >= 2 && tm != null && (unassigned(regs) || regs.size() < sims.size())) {
            for (Sim s : sims) {
                if (taken(regs, s.slot)) continue;
                List<CellSnap> own = perSim(ctx, tm, s.subId);
                for (CellSnap o : own) {
                    if (!o.registered) continue;
                    if (diffMnc && o.mnc >= 0 && o.mnc != s.mnc) continue;
                    CellSnap hit = null;
                    for (CellSnap c : regs) if (c.sim == 0 && same(c, o)) { hit = c; break; }
                    if (hit != null) { hit.sim = s.slot; break; }
                    // hệ thống chung không trả cell của SIM này: thêm vào
                    boolean exists = false;
                    for (CellSnap c : regs) if (same(c, o)) { exists = true; break; }
                    if (!exists) { o.sim = s.slot; snaps.add(o); regs.add(o); break; }
                }
            }
        }
        if (sims.size() == 1) {
            for (CellSnap c : regs) if (c.sim == 0 && !taken(regs, sims.get(0).slot)) c.sim = sims.get(0).slot;
        }
        // còn lại: theo thứ tự
        for (CellSnap c : regs) {
            if (c.sim != 0) continue;
            for (int k = 1; k <= 2; k++) if (!taken(regs, k)) { c.sim = k; break; }
        }
    }

    private static boolean taken(List<CellSnap> regs, int slot) {
        for (CellSnap c : regs) if (c.sim == slot) return true;
        return false;
    }

    private static boolean unassigned(List<CellSnap> regs) {
        for (CellSnap c : regs) if (c.sim == 0) return true;
        return false;
    }

    private static List<CellSnap> perSim(Context ctx, TelephonyManager tm, int subId) {
        try {
            TelephonyManager t = tm.createForSubscriptionId(subId);
            List<CellInfo> l = t.getAllCellInfo();
            return CellSnap.fromList(l);
        } catch (SecurityException e) {
            return new ArrayList<>();
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    /** Cell đang phục vụ của một SIM (null nếu không có). */
    public static CellSnap serving(List<CellSnap> snaps, int slot) {
        for (CellSnap c : snaps) if (c.registered && c.sim == slot) return c;
        return null;
    }

    public static String carrierOf(Context c, int slot) {
        for (Sim s : sims(c)) if (s.slot == slot) return s.carrier;
        return "";
    }
}
