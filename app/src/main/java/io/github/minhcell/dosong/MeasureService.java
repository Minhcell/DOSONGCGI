package io.github.minhcell.dosong;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.telephony.CellInfo;
import android.telephony.TelephonyManager;

import java.util.ArrayList;
import java.util.List;

/** Dịch vụ chạy nền: đọc cell mỗi giây, so với CGI, rung, ghi đường đi. */
public class MeasureService extends Service {

    public static final String PREFS = "dosong";
    private static final String CH_RUN = "run", CH_ALERT = "alert";
    private static final int NID_RUN = 1;
    private static int alertId = 100;

    /** Trạng thái dùng chung để màn hình đọc. */
    public static class Live {
        public static boolean running;
        public static List<CellSnap> cells = new ArrayList<>();
        public static boolean inZone;
        public static CellSnap matchedCell;
        public static String matchedTarget = "";
        public static Location loc;
        public static String lastExit = "";
        public static long lastExitTime;
        public static long ticks;
        public static String netLabel = "";
    }

    public interface Listener { void onLive(); }
    public static Listener listener;

    private final Handler h = new Handler(Looper.getMainLooper());
    private TelephonyManager tm;
    private LocationManager lm;
    private Vibrator vib;
    private PowerManager.WakeLock wl;
    private ToneGenerator tone;
    private List<CgiTarget> targets = new ArrayList<>();
    private int missCount;
    private long lastPulse, lastRecT;
    private double lastRecLat, lastRecLon;
    private boolean vibrateContinuous = true, beep = true;
    private int exitDelay = 3;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!Live.running) return;
            readCells();
            h.postDelayed(this, 1000);
        }
    };

    private final LocationListener locL = new LocationListener() {
        @Override public void onLocationChanged(Location l) {
            Location cur = Live.loc;
            // ưu tiên GPS; chỉ dùng vị trí mạng khi GPS cũ hơn 10 giây
            if (cur != null && LocationManager.GPS_PROVIDER.equals(cur.getProvider())
                    && !LocationManager.GPS_PROVIDER.equals(l.getProvider())
                    && System.currentTimeMillis() - cur.getTime() < 10000) return;
            boolean useFilter = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("gpsFilter", true);
            Live.loc = useFilter ? filterStill(cur, l) : l;
        }
        @Override public void onStatusChanged(String p, int s, Bundle b) { }
        @Override public void onProviderEnabled(String p) { }
        @Override public void onProviderDisabled(String p) { }
    };

    /**
     * Lọc nhiễu GPS khi đứng yên: nếu đi chậm (< 3,6 km/h) và điểm mới chỉ lệch trong phạm vi
     * sai số (8–30 m) thì giữ nguyên vị trí cũ, không cho chấm vị trí và đường đi nhảy lung tung.
     * Chỉ thay điểm neo khi có điểm chính xác hơn hẳn.
     */
    private static Location filterStill(Location cur, Location l) {
        if (cur == null) return l;
        long now = System.currentTimeMillis();
        float accNew = l.hasAccuracy() ? l.getAccuracy() : 50f;
        float accCur = cur.hasAccuracy() ? cur.getAccuracy() : 50f;
        // bỏ điểm quá kém khi đang có điểm tốt còn mới
        if (accNew > 50f && accCur <= 50f && now - cur.getTime() < 15000) return cur;
        float[] d = new float[1];
        Location.distanceBetween(cur.getLatitude(), cur.getLongitude(), l.getLatitude(), l.getLongitude(), d);
        boolean slow = !l.hasSpeed() || l.getSpeed() < 1.0f;
        float thr = Math.max(8f, Math.min(30f, Math.max(accNew, accCur)));
        if (slow && d[0] < thr) {
            if (accNew < accCur * 0.6f) return l;          // điểm mới chính xác hơn hẳn: dời neo
            Location keep = new Location(cur);             // giữ vị trí, cập nhật thời gian
            keep.setTime(l.getTime());
            keep.setElapsedRealtimeNanos(l.getElapsedRealtimeNanos());
            keep.setSpeed(0f);
            return keep;
        }
        return l;
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        tm = (TelephonyManager) getSystemService(Context.TELEPHONY_SERVICE);
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        vib = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel c1 = new NotificationChannel(CH_RUN, "Đang đo sóng", NotificationManager.IMPORTANCE_LOW);
        NotificationChannel c2 = new NotificationChannel(CH_ALERT, "Báo vào/ra vùng CGI", NotificationManager.IMPORTANCE_HIGH);
        c2.enableVibration(true);
        nm.createNotificationChannel(c1);
        nm.createNotificationChannel(c2);
        try { tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90); } catch (Exception e) { tone = null; }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) {
            stopMeasure();
            return START_NOT_STICKY;
        }
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        targets = CgiTarget.parseAll(sp.getString("cgi", ""), sp.getInt("mnc", 4));
        vibrateContinuous = sp.getBoolean("vibCont", true);
        beep = sp.getBoolean("beep", true);
        exitDelay = Math.max(1, sp.getInt("exitDelay", 3));

        Notification n = buildRunNotif("Đang đo… chưa trùng CGI");
        if (Build.VERSION.SDK_INT >= 29) startForeground(NID_RUN, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        else startForeground(NID_RUN, n);

        if (!Live.running) {
            Live.running = true;
            Live.inZone = false;
            Live.matchedCell = null;
            Live.lastExit = "";
            missCount = 0;
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dosong:measure");
            wl.acquire(12 * 3600 * 1000L);
            startLocation();
            NetType.start(this, tm);
            TrackStore.get(this).startSeg("", "", System.currentTimeMillis());
            h.post(tick);
        }
        fire();
        return START_STICKY;
    }

    private boolean hasLoc() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void startLocation() {
        if (!hasLoc() || lm == null) return;
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER))
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, locL, Looper.getMainLooper());
        } catch (Exception ignored) { }
        try {
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000, 0, locL, Looper.getMainLooper());
        } catch (Exception ignored) { }
        try {
            Location l = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (l != null) Live.loc = l;
        } catch (Exception ignored) { }
    }

    private void stopMeasure() {
        long now = System.currentTimeMillis();
        TrackStore.get(this).endSeg("(dừng đo)", now);
        Live.running = false;
        Live.inZone = false;
        Live.matchedCell = null;
        h.removeCallbacks(tick);
        try { lm.removeUpdates(locL); } catch (Exception ignored) { }
        NetType.stop(tm);
        if (wl != null && wl.isHeld()) wl.release();
        stopForeground(true);
        stopSelf();
        fire();
    }

    @Override
    public void onDestroy() {
        h.removeCallbacks(tick);
        NetType.stop(tm);
        try { lm.removeUpdates(locL); } catch (Exception ignored) { }
        if (wl != null && wl.isHeld()) wl.release();
        if (tone != null) tone.release();
        if (Live.running) {
            TrackStore.get(this).endSeg("(dừng đo)", System.currentTimeMillis());
            Live.running = false;
            Live.inZone = false;
        }
        fire();
        super.onDestroy();
    }

    private void readCells() {
        if (tm == null || !hasLoc()) { onCells(null); return; }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                tm.requestCellInfoUpdate(getMainExecutor(), new TelephonyManager.CellInfoCallback() {
                    @Override public void onCellInfo(List<CellInfo> list) { onCells(list); }
                    @Override public void onError(int errorCode, Throwable detail) {
                        try { onCells(tm.getAllCellInfo()); } catch (SecurityException e) { onCells(null); }
                    }
                });
            } else {
                onCells(tm.getAllCellInfo());
            }
        } catch (SecurityException e) {
            onCells(null);
        } catch (Exception e) {
            try { onCells(tm.getAllCellInfo()); } catch (Exception e2) { onCells(null); }
        }
    }

    private void onCells(List<CellInfo> list) {
        if (!Live.running) return;
        Live.ticks++;
        List<CellSnap> snaps = CellSnap.fromList(list);
        Live.cells = snaps;
        long now = System.currentTimeMillis();
        NetType.poll(tm);
        CellSnap serving0 = null;
        for (CellSnap c : snaps) if (c.registered) { serving0 = c; break; }
        Live.netLabel = NetType.label(serving0, snaps);

        CellSnap hit = null;
        CgiTarget hitT = null;
        for (CellSnap c : snaps) {
            if (!c.registered) continue;
            for (CgiTarget t : targets) {
                if (t.matches(c)) { hit = c; hitT = t; break; }
            }
            if (hit != null) break;
        }

        TrackStore store = TrackStore.get(this);
        if (hit != null) {
            missCount = 0;
            if (!Live.inZone) {
                Live.inZone = true;
                Live.matchedTarget = hitT.label();
                store.startSeg(Live.matchedTarget, hit.display(), now);
                lastRecT = 0;
                vibrate(new long[]{0, 900}, true);
                if (beep && tone != null) tone.startTone(ToneGenerator.TONE_PROP_ACK, 300);
                alert("ĐANG TRONG VÙNG ĐO", "Trùng " + Live.matchedTarget + " • " + Live.netLabel + " " + hit.signalText());
                lastPulse = now;
            } else if (vibrateContinuous && now - lastPulse >= pulseGap(hit)) {
                vibrate(new long[]{0, 250}, false);
                lastPulse = now;
            }
            Live.matchedCell = hit;
            record(hit, now, true);
            updateRunNotif("TRONG VÙNG • " + Live.netLabel + " • " + Live.matchedTarget + " • " + hit.signalText());
        } else {
            if (Live.inZone) {
                missCount++;
                if (missCount >= exitDelay) {
                    Live.inZone = false;
                    CellSnap serving = null;
                    for (CellSnap c : snaps) if (c.registered) { serving = c; break; }
                    String exitCell = serving == null ? "mất sóng / không đọc được cell"
                            : Live.netLabel + " • " + serving.shortText() + " (" + serving.signalText() + ")";
                    String tgt = Live.matchedTarget;
                    store.endSeg(exitCell, now);
                    store.startSeg("", "", now);
                    Live.lastExit = tgt + " KHÔNG CÒN TRÙNG\nCell hiện tại: " + exitCell;
                    Live.lastExitTime = now;
                    Live.matchedCell = null;
                    vibrate(new long[]{0, 200, 150, 200, 150, 200, 150, 600}, true);
                    if (beep && tone != null) tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 900);
                    alert("RA KHỎI VÙNG ĐO", tgt + " không còn trùng. Cell hiện tại: " + exitCell);
                }
            }
            if (Live.inZone) { // đang chờ xác nhận ra vùng: vẫn ghi để không đứt quãng
                CellSnap sv = null;
                for (CellSnap c : snaps) if (c.registered) { sv = c; break; }
                record(sv, now, false);
            }
            if (!Live.inZone) {
                CellSnap serving = null;
                for (CellSnap c : snaps) if (c.registered) { serving = c; break; }
                record(serving, now, false);
                updateRunNotif("Ngoài vùng • " + Live.netLabel + " • " + (serving == null ? "chưa đọc được cell" : serving.shortText() + " " + serving.signalText()));
            }
        }
        fire();
    }

    /** Nhịp rung trong vùng theo tín hiệu: mạnh rung dày, trung bình thưa hơn, yếu thưa nhất. */
    private long pulseGap(CellSnap c) {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        switch (CellSnap.level(c.tech, c.dbm)) {
            case 0: return sp.getInt("gapS", 2) * 1000L;   // mạnh
            case 1: return sp.getInt("gapM", 5) * 1000L;   // trung bình
            default: return sp.getInt("gapW", 10) * 1000L; // yếu / không đọc được sóng
        }
    }

    private void record(CellSnap c, long now, boolean match) {
        Location l = Live.loc;
        if (l == null) return;
        TrackStore st = TrackStore.get(this);
        if (st.current() == null) { // vết vừa bị xóa khi đang đo
            st.startSeg(Live.inZone ? Live.matchedTarget : "", c == null ? "" : c.cgi(), now);
            lastRecT = 0;
        }
        if (now - l.getTime() > 15000) return; // vị trí quá cũ
        float[] d = new float[1];
        if (lastRecT > 0) {
            Location.distanceBetween(lastRecLat, lastRecLon, l.getLatitude(), l.getLongitude(), d);
            if (d[0] < 3 && now - lastRecT < 5000) return;
        }
        TrackStore.Pt p = new TrackStore.Pt();
        p.t = now;
        p.lat = l.getLatitude();
        p.lon = l.getLongitude();
        p.acc = l.hasAccuracy() ? l.getAccuracy() : 0;
        p.speed = l.hasSpeed() ? l.getSpeed() : 0;
        p.match = match;
        if (c != null) {
            p.dbm = c.dbm; p.q2 = c.q2; p.q3 = c.q3;
            p.pci = c.pci; p.arfcn = c.arfcn;
            p.tech = c.tech; p.cgi = c.cgi();
        }
        TrackStore.get(this).addPt(p);
        lastRecT = now;
        lastRecLat = p.lat;
        lastRecLon = p.lon;
    }

    private void vibrate(long[] pattern, boolean strong) {
        if (vib == null || !vib.hasVibrator()) return;
        try {
            int[] amp = new int[pattern.length];
            for (int i = 0; i < amp.length; i++) amp[i] = (i % 2 == 0) ? 0 : (strong ? 255 : 180);
            if (vib.hasAmplitudeControl()) vib.vibrate(VibrationEffect.createWaveform(pattern, amp, -1));
            else vib.vibrate(VibrationEffect.createWaveform(pattern, -1));
        } catch (Exception ignored) { }
    }

    private PendingIntent openApp() {
        Intent i = new Intent(this, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification buildRunNotif(String text) {
        Intent stop = new Intent(this, MeasureService.class).setAction("stop");
        PendingIntent ps = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CH_RUN)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("Đo Sóng CGI")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openApp())
                .addAction(new Notification.Action.Builder(null, "DỪNG ĐO", ps).build())
                .build();
    }

    private void updateRunNotif(String text) {
        try { getSystemService(NotificationManager.class).notify(NID_RUN, buildRunNotif(text)); } catch (Exception ignored) { }
    }

    private void alert(String title, String text) {
        try {
            Notification.Builder nb = new Notification.Builder(this, CH_ALERT);
            if (title.startsWith("RA KHỎI")) nb.setTimeoutAfter(3000);
            Notification n = nb
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setAutoCancel(true)
                    .setContentIntent(openApp())
                    .build();
            getSystemService(NotificationManager.class).notify(alertId++, n);
        } catch (Exception ignored) { }
    }

    private void fire() {
        Listener l = listener;
        if (l != null) l.onLive();
    }
}
