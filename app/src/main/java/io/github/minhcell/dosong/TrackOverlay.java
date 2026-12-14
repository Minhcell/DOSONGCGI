package io.github.minhcell.dosong;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Point;
import android.location.Location;
import android.view.MotionEvent;

import org.osmdroid.util.GeoPoint;
import org.osmdroid.util.TileSystem;
import org.osmdroid.views.MapView;
import org.osmdroid.views.Projection;
import org.osmdroid.views.overlay.Overlay;

import java.util.List;

/** Vẽ các đoạn đường trùng CGI (màu theo mức sóng), điểm vào/ra vùng và vị trí hiện tại. */
public class TrackOverlay extends Overlay {
    private final TrackStore store;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Point a = new Point(), b = new Point();
    private final float dp;

    public interface TapListener { void onTapPoint(TrackStore.Seg seg, TrackStore.Pt pt); }
    public TapListener tapListener;
    public TrackStore.Pt selected;
    private int selectedOff;
    private final Paint casing = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** SIM 2 vẽ lệch nhẹ để không đè lên đường SIM 1. */
    private int off(TrackStore.Seg sg) { return sg.sim == 2 ? Math.round(5 * dp) : 0; }

    public TrackOverlay(TrackStore store, float density) {
        this.store = store;
        this.dp = density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeWidth(5 * dp);
        casing.setStyle(Paint.Style.STROKE);
        casing.setStrokeCap(Paint.Cap.ROUND);
        casing.setStrokeWidth(9 * dp);
        casing.setColor(0xFF2563EB);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(2 * dp);
        ring.setColor(0xFFFFFFFF);
        txt.setColor(0xFF111827);
        txt.setTextSize(11 * dp);
        txt.setFakeBoldText(true);
    }

    /** Chạm vào bản đồ: chọn điểm đo gần nhất (trong 28dp) và báo cho màn hình. */
    @Override
    public boolean onSingleTapConfirmed(MotionEvent e, MapView mv) {
        if (tapListener == null) return false;
        Projection pj = mv.getProjection();
        float best = 28 * dp * 28 * dp;
        TrackStore.Seg bs = null;
        TrackStore.Pt bp = null;
        for (TrackStore.Seg sg : store.segs) {
            int o = off(sg);
            for (TrackStore.Pt p : sg.pts) {
                pj.toPixels(new GeoPoint(p.lat, p.lon), a);
                a.offset(o, o);
                float dx = a.x - e.getX(), dy = a.y - e.getY();
                float d = dx * dx + dy * dy;
                // ưu tiên điểm trong vùng khi trùng vị trí
                if (d < best || (d == best && sg.isZone())) { best = d; bs = sg; bp = p; }
            }
        }
        if (bp == null) return false;
        selected = bp;
        selectedOff = off(bs);
        mv.invalidate();
        tapListener.onTapPoint(bs, bp);
        return true;
    }

    @Override
    public void draw(Canvas c, MapView mv, boolean shadow) {
        if (shadow) return;
        Projection pj = mv.getProjection();
        List<TrackStore.Seg> segs = store.segs;
        for (int s = 0; s < segs.size(); s++) {
            TrackStore.Seg sg = segs.get(s);
            List<TrackStore.Pt> pts = sg.pts;
            if (pts.isEmpty()) continue;
            int o = off(sg);
            boolean zone = sg.isZone();
            if (zone && sg.sim == 2 && pts.size() > 1) { // viền xanh dương cho SIM 2
                pj.toPixels(new GeoPoint(pts.get(0).lat, pts.get(0).lon), a);
                a.offset(o, o);
                for (int i = 1; i < pts.size(); i++) {
                    pj.toPixels(new GeoPoint(pts.get(i).lat, pts.get(i).lon), b);
                    b.offset(o, o);
                    c.drawLine(a.x, a.y, b.x, b.y, casing);
                    a.set(b.x, b.y);
                }
            }
            pj.toPixels(new GeoPoint(pts.get(0).lat, pts.get(0).lon), a);
            a.offset(o, o);
            int sx = a.x, sy = a.y;
            line.setStrokeWidth((zone ? 5 : 3) * dp);
            for (int i = 1; i < pts.size(); i++) {
                TrackStore.Pt p = pts.get(i);
                pj.toPixels(new GeoPoint(p.lat, p.lon), b);
                b.offset(o, o);
                line.setColor(zone ? CellSnap.levelColor(CellSnap.level(p.tech, p.dbm)) : 0xFF9CA3AF);
                c.drawLine(a.x, a.y, b.x, b.y, line);
                a.set(b.x, b.y);
            }
            if (!zone) continue;
            // điểm vào vùng: xanh; điểm ra vùng: đỏ
            dot.setColor(0xFF2563EB);
            c.drawCircle(sx, sy, 7 * dp, dot);
            c.drawCircle(sx, sy, 7 * dp, ring);
            String pre = sg.sim == 2 ? "S2-" : "";
            c.drawText(pre + "V" + sg.no, sx + 9 * dp, sy - 6 * dp, txt);
            if (!sg.open()) {
                dot.setColor(0xFFDC2626);
                c.drawCircle(a.x, a.y, 7 * dp, dot);
                c.drawCircle(a.x, a.y, 7 * dp, ring);
                c.drawText(pre + "R" + sg.no, a.x + 9 * dp, a.y - 6 * dp, txt);
            }
        }
        if (selected != null) {
            pj.toPixels(new GeoPoint(selected.lat, selected.lon), a);
            a.offset(selectedOff, selectedOff);
            dot.setColor(0xFF111827);
            c.drawCircle(a.x, a.y, 8 * dp, dot);
            c.drawCircle(a.x, a.y, 8 * dp, ring);
        }
        Location l = MeasureService.Live.loc;
        if (l != null) {
            pj.toPixels(new GeoPoint(l.getLatitude(), l.getLongitude()), a);
            float accPx = 0;
            if (l.hasAccuracy()) {
                double res = TileSystem.GroundResolution(l.getLatitude(), mv.getZoomLevelDouble());
                if (res > 0) accPx = (float) (l.getAccuracy() / res);
            }
            if (accPx > 8 * dp) {
                dot.setColor(0x302563EB);
                c.drawCircle(a.x, a.y, accPx, dot);
            }
            dot.setColor(MeasureService.Live.inZone ? 0xFF16A34A : 0xFF2563EB);
            c.drawCircle(a.x, a.y, 9 * dp, dot);
            c.drawCircle(a.x, a.y, 9 * dp, ring);
        }
    }
}
