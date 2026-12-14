package io.github.minhcell.dosong;

import android.os.Build;
import android.telephony.CellIdentityGsm;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityNr;
import android.telephony.CellIdentityWcdma;
import android.telephony.CellInfo;
import android.telephony.CellInfoGsm;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.CellInfoWcdma;
import android.telephony.CellSignalStrengthGsm;
import android.telephony.CellSignalStrengthLte;
import android.telephony.CellSignalStrengthNr;
import android.telephony.CellSignalStrengthWcdma;

import java.util.ArrayList;
import java.util.List;

/** Ảnh chụp 1 cell (đang phục vụ hoặc lân cận) tại một thời điểm. */
public class CellSnap {
    public String tech = "?";      // GSM, WCDMA, LTE, NR
    public int sim;                // SIM 1 / SIM 2 (0 = chưa rõ, cell lân cận)
    public boolean registered;
    public int mcc = -1, mnc = -1;
    public String mncStr = "";
    public int lac = -1;           // LAC hoặc TAC
    public long ci = -1;           // CI / ECI / NCI
    public int pci = -1;           // BSIC / PSC / PCI
    public int arfcn = -1;
    public int dbm = Integer.MIN_VALUE;   // RxLev / RSCP / RSRP / SS-RSRP
    public int q2 = Integer.MIN_VALUE;    // EcNo / RSRQ / SS-RSRQ
    public int q3 = Integer.MIN_VALUE;    // SINR

    public boolean isLte() { return "LTE".equals(tech); }
    public boolean isUmts() { return "WCDMA".equals(tech); }

    public String cgi() {
        StringBuilder b = new StringBuilder();
        b.append(mcc >= 0 ? String.valueOf(mcc) : "?").append('-');
        b.append(mnc >= 0 ? (mncStr.isEmpty() ? String.format("%02d", mnc) : mncStr) : "?").append('-');
        b.append(lac >= 0 ? String.valueOf(lac) : "?").append('-');
        b.append(ci >= 0 ? String.valueOf(ci) : "?");
        return b.toString();
    }

    public static String netName(int mnc) {
        switch (mnc) {
            case 1: return "MobiFone";
            case 2: return "VinaPhone";
            case 4: return "Viettel";
            case 5: return "Vietnamobile";
            case 7: return "Gmobile";
        }
        return mnc >= 0 ? "Mạng " + mnc : "";
    }

    /** Hiển thị: LAC 65002 • Cell/eNB 564365-31 (ECI 144477471). */
    public String display() {
        String l = (lac >= 0 ? String.valueOf(lac) : "?");
        if (ci < 0) return "LAC " + l + " • Cell ?";
        if (isLte()) return "LAC " + l + " • Cell/eNB " + (ci >> 8) + "-" + (ci & 0xFF) + " (ECI " + ci + ")";
        if (isUmts()) return "LAC " + l + " • CI " + ci + " (RNC " + (ci >> 16) + " / CID " + (ci & 0xFFFF) + ")";
        if ("NR".equals(tech)) return "TAC " + l + " • gNB " + (ci >> 12) + "-" + (ci & 0xFFF) + " (NCI " + ci + ")";
        return "LAC " + l + " • CI " + ci;
    }

    /** Hiển thị LAC/Cell từ chuỗi CGI đã lưu (452-01-65002-144477471). */
    public static String displayFromCgi(String tech, String cgi) {
        if (cgi == null || cgi.isEmpty()) return "Không đọc được cell";
        String[] a = cgi.split("-");
        if (a.length < 4) return cgi;
        CellSnap c = new CellSnap();
        c.tech = tech == null ? "" : tech;
        try { c.mnc = Integer.parseInt(a[1]); } catch (Exception ignored) { }
        try { c.lac = Integer.parseInt(a[2]); } catch (Exception ignored) { }
        try { c.ci = Long.parseLong(a[3]); } catch (Exception ignored) { }
        return c.shortText();
    }

    /** Tên mạng + công nghệ + LAC/Cell. */
    public String shortText() {
        String n = netName(mnc);
        return (n.isEmpty() ? "" : n + " ") + tech + " " + display();
    }

    /** Mô tả thêm: eNB/cell cho LTE, RNC/CID cho 3G. */
    public String extraId() {
        if (ci < 0) return "";
        if (isLte()) return "eNB " + (ci >> 8) + " / cell " + (ci & 0xFF);
        if (isUmts()) return "RNC " + (ci >> 16) + " / CID " + (ci & 0xFFFF);
        if ("NR".equals(tech)) return "gNB " + (ci >> 12) + " / cell " + (ci & 0xFFF);
        return "";
    }

    public String signalText() {
        StringBuilder b = new StringBuilder();
        String n1 = "dBm", n2 = "", n3 = "";
        switch (tech) {
            case "GSM": n1 = "RxLev"; break;
            case "WCDMA": n1 = "RSCP"; n2 = "EcNo"; break;
            case "LTE": n1 = "RSRP"; n2 = "RSRQ"; n3 = "SINR"; break;
            case "NR": n1 = "SS-RSRP"; n2 = "SS-RSRQ"; n3 = "SS-SINR"; break;
        }
        if (dbm != Integer.MIN_VALUE) b.append(n1).append(' ').append(dbm).append(" dBm");
        if (q2 != Integer.MIN_VALUE && !n2.isEmpty()) b.append("  ").append(n2).append(' ').append(q2);
        if (q3 != Integer.MIN_VALUE && !n3.isEmpty()) b.append("  ").append(n3).append(' ').append(q3);
        return b.toString();
    }

    /**
     * Mức tín hiệu: 0 = mạnh, 1 = trung bình, 2 = yếu, -1 = không rõ.
     * Ngưỡng theo phân loại vùng phủ đo kiểm:
     *   4G/5G RSRP: mạnh >= -95, trung bình -105..-96, yếu < -105 dBm
     *   3G RSCP   : mạnh >= -85, trung bình -95..-86,  yếu < -95 dBm
     *   2G RxLev  : mạnh >= -81, trung bình -91..-82,  yếu < -91 dBm
     */
    public static int level(String tech, int dbm) {
        if (dbm == Integer.MIN_VALUE || dbm == 0) return -1;
        int strong, mid;
        if ("LTE".equals(tech) || "NR".equals(tech)) { strong = -95; mid = -105; }
        else if ("WCDMA".equals(tech)) { strong = -85; mid = -95; }
        else { strong = -81; mid = -91; }
        if (dbm >= strong) return 0;
        if (dbm >= mid) return 1;
        return 2;
    }

    public static final String[] LEVEL_NAMES = {"Mạnh", "Trung bình", "Yếu"};

    /** Mạnh = xanh, Trung bình = đỏ, Yếu = vàng. */
    public static int levelColor(int lv) {
        switch (lv) {
            case 0: return 0xFF16A34A;
            case 1: return 0xFFDC2626;
            case 2: return 0xFFEAB308;
            default: return 0xFF7C3AED; // trong vùng nhưng không đọc được sóng: tím (khác xám ngoài vùng)
        }
    }

    // ---------- đọc từ CellInfo ----------

    private static int ok(int v) { return (v == Integer.MAX_VALUE || v == -1) ? -1 : v; }
    private static int sig(int v) { return (v == Integer.MAX_VALUE) ? Integer.MIN_VALUE : v; }
    private static int parse(String s) {
        if (s == null) return -1;
        try { return Integer.parseInt(s); } catch (Exception e) { return -1; }
    }

    @SuppressWarnings("deprecation")
    public static CellSnap from(CellInfo info) {
        CellSnap c = new CellSnap();
        c.registered = info.isRegistered();
        try {
            if (info instanceof CellInfoLte) {
                c.tech = "LTE";
                CellIdentityLte id = ((CellInfoLte) info).getCellIdentity();
                CellSignalStrengthLte s = ((CellInfoLte) info).getCellSignalStrength();
                if (Build.VERSION.SDK_INT >= 28) { c.mcc = parse(id.getMccString()); c.mncStr = id.getMncString() == null ? "" : id.getMncString(); c.mnc = parse(id.getMncString()); }
                else { c.mcc = ok(id.getMcc()); c.mnc = ok(id.getMnc()); }
                c.lac = ok(id.getTac());
                int eci = id.getCi();
                c.ci = (eci == Integer.MAX_VALUE || eci < 0) ? -1 : eci;
                c.pci = ok(id.getPci());
                c.arfcn = ok(id.getEarfcn());
                c.dbm = sig(s.getRsrp());
                c.q2 = sig(s.getRsrq());
                c.q3 = sig(s.getRssnr());
                if (c.dbm == Integer.MIN_VALUE) c.dbm = sig(s.getDbm());
            } else if (info instanceof CellInfoWcdma) {
                c.tech = "WCDMA";
                CellIdentityWcdma id = ((CellInfoWcdma) info).getCellIdentity();
                CellSignalStrengthWcdma s = ((CellInfoWcdma) info).getCellSignalStrength();
                if (Build.VERSION.SDK_INT >= 28) { c.mcc = parse(id.getMccString()); c.mncStr = id.getMncString() == null ? "" : id.getMncString(); c.mnc = parse(id.getMncString()); }
                else { c.mcc = ok(id.getMcc()); c.mnc = ok(id.getMnc()); }
                c.lac = ok(id.getLac());
                int cid = id.getCid();
                c.ci = (cid == Integer.MAX_VALUE || cid < 0) ? -1 : cid;
                c.pci = ok(id.getPsc());
                c.arfcn = ok(id.getUarfcn());
                c.dbm = sig(s.getDbm());
                if (Build.VERSION.SDK_INT >= 30) c.q2 = sig(s.getEcNo());
            } else if (info instanceof CellInfoGsm) {
                c.tech = "GSM";
                CellIdentityGsm id = ((CellInfoGsm) info).getCellIdentity();
                CellSignalStrengthGsm s = ((CellInfoGsm) info).getCellSignalStrength();
                if (Build.VERSION.SDK_INT >= 28) { c.mcc = parse(id.getMccString()); c.mncStr = id.getMncString() == null ? "" : id.getMncString(); c.mnc = parse(id.getMncString()); }
                else { c.mcc = ok(id.getMcc()); c.mnc = ok(id.getMnc()); }
                c.lac = ok(id.getLac());
                int cid = id.getCid();
                c.ci = (cid == Integer.MAX_VALUE || cid < 0) ? -1 : cid;
                c.pci = ok(id.getBsic());
                c.arfcn = ok(id.getArfcn());
                c.dbm = sig(s.getDbm());
            } else if (Build.VERSION.SDK_INT >= 29 && info instanceof CellInfoNr) {
                c.tech = "NR";
                CellIdentityNr id = (CellIdentityNr) ((CellInfoNr) info).getCellIdentity();
                CellSignalStrengthNr s = (CellSignalStrengthNr) ((CellInfoNr) info).getCellSignalStrength();
                c.mcc = parse(id.getMccString());
                c.mncStr = id.getMncString() == null ? "" : id.getMncString();
                c.mnc = parse(id.getMncString());
                c.lac = ok(id.getTac());
                long nci = id.getNci();
                c.ci = (nci == Long.MAX_VALUE || nci < 0) ? -1 : nci;
                c.pci = ok(id.getPci());
                c.arfcn = ok(id.getNrarfcn());
                c.dbm = sig(s.getSsRsrp());
                c.q2 = sig(s.getSsRsrq());
                c.q3 = sig(s.getSsSinr());
            } else {
                return null;
            }
        } catch (Throwable t) {
            return null;
        }
        return c;
    }

    public static List<CellSnap> fromList(List<CellInfo> list) {
        List<CellSnap> out = new ArrayList<>();
        if (list == null) return out;
        for (CellInfo i : list) {
            CellSnap c = from(i);
            if (c != null) out.add(c);
        }
        // cell đang phục vụ lên đầu
        List<CellSnap> sorted = new ArrayList<>();
        for (CellSnap c : out) if (c.registered) sorted.add(c);
        for (CellSnap c : out) if (!c.registered) sorted.add(c);
        return sorted;
    }
}
