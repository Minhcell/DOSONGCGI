package io.github.minhcell.dosong;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * CGI cần đo. Nhận các dạng (dấu ngăn cách là bất kỳ ký tự không phải số):
 *   452-04-12345-67890          MCC-MNC-LAC/TAC-CI (CI 3G đầy đủ hoặc 16 bit, ECI 4G)
 *   452-04-12345-123456-11      MCC-MNC-TAC-eNB-cellId (4G)
 *   12345-67890                 LAC/TAC-CI (mọi nhà mạng)
 *   67890                       chỉ CI / ECI
 */
public class CgiTarget {
    public String raw;
    public int mcc = -1, mnc = -1, lac = -1;
    public long ci = -1;
    public long enb = -1;
    public int cid = -1;

    private static final Pattern NUM = Pattern.compile("\\d+");

    public static CgiTarget parse(String line) {
        if (line == null) return null;
        String t = line.trim();
        if (t.isEmpty()) return null;
        List<String> n = new ArrayList<>();
        Matcher m = NUM.matcher(t);
        while (m.find()) n.add(m.group());
        if (n.isEmpty()) return null;
        CgiTarget c = new CgiTarget();
        c.raw = t;
        try {
            switch (n.size()) {
                case 1:
                    c.ci = Long.parseLong(n.get(0));
                    break;
                case 2:
                    c.lac = Integer.parseInt(n.get(0));
                    c.ci = Long.parseLong(n.get(1));
                    break;
                case 3:
                    if (n.get(0).length() == 3 && n.get(0).startsWith("4")) {
                        c.mcc = Integer.parseInt(n.get(0));
                        c.mnc = Integer.parseInt(n.get(1));
                        c.ci = Long.parseLong(n.get(2));
                    } else {
                        c.lac = Integer.parseInt(n.get(0));
                        c.enb = Long.parseLong(n.get(1));
                        c.cid = Integer.parseInt(n.get(2));
                    }
                    break;
                case 4:
                    c.mcc = Integer.parseInt(n.get(0));
                    c.mnc = Integer.parseInt(n.get(1));
                    c.lac = Integer.parseInt(n.get(2));
                    c.ci = Long.parseLong(n.get(3));
                    break;
                default:
                    c.mcc = Integer.parseInt(n.get(0));
                    c.mnc = Integer.parseInt(n.get(1));
                    c.lac = Integer.parseInt(n.get(2));
                    c.enb = Long.parseLong(n.get(3));
                    c.cid = Integer.parseInt(n.get(4));
                    break;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return c;
    }

    public static List<CgiTarget> parseAll(String text) {
        List<CgiTarget> out = new ArrayList<>();
        if (text == null) return out;
        for (String line : text.split("[\\n;]+")) {
            CgiTarget c = parse(line);
            if (c != null) out.add(c);
        }
        return out;
    }

    /** Đọc danh sách CGI, gán nhà mạng đã chọn (mnc < 0 = mọi nhà mạng) cho dòng chưa có mã mạng. */
    public static List<CgiTarget> parseAll(String text, int mnc) {
        List<CgiTarget> out = parseAll(text);
        if (mnc >= 0) for (CgiTarget c : out) if (c.mnc < 0) { c.mcc = 452; c.mnc = mnc; }
        return out;
    }

    public boolean matches(CellSnap s) {
        if (s == null || s.ci < 0) return false;
        if (mcc >= 0 && s.mcc >= 0 && mcc != s.mcc) return false;
        if (mnc >= 0 && s.mnc >= 0 && mnc != s.mnc) return false;
        if (lac >= 0 && s.lac >= 0 && lac != s.lac) return false;
        if (enb >= 0) {
            if (!s.isLte()) return false;
            return (s.ci >> 8) == enb && (s.ci & 0xFF) == cid;
        }
        if (ci < 0) return false;
        if (s.ci == ci) return true;
        // 4G: cho phép nhập eNB ID thay cho ECI (ECI = eNB x 256 + cell) → trùng mọi cell của trạm đó
        if (s.isLte() && ci <= 0xFFFFF && (s.ci >> 8) == ci) return true;
        // 3G: cho phép nhập CI 16 bit (bỏ RNC)
        if (s.isUmts() && (s.ci & 0xFFFF) == ci) return true;
        return false;
    }

    public String label() {
        StringBuilder b = new StringBuilder();
        if (lac >= 0) b.append("LAC ").append(lac).append(" • ");
        if (enb >= 0) b.append("Cell/eNB ").append(enb).append('-').append(cid).append(" (ECI ").append(enb * 256 + cid).append(')');
        else if (ci > 0xFFFFF) b.append("Cell/eNB ").append(ci >> 8).append('-').append(ci & 0xFF).append(" (ECI ").append(ci).append(')');
        else b.append("Cell/eNB ").append(ci);
        return b.toString();
    }
}
