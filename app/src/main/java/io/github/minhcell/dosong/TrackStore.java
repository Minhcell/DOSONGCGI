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
    }

    public static class Seg {
        public int id;
        public int no;                 // số thứ tự đoạn trùng (0 = đoạn ngoài vùng)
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

    public Seg current() {
        if (segs.isEmpty()) return null;
        Seg s = segs.get(segs.size() - 1);
        return s.open() ? s : null;
    }

    public Seg startSeg(String target, String cellIn, long t) {
        Seg old = current();
        if (old != null) endSeg("(chuyển đoạn)", t);
        Seg s = new Seg();
        s.id = nextId++;
        s.target = target == null ? "" : target;
        s.cellIn = cellIn;
        s.start = t;
        if (s.isZone()) s.no = ++zoneNo;
        segs.add(s);
        append("S," + s.id + "," + t + "," + clean(s.target) + "," + clean(cellIn));
        if (s.isZone()) events.add(new Ev(t, "VÀO VÙNG: " + s.target, false));
        // nối liền với đoạn trước để đường đi không bị đứt
        if (old != null && !old.pts.isEmpty()) {
            Pt last = old.pts.get(old.pts.size() - 1);
            if (t - last.t < 60000) addPt(last);
        }
        return s;
    }

    public void addPt(Pt p) {
        Seg s = current();
        if (s == null) return;
        s.pts.add(p);
        append("P," + s.id + "," + p.t + "," + p.lat + "," + p.lon + "," + p.acc + "," + p.speed + ","
                + p.dbm + "," + p.q2 + "," + p.q3 + "," + p.pci + "," + p.arfcn + "," + clean(p.tech) + "," + clean(p.cgi));
    }

    public void endSeg(String exitCell, long t) {
        Seg s = current();
        if (s == null) return;
        s.end = t;
        s.exitCell = exitCell;
        append("E," + s.id + "," + t + "," + clean(exitCell));
        if (s.isZone()) events.add(new Ev(t, "RA KHỎI VÙNG: " + s.target + " không còn trùng → " + exitCell, true));
    }

    public void clear() {
        segs.clear();
        events.clear();
        nextId = 1;
        zoneNo = 0;
        //noinspection ResultOfMethodCallIgnored
        file.delete();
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
            while ((line = r.readLine()) != null) {
                String[] a = line.split(",", -1);
                try {
                    if (a[0].equals("S") && a.length >= 5) {
                        cur = new Seg();
                        cur.id = Integer.parseInt(a[1]);
                        cur.start = Long.parseLong(a[2]);
                        cur.target = a[3];
                        cur.cellIn = a[4];
                        segs.add(cur);
                        nextId = Math.max(nextId, cur.id + 1);
                        if (cur.isZone()) {
                            cur.no = ++zoneNo;
                            events.add(new Ev(cur.start, "VÀO VÙNG: " + cur.target, false));
                        }
                    } else if (a[0].equals("P") && a.length >= 14 && cur != null) {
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
                        cur.pts.add(p);
                    } else if (a[0].equals("E") && a.length >= 4 && cur != null) {
                        cur.end = Long.parseLong(a[2]);
                        cur.exitCell = a[3];
                        if (cur.isZone()) events.add(new Ev(cur.end, "RA KHỎI VÙNG: " + cur.target + " không còn trùng → " + cur.exitCell, true));
                    }
                } catch (Exception ignored) { }
            }
            // đoạn cuối chưa đóng (app bị tắt) thì đóng lại
            Seg last = current();
            if (last != null) {
                long t = last.pts.isEmpty() ? last.start : last.pts.get(last.pts.size() - 1).t;
                endSeg("(app bị tắt)", t);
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
        b.append("Trong vung,Doan,CGI do,Thoi gian,Vi do,Kinh do,Sai so (m),Toc do (km/h),Cong nghe,CGI phuc vu,PCI/PSC,ARFCN,Song (dBm),RSRQ/EcNo,SINR\n");
        for (Seg s : segs) {
            for (Pt p : s.pts) {
                b.append(s.isZone() ? "Co" : "Khong").append(',').append(s.isZone() ? String.valueOf(s.no) : "").append(',')
                        .append(s.target).append(',').append(time(p.t)).append(',')
                        .append(String.format(Locale.US, "%.6f", p.lat)).append(',')
                        .append(String.format(Locale.US, "%.6f", p.lon)).append(',')
                        .append(Math.round(p.acc)).append(',')
                        .append(Math.round(p.speed * 3.6f)).append(',')
                        .append(p.tech).append(',').append(p.cgi).append(',')
                        .append(p.pci < 0 ? "" : p.pci).append(',')
                        .append(p.arfcn < 0 ? "" : p.arfcn).append(',')
                        .append(v(p.dbm)).append(',').append(v(p.q2)).append(',').append(v(p.q3)).append('\n');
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
        b.append("<name>Đo sóng CGI ").append(time(System.currentTimeMillis())).append("</name>\n");
        for (int lv = -1; lv <= 3; lv++) {
            String c = kmlColor(CellSnap.levelColor(lv));
            b.append("<Style id=\"l").append(lv + 1).append("\"><LineStyle><color>").append(c)
                    .append("</color><width>5</width></LineStyle><IconStyle><color>").append(c)
                    .append("</color><scale>0.5</scale><Icon><href>http://maps.google.com/mapfiles/kml/shapes/shaded_dot.png</href></Icon></IconStyle></Style>\n");
        }
        b.append("<Style id=\"out\"><LineStyle><color>ffafa39c</color><width>3</width></LineStyle></Style>\n");
        StringBuilder outLines = new StringBuilder();
        for (Seg s : segs) {
            if (!s.isZone()) {
                if (s.pts.size() < 2) continue;
                outLines.append("<Placemark><name>Ngoài vùng</name><styleUrl>#out</styleUrl><LineString><tessellate>1</tessellate><coordinates>");
                for (Pt p : s.pts) outLines.append(p.lon).append(',').append(p.lat).append(",0 ");
                outLines.append("</coordinates></LineString></Placemark>\n");
            }
        }
        if (outLines.length() > 0) b.append("<Folder><name>Đường đi ngoài vùng</name>\n").append(outLines).append("</Folder>\n");
        for (Seg s : segs) {
            if (!s.isZone()) continue;
            b.append("<Folder><name>Đoạn ").append(s.no).append(" - ").append(esc(s.target)).append("</name>\n");
            b.append("<description>Vào: ").append(time(s.start));
            if (s.end > 0) b.append(" | Ra: ").append(time(s.end)).append(" | Cell khi ra: ").append(esc(s.exitCell));
            b.append("</description>\n");
            // đường đi, tách theo mức sóng
            int i = 0;
            while (i < s.pts.size() - 1) {
                int lv = CellSnap.level(s.pts.get(i + 1).tech, s.pts.get(i + 1).dbm);
                StringBuilder coords = new StringBuilder();
                coords.append(s.pts.get(i).lon).append(',').append(s.pts.get(i).lat).append(",0 ");
                int j = i + 1;
                while (j < s.pts.size() && CellSnap.level(s.pts.get(j).tech, s.pts.get(j).dbm) == lv) {
                    coords.append(s.pts.get(j).lon).append(',').append(s.pts.get(j).lat).append(",0 ");
                    j++;
                }
                b.append("<Placemark><styleUrl>#l").append(lv + 1).append("</styleUrl><LineString><tessellate>1</tessellate><coordinates>")
                        .append(coords).append("</coordinates></LineString></Placemark>\n");
                i = j - 1;
                if (j >= s.pts.size()) break;
            }
            for (Pt p : s.pts) {
                int lv = CellSnap.level(p.tech, p.dbm);
                b.append("<Placemark><name></name><styleUrl>#l").append(lv + 1).append("</styleUrl><description>")
                        .append(time(p.t)).append(" | ").append(p.tech).append(' ').append(esc(p.cgi))
                        .append(" | ").append(v(p.dbm)).append(" dBm");
                if (p.q2 != Integer.MIN_VALUE) b.append(" | Q ").append(p.q2);
                if (p.q3 != Integer.MIN_VALUE) b.append(" | SINR ").append(p.q3);
                b.append("</description><Point><coordinates>").append(p.lon).append(',').append(p.lat)
                        .append(",0</coordinates></Point></Placemark>\n");
            }
            b.append("</Folder>\n");
        }
        b.append("</Document></kml>\n");
        return b.toString();
    }
}
