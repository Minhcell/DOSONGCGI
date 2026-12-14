package io.github.minhcell.dosong;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Lưu các đoạn đường đi trùng CGI (mỗi lần vào vùng = 1 đoạn). Ghi nối tiếp vào file. */
public class TrackStore {

    public static class Pt {
        public long t;
        public double lat, lon;
        public float acc, speed;
        public int dbm = Integer.MIN_VALUE, q2 = Integer.MIN_VALUE, q3 = Integer.MIN_VALUE;
        public int pci = -1, arfcn = -1;
        public String tech = "", cgi = "";
        public boolean match = true;   // cell phục vụ trùng CGI tại điểm này
    }

    public static class Seg {
        public int id;
        public int no;                 // số thứ tự đoạn trùng (0 = đoạn ngoài vùng)
        public int sim = 1;            // SIM 1 / SIM 2
        public String target = "";
        public String cellIn = "";
        public long start, end;
        public String exitCell = "";
        public final List<Pt> pts = new ArrayList<>();
        public boolean open() { return end == 0; }
        public boolean isZone() { return target != null && !target.isEmpty(); }
    }

    public static class Ev {
        public long t;
        public String text;
        public boolean exit;
        Ev(long t, String text, boolean exit) { this.t = t; this.text = text; this.exit = exit; }
    }

    private static TrackStore inst;
    public static synchronized TrackStore get(Context c) {
        if (inst == null) { inst = new TrackStore(c.getApplicationContext()); inst.load(); }
        return inst;
    }

    private final File file;
    public final List<Seg> segs = new ArrayList<>();
    public final List<Ev> events = new ArrayList<>();
    private int nextId = 1;
    private int zoneNo = 0;

    private TrackStore(Context c) { file = new File(c.getFilesDir(), "track.txt"); }

    private static String clean(String s) { return s == null ? "" : s.replace(',', ' ').replace('\n', ' ').replace('|', ' '); }

    private void append(String line) {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(file, true), StandardCharsets.UTF_8)) {
            w.write(line);
            w.write('\n');
        } catch (Exception ignored) { }
    }

    private static String simTag(int sim) { return "SIM " + sim + ": "; }

    /** Đoạn đang mở của một SIM. */
    public Seg current(int sim) {
        for (int i = segs.size() - 1; i >= 0; i--) {
            Seg s = segs.get(i);
            if (s.sim == sim) return s.open() ? s : null;
        }
        return null;
    }

    public Seg startSeg(String target, String cellIn, long t, int sim) {
        Seg old = current(sim);
        if (old != null) endSeg("(chuyển đoạn)", t, sim);
        Seg s = new Seg();
        s.id = nextId++;
        s.sim = sim;
        s.target = target == null ? "" : target;
        s.cellIn = cellIn;
        s.start = t;
        if (s.isZone()) s.no = ++zoneNo;
        segs.add(s);
        append("S," + s.id + "," + t + "," + clean(s.target) + "," + clean(cellIn) + "," + sim);
        if (s.isZone()) events.add(new Ev(t, simTag(sim) + "VÀO VÙNG: " + s.target, false));
        // nối liền với đoạn trước của cùng SIM để đường đi không bị đứt
        if (old != null && !old.pts.isEmpty()) {
            Pt last = old.pts.get(old.pts.size() - 1);
            if (t - last.t < 60000) addPt(last, sim);
        }
        return s;
    }

    public void addPt(Pt p, int sim) {
        Seg s = current(sim);
        if (s == null) return;
        s.pts.add(p);
        append("P," + s.id + "," + p.t + "," + p.lat + "," + p.lon + "," + p.acc + "," + p.speed + ","
                + p.dbm + "," + p.q2 + "," + p.q3 + "," + p.pci + "," + p.arfcn + "," + clean(p.tech) + "," + clean(p.cgi) + "," + (p.match ? 1 : 0));
    }

    public void endSeg(String exitCell, long t, int sim) {
        Seg s = current(sim);
        if (s == null) return;
        s.end = t;
        s.exitCell = exitCell;
        append("E," + s.id + "," + t + "," + clean(exitCell));
        if (s.isZone()) events.add(new Ev(t, simTag(sim) + "RA KHỎI VÙNG: " + s.target + " không còn trùng → " + exitCell, true));
    }

    /** Đóng mọi đoạn đang mở (khi dừng đo). */
    public void endAll(String why, long t) {
        endSeg(why, t, 1);
        endSeg(why, t, 2);
    }

    public void clear() {
        segs.clear();
        events.clear();
        nextId = 1;
        zoneNo = 0;
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    /** Các điểm trùng cell của một đoạn (chỉ đoạn trong vùng). */
    public static List<Pt> matched(Seg s) {
        List<Pt> out = new ArrayList<>();
        if (!s.isZone()) return out;
        for (Pt p : s.pts) if (p.match) out.add(p);
        return out;
    }

    public int matchedCount() {
        int n = 0;
        for (Seg s : segs) n += matched(s).size();
        return n;
    }

    public int zoneCount() {
        int n = 0;
        for (Seg s : segs) if (s.isZone()) n++;
        return n;
    }

    public int pointCount() {
        int n = 0;
        for (Seg s : segs) n += s.pts.size();
        return n;
    }

    private void load() {
        if (!file.exists()) return;
        try (BufferedReader r = new BufferedReader(new FileReader(file))) {
            String line;
            Seg cur = null;
            java.util.Map<Integer, Seg> byId = new java.util.HashMap<>();
            while ((line = r.readLine()) != null) {
                String[] a = line.split(",", -1);
                try {
                    if (a[0].equals("S") && a.length >= 5) {
                        cur = new Seg();
                        cur.id = Integer.parseInt(a[1]);
                        cur.start = Long.parseLong(a[2]);
                        cur.target = a[3];
                        cur.cellIn = a[4];
                        if (a.length >= 6) { try { cur.sim = Integer.parseInt(a[5]); } catch (Exception ignored) { } }
                        byId.put(cur.id, cur);
                        segs.add(cur);
                        nextId = Math.max(nextId, cur.id + 1);
                        if (cur.isZone()) {
                            cur.no = ++zoneNo;
                            events.add(new Ev(cur.start, simTag(cur.sim) + "VÀO VÙNG: " + cur.target, false));
                        }
                    } else if (a[0].equals("P") && a.length >= 14 && byId.containsKey(Integer.parseInt(a[1]))) {
                        Seg sg = byId.get(Integer.parseInt(a[1]));
                        Pt p = new Pt();
                        p.t = Long.parseLong(a[2]);
                        p.lat = Double.parseDouble(a[3]);
                        p.lon = Double.parseDouble(a[4]);
                        p.acc = Float.parseFloat(a[5]);
                        p.speed = Float.parseFloat(a[6]);
                        p.dbm = Integer.parseInt(a[7]);
                        p.q2 = Integer.parseInt(a[8]);
                        p.q3 = Integer.parseInt(a[9]);
                        p.pci = Integer.parseInt(a[10]);
                        p.arfcn = Integer.parseInt(a[11]);
                        p.tech = a[12];
                        p.cgi = a[13];
                        p.match = a.length >= 15 ? "1".equals(a[14]) : sg.isZone();
                        sg.pts.add(p);
                    } else if (a[0].equals("E") && a.length >= 4 && byId.containsKey(Integer.parseInt(a[1]))) {
                        Seg sg = byId.get(Integer.parseInt(a[1]));
                        sg.end = Long.parseLong(a[2]);
                        sg.exitCell = a[3];
                        if (sg.isZone()) events.add(new Ev(sg.end, simTag(sg.sim) + "RA KHỎI VÙNG: " + sg.target + " không còn trùng → " + sg.exitCell, true));
                    }
                } catch (Exception ignored) { }
            }
            // đoạn cuối chưa đóng (app bị tắt) thì đóng lại
            for (int k = 1; k <= 2; k++) {
                Seg last = current(k);
                if (last != null) {
                    long t = last.pts.isEmpty() ? last.start : last.pts.get(last.pts.size() - 1).t;
                    endSeg("(app bị tắt)", t, k);
                }
            }
        } catch (Exception ignored) { }
    }

    // ---------- xuất file ----------

    private static String time(long t) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(t));
    }

    private static String v(int x) { return x == Integer.MIN_VALUE ? "" : String.valueOf(x); }

    public String toCsv() {
        StringBuilder b = new StringBuilder("﻿");
        b.append("Doan,CGI do,Thoi gian,Vi do,Kinh do,Sai so (m),Toc do (km/h),Cong nghe,CGI phuc vu,PCI/PSC,ARFCN,Song (dBm),RSRQ/EcNo,SINR,SIM\n");
        for (Seg s : segs) {
            for (Pt p : matched(s)) {
                b.append(s.no).append(',')
                        .append(s.target).append(',').append(time(p.t)).append(',')
                        .append(String.format(Locale.US, "%.6f", p.lat)).append(',')
                        .append(String.format(Locale.US, "%.6f", p.lon)).append(',')
                        .append(Math.round(p.acc)).append(',')
                        .append(Math.round(p.speed * 3.6f)).append(',')
                        .append(p.tech).append(',').append(p.cgi).append(',')
                        .append(p.pci < 0 ? "" : p.pci).append(',')
                        .append(p.arfcn < 0 ? "" : p.arfcn).append(',')
                        .append(v(p.dbm)).append(',').append(v(p.q2)).append(',').append(v(p.q3)).append(',').append(s.sim).append('\n');
            }
        }
        b.append('\n').append("Su kien\n");
        for (Ev e : events) b.append(time(e.t)).append(',').append(e.text.replace(',', ' ')).append('\n');
        return b.toString();
    }

    private static String kmlColor(int argb) {
        // KML: aabbggrr
        int a = 0xFF, r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, bl = argb & 0xFF;
        return String.format("%02x%02x%02x%02x", a, bl, g, r);
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    public String toKml() {
        StringBuilder b = new StringBuilder();
        b.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document>\n");
        b.append("<name>Đo sóng CGI - điểm trùng cell ").append(time(System.currentTimeMillis())).append("</name>\n<open>1</open>\n");
        for (int lv = -1; lv <= 3; lv++) {
            String c = kmlColor(CellSnap.levelColor(lv));
            b.append("<Style id=\"l").append(lv + 1).append("\"><LineStyle><color>").append(c)
                    .append("</color><width>6</width></LineStyle><IconStyle><color>").append(c)
                    .append("</color><scale>0.4</scale><Icon><href>http://maps.google.com/mapfiles/kml/shapes/shaded_dot.png</href></Icon></IconStyle>")
                    .append("<LabelStyle><scale>0</scale></LabelStyle></Style>\n");
        }
        b.append("<Style id=\"sim2\"><LineStyle><color>ffeb6325</color><width>11</width></LineStyle></Style>\n");
        b.append("<Style id=\"out\"><LineStyle><color>ffafa39c</color><width>4</width></LineStyle></Style>\n");
        b.append("<Style id=\"vao\"><IconStyle><color>ffeb6325</color><scale>1.1</scale><Icon><href>http://maps.google.com/mapfiles/kml/paddle/blu-circle.png</href></Icon></IconStyle></Style>\n");
        b.append("<Style id=\"ra\"><IconStyle><color>ff2626dc</color><scale>1.1</scale><Icon><href>http://maps.google.com/mapfiles/kml/paddle/red-circle.png</href></Icon></IconStyle></Style>\n");

        // 1. đường đi trong vùng (màu theo mức sóng)
        b.append("<Folder><name>Đường đi trong vùng (màu theo sóng)</name><open>1</open>\n");
        for (Seg s : segs) {
            List<Pt> pts = matched(s);
            if (pts.size() < 2) continue;
            String nm = "SIM " + s.sim + " • Đoạn " + s.no + " - " + esc(s.target);
            if (s.sim == 2) { // SIM 2: viền xanh dương bên dưới đường màu sóng
                StringBuilder all = new StringBuilder();
                for (Pt p : pts) all.append(p.lon).append(',').append(p.lat).append(",0 ");
                b.append("<Placemark><name>").append(nm).append(" (viền SIM 2)</name><styleUrl>#sim2</styleUrl><LineString><tessellate>1</tessellate><coordinates>")
                        .append(all).append("</coordinates></LineString></Placemark>\n");
            }
            int i = 0;
            while (i < pts.size() - 1) {
                int lv = CellSnap.level(pts.get(i + 1).tech, pts.get(i + 1).dbm);
                StringBuilder coords = new StringBuilder();
                coords.append(pts.get(i).lon).append(',').append(pts.get(i).lat).append(",0 ");
                int j = i + 1;
                while (j < pts.size() && CellSnap.level(pts.get(j).tech, pts.get(j).dbm) == lv) {
                    coords.append(pts.get(j).lon).append(',').append(pts.get(j).lat).append(",0 ");
                    j++;
                }
                b.append("<Placemark><name>").append(nm).append("</name><styleUrl>#l").append(lv + 1)
                        .append("</styleUrl><LineString><tessellate>1</tessellate><coordinates>")
                        .append(coords).append("</coordinates></LineString></Placemark>\n");
                i = j - 1;
                if (j >= pts.size()) break;
            }
        }
        b.append("</Folder>\n");

        // 3. điểm vào / ra vùng
        b.append("<Folder><name>Điểm vào / ra vùng</name>\n");
        for (Seg s : segs) {
            List<Pt> mp = matched(s);
            if (mp.isEmpty()) continue;
            Pt f = mp.get(0), l = mp.get(mp.size() - 1);
            b.append("<Placemark><name>").append(s.sim == 2 ? "S2-V" : "V").append(s.no).append("</name><styleUrl>#vao</styleUrl><description>Vào vùng ")
                    .append(time(s.start)).append(" | SIM ").append(s.sim).append(" | ").append(esc(s.target)).append("</description><Point><coordinates>")
                    .append(f.lon).append(',').append(f.lat).append(",0</coordinates></Point></Placemark>\n");
            if (s.end > 0) {
                b.append("<Placemark><name>").append(s.sim == 2 ? "S2-R" : "R").append(s.no).append("</name><styleUrl>#ra</styleUrl><description>Ra vùng ")
                        .append(time(s.end)).append(" | Cell khi ra: ").append(esc(s.exitCell)).append("</description><Point><coordinates>")
                        .append(l.lon).append(',').append(l.lat).append(",0</coordinates></Point></Placemark>\n");
            }
        }
        b.append("</Folder>\n");

        // 4. từng điểm đo (ẩn sẵn, tick để xem)
        b.append("<Folder><name>Điểm đo chi tiết (tick để xem)</name><visibility>0</visibility>\n");
        for (Seg s : segs) {
            for (Pt p : matched(s)) {
                int lv = CellSnap.level(p.tech, p.dbm);
                b.append("<Placemark><visibility>0</visibility><styleUrl>#l").append(lv + 1).append("</styleUrl><description>")
                        .append("SIM ").append(s.sim).append(" | ").append(time(p.t)).append(" | ").append(p.tech).append(' ').append(esc(p.cgi))
                        .append(" | ").append(v(p.dbm)).append(" dBm");
                if (p.q2 != Integer.MIN_VALUE) b.append(" | Q ").append(p.q2);
                if (p.q3 != Integer.MIN_VALUE) b.append(" | SINR ").append(p.q3);
                b.append("</description><Point><coordinates>").append(p.lon).append(',').append(p.lat)
                        .append(",0</coordinates></Point></Placemark>\n");
            }
        }
        b.append("</Folder>\n");
        b.append("</Document></kml>\n");
        return b.toString();
    }
}
