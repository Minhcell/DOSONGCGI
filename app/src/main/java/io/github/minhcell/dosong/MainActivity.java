package io.github.minhcell.dosong;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.Spinner;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.osmdroid.config.Configuration;
import org.osmdroid.config.IConfigurationProvider;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;

import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements MeasureService.Listener {

    private static final int REQ_PERM = 1, REQ_PERM_CELL = 2, REQ_PERM_SIM = 3, REQ_KML = 11, REQ_CSV = 12;

    private SharedPreferences sp;
    private EditText etCgi;
    private Spinner spNet, spSim;
    private static final String[] SIM_NAMES = {"Cả 2 SIM", "SIM 1", "SIM 2"};
    private static final String[] NET_NAMES = {"Viettel", "MobiFone", "VinaPhone", "Vietnamobile", "Gmobile", "Mọi nhà mạng"};
    private static final int[] NET_MNC = {4, 1, 2, 5, 7, -1};
    private Button btnStart, btnClear;
    private TextView tvStatus, tvInfo;
    private CheckBox cbVib, cbBeep, cbGps;
    private MapView map;
    private TrackOverlay overlay;
    private boolean follow = true, firstFix = true;
    private long shownExit;
    private AlertDialog exitDlg;
    private float dp;

    private int px(float v) { return Math.round(v * dp); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        sp = getSharedPreferences(MeasureService.PREFS, MODE_PRIVATE);

        IConfigurationProvider conf = Configuration.getInstance();
        conf.load(this, getSharedPreferences("osm", MODE_PRIVATE));
        conf.setUserAgentValue("DoSongCGI/1.0 (" + getPackageName() + ")");
        File base = new File(getFilesDir(), "osmdroid");
        conf.setOsmdroidBasePath(base);
        conf.setOsmdroidTileCache(new File(base, "tiles"));

        getWindow().setStatusBarColor(0xFF0F3D5E);
        if (!Activation.isActivated(this)) {
            setContentView(buildLockUi());
            return;
        }
        openMain();
    }

    private boolean uiReady;

    private void openMain() {
        setContentView(buildUi());
        uiReady = true;
        // mở app: ô nhà mạng khớp lại với SIM đang chọn (nếu đã có quyền, không hỏi lúc mở)
        if (!MeasureService.Live.running && sp.getInt("simSel", 0) != 0 && SimMap.hasPhonePerm(this))
            spNet.post(() -> syncCarrierToSim(sp.getInt("simSel", 0), false));
        shownExit = MeasureService.Live.lastExitTime;
    }

    // ---------------- màn hình kích hoạt (giống app Gọi Ẩn) ----------------

    private View buildLockUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0F3D5E);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(px(24), px(48), px(24), px(24));

        TextView t = new TextView(this);
        boolean expired = Activation.wasExpired(this);
        t.setText(expired ? "⏰ Hết hạn sử dụng" : "🔒 Kích hoạt ứng dụng");
        t.setTextColor(Color.WHITE);
        t.setTextSize(22);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        root.addView(t);

        TextView n = new TextView(this);
        n.setText(expired
                ? "Thời hạn dùng app đã hết. Gửi MÃ MÁY MỚI bên dưới cho người quản lý để nhận mã gia hạn. Dữ liệu đo vẫn được giữ nguyên."
                : "Ứng dụng cần được kích hoạt trước khi dùng. Gửi mã máy bên dưới cho người quản lý để nhận mã mở khóa.");
        n.setTextColor(0xFFCBD5E1);
        n.setTextSize(14);
        n.setGravity(Gravity.CENTER);
        n.setPadding(0, px(12), 0, px(16));
        root.addView(n);

        TextView lb = new TextView(this);
        lb.setText("Mã máy của bạn");
        lb.setTextColor(0xFF94A3B8);
        lb.setTextSize(13);
        root.addView(lb);

        final String code = Activation.deviceCodeShow(this);
        TextView tvCode = new TextView(this);
        tvCode.setText(code);
        tvCode.setTextColor(Color.WHITE);
        tvCode.setTextSize(20);
        tvCode.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvCode.setGravity(Gravity.CENTER);
        tvCode.setPadding(px(8), px(12), px(8), px(12));
        tvCode.setBackground(round(0xFF16324A, 0xFF22C55E));
        tvCode.setTextIsSelectable(true);
        root.addView(tvCode, new LinearLayout.LayoutParams(-1, -2));

        Button cp = smallBtn("📋 Sao chép mã máy");
        cp.setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Ma may", code.replace("-", "")));
            Toast.makeText(this, "Đã sao chép mã máy", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams lpCp = new LinearLayout.LayoutParams(-1, px(42));
        lpCp.topMargin = px(8);
        root.addView(cp, lpCp);

        final EditText in = new EditText(this);
        in.setHint("Dán mã chạy app (hex)");
        in.setTextSize(14);
        in.setTypeface(Typeface.MONOSPACE);
        in.setBackground(round(Color.WHITE, 0xFFCDD4DA));
        in.setPadding(px(10), px(10), px(10), px(10));
        in.setMinLines(3);
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        LinearLayout.LayoutParams lpIn = new LinearLayout.LayoutParams(-1, -2);
        lpIn.topMargin = px(24);
        root.addView(in, lpIn);

        Button ok = new Button(this);
        ok.setText("Mở khóa");
        ok.setTextColor(Color.WHITE);
        ok.setTypeface(Typeface.DEFAULT_BOLD);
        ok.setBackground(round(0xFF22C55E, 0));
        ok.setOnClickListener(v -> {
            String val = in.getText().toString();
            if (val.trim().isEmpty()) { Toast.makeText(this, "Nhập mã mở khóa", Toast.LENGTH_SHORT).show(); return; }
            if (Activation.tryActivate(this, val)) {
                long mins = Activation.currentMinutes(this);
                Toast.makeText(this, mins == 0 ? "Mở khóa thành công • Vĩnh viễn"
                        : "Mở khóa thành công • Thời hạn " + Activation.durationText(mins * 60000L) + ", tính từ bây giờ", Toast.LENGTH_LONG).show();
                openMain();
                map.onResume();
                MeasureService.listener = this;
                refresh();
                tvStatus.postDelayed(expiryCheck, 5000);
            } else {
                Toast.makeText(this, "Mã mở khóa không đúng hoặc không phải của máy này", Toast.LENGTH_LONG).show();
            }
        });
        LinearLayout.LayoutParams lpOk = new LinearLayout.LayoutParams(-1, px(48));
        lpOk.topMargin = px(12);
        root.addView(ok, lpOk);

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(0xFF0F3D5E);
        sv.addView(root);
        return sv;
    }

    // ---------------- giao diện ----------------

    private GradientDrawable round(int color, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(px(8));
        if (stroke != 0) g.setStroke(px(1), stroke);
        return g;
    }

    private Button smallBtn(String t) {
        Button bt = new Button(this);
        bt.setText(t);
        bt.setAllCaps(false);
        bt.setTextSize(13);
        bt.setTextColor(0xFF243141);
        bt.setBackground(round(0xFFE6E9EC, 0xFFCDD4DA));
        bt.setPadding(px(6), 0, px(6), 0);
        bt.setMinHeight(0);
        bt.setMinimumHeight(0);
        bt.setMinWidth(0);
        bt.setMinimumWidth(0);
        return bt;
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF3F4F6);
        root.setPadding(px(8), px(8), px(8), px(8));

        // tiêu đề
        TextView title = new TextView(this);
        title.setText("ĐO SÓNG CGI");
        title.setTextColor(0xFF0F3D5E);
        title.setTextSize(14);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout r0 = new LinearLayout(this);
        r0.setOrientation(LinearLayout.HORIZONTAL);
        r0.setGravity(Gravity.CENTER_VERTICAL);
        r0.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button myCell = smallBtn("📶 Cell");
        myCell.setOnClickListener(v -> showMyCell());
        LinearLayout.LayoutParams lpMy = new LinearLayout.LayoutParams(-2, px(34));
        lpMy.rightMargin = px(6);
        r0.addView(myCell, lpMy);
        TextView lbNet = new TextView(this);
        lbNet.setText("Nhà mạng ");
        lbNet.setTextSize(13);
        lbNet.setTextColor(0xFF243141);
        spNet = new Spinner(this);
        ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, NET_NAMES);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spNet.setAdapter(ad);
        spNet.setBackground(round(0xFFE6E9EC, 0xFFCDD4DA));
        int savedMnc = sp.getInt("mnc", 4);
        for (int i = 0; i < NET_MNC.length; i++) if (NET_MNC[i] == savedMnc) spNet.setSelection(i);
        spNet.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                int m = NET_MNC[pos];
                if (sp.getInt("mnc", 4) == m) return; // do app tự đặt, không phải người dùng chọn
                sp.edit().putInt("mnc", m).apply();
                autoSimForCarrier(m);
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        // chọn SIM đo: cả 2 / SIM 1 / SIM 2
        spSim = new Spinner(this);
        ArrayAdapter<String> adSim = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, SIM_NAMES);
        adSim.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spSim.setAdapter(adSim);
        spSim.setBackground(round(0xFFE6E9EC, 0xFFCDD4DA));
        spSim.setSelection(Math.max(0, Math.min(2, sp.getInt("simSel", 0))));
        spSim.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (sp.getInt("simSel", 0) != pos) {
                    sp.edit().putInt("simSel", pos).apply();
                    syncCarrierToSim(pos, true);
                }
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        LinearLayout.LayoutParams lpSim = new LinearLayout.LayoutParams(-2, px(36));
        lpSim.rightMargin = px(4);
        r0.addView(spSim, lpSim);
        r0.addView(spNet, new LinearLayout.LayoutParams(-2, px(36)));
        root.addView(r0, new LinearLayout.LayoutParams(-1, -2));

        // dòng nhập CGI + nút bắt đầu
        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        etCgi = new EditText(this);
        etCgi.setHint("LAC-Cell, mỗi dòng 1 cell (VD 65002-564365)");
        etCgi.setTextSize(14);
        etCgi.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etCgi.setMaxLines(3);
        etCgi.setMinLines(1);
        etCgi.setBackground(round(Color.WHITE, 0xFFCDD4DA));
        etCgi.setPadding(px(8), px(6), px(8), px(6));
        etCgi.setText(sp.getString("cgi", ""));
        r1.addView(etCgi, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        btnClear = smallBtn("✕");
        btnClear.setTextSize(16);
        btnClear.setOnClickListener(v -> {
            etCgi.setText("");
            sp.edit().putString("cgi", "").apply();
            etCgi.requestFocus();
            android.view.inputmethod.InputMethodManager im =
                    (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.showSoftInput(etCgi, 0);
        });
        LinearLayout.LayoutParams lpC = new LinearLayout.LayoutParams(px(40), px(44));
        lpC.leftMargin = px(4);
        r1.addView(btnClear, lpC);
        btnStart = new Button(this);
        btnStart.setTextSize(14);
        btnStart.setTypeface(Typeface.DEFAULT_BOLD);
        btnStart.setTextColor(Color.WHITE);
        btnStart.setAllCaps(false);
        btnStart.setOnClickListener(v -> toggle());
        LinearLayout.LayoutParams lpS = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, px(44));
        lpS.leftMargin = px(6);
        r1.addView(btnStart, lpS);
        root.addView(r1, new LinearLayout.LayoutParams(-1, -2));

        // tùy chọn
        LinearLayout r2 = new LinearLayout(this);
        r2.setOrientation(LinearLayout.HORIZONTAL);
        r2.setGravity(Gravity.CENTER_VERTICAL);
        cbVib = new CheckBox(this);
        cbVib.setText("Rung liên tục");
        cbVib.setTextSize(13);
        cbVib.setChecked(sp.getBoolean("vibCont", true));
        cbVib.setOnCheckedChangeListener((v, c) -> sp.edit().putBoolean("vibCont", c).apply());
        cbBeep = new CheckBox(this);
        cbBeep.setText("Âm báo");
        cbBeep.setTextSize(13);
        cbBeep.setChecked(sp.getBoolean("beep", true));
        cbBeep.setOnCheckedChangeListener((v, c) -> sp.edit().putBoolean("beep", c).apply());
        cbGps = new CheckBox(this);
        cbGps.setText("Lọc GPS");
        cbGps.setTextSize(13);
        cbGps.setChecked(sp.getBoolean("gpsFilter", true));
        cbGps.setOnCheckedChangeListener((v, c) -> {
            sp.edit().putBoolean("gpsFilter", c).apply();
            Toast.makeText(this, c ? "Bật lọc nhiễu GPS khi đứng yên" : "Tắt lọc: dùng vị trí GPS gốc", Toast.LENGTH_SHORT).show();
        });
        r2.addView(cbVib);
        r2.addView(cbBeep);
        r2.addView(cbGps);
        View sp1 = new View(this);
        r2.addView(sp1, new LinearLayout.LayoutParams(0, 1, 1));
        Button help = smallBtn(" ⚙ ");
        help.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setItems(new String[]{"Chỉnh nhịp rung", "Hướng dẫn", "⏳ Thời hạn: " + timeLeftText()}, (d, w) -> {
                    if (w == 0) showPulseSettings();
                    else if (w == 1) showHelp();
                    else showExpiry();
                })
                .show());
        r2.addView(help, new LinearLayout.LayoutParams(-2, px(32)));
        root.addView(r2);

        // trạng thái
        tvStatus = new TextView(this);
        tvStatus.setTextSize(17);
        tvStatus.setTypeface(Typeface.DEFAULT_BOLD);
        tvStatus.setGravity(Gravity.CENTER);
        tvStatus.setTextColor(Color.WHITE);
        tvStatus.setPadding(px(6), px(8), px(6), px(8));
        LinearLayout.LayoutParams lpSt = new LinearLayout.LayoutParams(-1, -2);
        lpSt.topMargin = px(4);
        root.addView(tvStatus, lpSt);

        // thông tin cell
        tvInfo = new TextView(this);
        tvInfo.setTextSize(12);
        tvInfo.setTypeface(Typeface.MONOSPACE);
        tvInfo.setTextColor(0xFF111827);
        tvInfo.setBackground(round(Color.WHITE, 0xFFCDD4DA));
        tvInfo.setPadding(px(8), px(6), px(8), px(6));
        LinearLayout.LayoutParams lpI = new LinearLayout.LayoutParams(-1, -2);
        lpI.topMargin = px(4);
        root.addView(tvInfo, lpI);

        // bản đồ
        FrameLayout fr = new FrameLayout(this);
        map = new MapView(this);
        map.setTileSource(TileSourceFactory.MAPNIK);
        map.setMultiTouchControls(true);
        map.setTilesScaledToDpi(true);
        map.getController().setZoom(6.0);
        map.getController().setCenter(new GeoPoint(16.0, 106.5));
        overlay = new TrackOverlay(TrackStore.get(this), dp);
        overlay.tapListener = this::showPoint;
        map.getOverlays().add(overlay);
        map.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_MOVE) follow = false;
            return false;
        });
        fr.addView(map, new FrameLayout.LayoutParams(-1, -1));
        Button me = smallBtn("◎ Vị trí");
        me.setOnClickListener(v -> { follow = true; centerMe(true); });
        FrameLayout.LayoutParams lpMe = new FrameLayout.LayoutParams(-2, px(34), Gravity.TOP | Gravity.END);
        lpMe.setMargins(px(6), px(6), px(6), px(6));
        fr.addView(me, lpMe);
        TextView legend = new TextView(this);
        legend.setText(" ■ Mạnh  ■ Trung bình  ■ Yếu  ━ Ngoài vùng  ● Vào  ● Ra  ▬ viền: SIM 2 ");
        legend.setTextSize(10);
        legend.setBackgroundColor(0xCCFFFFFF);
        android.text.SpannableString ss = new android.text.SpannableString(legend.getText());
        int[] cols = {CellSnap.levelColor(0), CellSnap.levelColor(1), CellSnap.levelColor(2), 0xFF9CA3AF, 0xFF2563EB, 0xFFDC2626, 0xFF2563EB};
        String s = legend.getText().toString();
        int ci = 0;
        for (int idx = 0; idx < s.length() && ci < cols.length; idx++) {
            char ch = s.charAt(idx);
            if (ch == '■' || ch == '━' || ch == '●' || ch == '▬') {
                ss.setSpan(new android.text.style.ForegroundColorSpan(cols[ci++]), idx, idx + 1, 0);
            }
        }
        legend.setText(ss);
        FrameLayout.LayoutParams lpL = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        lpL.setMargins(px(4), px(4), px(4), px(4));
        fr.addView(legend, lpL);
        LinearLayout.LayoutParams lpM = new LinearLayout.LayoutParams(-1, 0, 1);
        lpM.topMargin = px(4);
        root.addView(fr, lpM);

        // nút dưới
        LinearLayout r3 = new LinearLayout(this);
        r3.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {"Nhật ký", "Xuất KML", "Xuất CSV", "Xóa vết"};
        for (int i = 0; i < names.length; i++) {
            Button bt = smallBtn(names[i]);
            final int k = i;
            bt.setOnClickListener(v -> bottom(k));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, px(38), 1);
            if (i > 0) lp.leftMargin = px(4);
            r3.addView(bt, lp);
        }
        LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(-1, -2);
        lp3.topMargin = px(6);
        root.addView(r3, lp3);
        return root;
    }

    private void bottom(int k) {
        TrackStore st = TrackStore.get(this);
        switch (k) {
            case 0: showLog(); break;
            case 1:
                if (st.matchedCount() == 0) { Toast.makeText(this, "Chưa có điểm trùng cell để xuất", Toast.LENGTH_SHORT).show(); return; }
                new AlertDialog.Builder(this).setTitle("Xuất KML")
                        .setItems(new String[]{"Mở bằng Google Earth", "Lưu file KML vào máy"}, (d, w) -> {
                            if (w == 0) openEarth(); else saveDoc(1);
                        }).show();
                break;
            case 2:
                saveDoc(2);
                break;
            case 3:
                confirmClear();
                break;
        }
    }

    private void saveDoc(int k) {
        TrackStore st = TrackStore.get(this);
        if (st.matchedCount() == 0) { Toast.makeText(this, "Chưa có điểm trùng cell để xuất", Toast.LENGTH_SHORT).show(); return; }
        {
                String stamp = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                if (k == 1) { i.setType("application/vnd.google-earth.kml+xml"); i.putExtra(Intent.EXTRA_TITLE, "DoSong_" + stamp + ".kml"); }
                else { i.setType("text/csv"); i.putExtra(Intent.EXTRA_TITLE, "DoSong_" + stamp + ".csv"); }
                try { startActivityForResult(i, k == 1 ? REQ_KML : REQ_CSV); }
                catch (Exception e) { Toast.makeText(this, "Máy không hỗ trợ lưu file", Toast.LENGTH_SHORT).show(); }
        }
    }

    private void openEarth() {
        try {
            File dir = new File(getCacheDir(), "kml");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File[] old = dir.listFiles();
            if (old != null) for (File f : old) //noinspection ResultOfMethodCallIgnored
                f.delete();
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            File f = new File(dir, "DoSong_" + stamp + ".kml");
            try (OutputStream os = new java.io.FileOutputStream(f)) {
                os.write(TrackStore.get(this).toKml().getBytes(StandardCharsets.UTF_8));
            }
            Uri u = KmlProvider.uriFor(f);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, "application/vnd.google-earth.kml+xml");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.setPackage("com.google.earth");
            try {
                startActivity(i);
            } catch (android.content.ActivityNotFoundException e) {
                i.setPackage(null);
                try {
                    startActivity(Intent.createChooser(i, "Mở file KML bằng"));
                } catch (Exception e2) {
                    askInstallEarth();
                }
            }
        } catch (Exception e) {
            Toast.makeText(this, "Lỗi mở KML: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void askInstallEarth() {
        new AlertDialog.Builder(this).setTitle("Chưa có Google Earth")
                .setMessage("Cài Google Earth từ CH Play để xem file KML.")
                .setPositiveButton("Mở CH Play", (d, w) -> {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.earth"))); }
                    catch (Exception e) { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.google.earth"))); }
                })
                .setNegativeButton("Đóng", null).show();
    }

    // ---------------- Cell máy: hiện CGI cell đang phục vụ ----------------

    private void showMyCell() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            List<String> need = new ArrayList<>();
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.READ_PHONE_STATE);
            requestPermissions(need.toArray(new String[0]), REQ_PERM_CELL);
            return;
        }
        // đang đo: dùng số liệu mới nhất của dịch vụ
        if (MeasureService.Live.running && !MeasureService.Live.cells.isEmpty()) {
            showCellDialog(MeasureService.Live.cells);
            return;
        }
        android.telephony.TelephonyManager tm = (android.telephony.TelephonyManager) getSystemService(Context.TELEPHONY_SERVICE);
        if (tm == null) { Toast.makeText(this, "Máy không có chức năng điện thoại", Toast.LENGTH_SHORT).show(); return; }
        Toast.makeText(this, "Đang đọc cell…", Toast.LENGTH_SHORT).show();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                tm.requestCellInfoUpdate(getMainExecutor(), new android.telephony.TelephonyManager.CellInfoCallback() {
                    @Override public void onCellInfo(List<android.telephony.CellInfo> list) { showCellDialog(CellSnap.fromList(list)); }
                    @Override public void onError(int code, Throwable t) {
                        try { showCellDialog(CellSnap.fromList(tm.getAllCellInfo())); } catch (SecurityException e) { showCellDialog(new ArrayList<>()); }
                    }
                });
            } else {
                showCellDialog(CellSnap.fromList(tm.getAllCellInfo()));
            }
        } catch (SecurityException e) {
            Toast.makeText(this, "Thiếu quyền Vị trí", Toast.LENGTH_SHORT).show();
        }
    }

    private void showCellDialog(List<CellSnap> cells) {
        if (isFinishing()) return;
        if (!MeasureService.Live.running) {
            try {
                SimMap.assign(this, (android.telephony.TelephonyManager) getSystemService(Context.TELEPHONY_SERVICE), cells);
            } catch (Exception ignored) { }
        }
        List<CellSnap> reg = new ArrayList<>();
        for (CellSnap c : cells) if (c.registered && c.ci >= 0) reg.add(c);
        java.util.Collections.sort(reg, (a, b2) -> (a.sim == 0 ? 9 : a.sim) - (b2.sim == 0 ? 9 : b2.sim));
        if (reg.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Cell của máy")
                    .setMessage("Chưa đọc được cell đang phục vụ.\nKiểm tra SIM, bật Vị trí (GPS) rồi thử lại.")
                    .setPositiveButton("Đóng", null).show();
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(20), px(8), px(20), px(4));
        final AlertDialog[] dlg = new AlertDialog[1];
        boolean run = MeasureService.Live.running;
        int dataSlot = SimMap.dataSlot(this);
        for (int i = 0; i < reg.size(); i++) {
            final CellSnap c = reg.get(i);
            TextView head = new TextView(this);
            String carrier = c.sim > 0 ? SimMap.carrierOf(this, c.sim) : "";
            head.setText((c.sim > 0 ? "SIM " + c.sim : "SIM ?") + " • " + (carrier.isEmpty() ? CellSnap.netName(c.mnc) : carrier));
            head.setTextSize(15);
            head.setTypeface(Typeface.DEFAULT_BOLD);
            head.setTextColor(c.sim == 2 ? 0xFF2563EB : 0xFF0F3D5E);
            if (i > 0) head.setPadding(0, px(14), 0, 0);
            box.addView(head);
            StringBuilder b = new StringBuilder();
            b.append(NetType.label(c, cells, dataSlot == 0 || dataSlot == c.sim)).append('\n');
            b.append("CGI: ").append(c.cgi()).append('\n');
            b.append(c.display()).append('\n');
            if (c.pci >= 0) b.append(pciName(c.tech)).append(' ').append(c.pci).append("   ");
            if (c.arfcn >= 0) b.append(arfcnName(c.tech)).append(' ').append(c.arfcn);
            b.append('\n').append(c.signalText());
            TextView tv = new TextView(this);
            tv.setText(b);
            tv.setTextSize(13);
            tv.setTextIsSelectable(true);
            box.addView(tv);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, px(4), 0, 0);
            if (!run) {
                if (c.isLte()) {
                    Button b1 = smallBtn("Đo cả trạm (eNB)");
                    b1.setOnClickListener(v -> { useCell(c, c.lac + "-" + (c.ci >> 8)); dlg[0].dismiss(); });
                    Button b2 = smallBtn("Đo đúng cell");
                    b2.setOnClickListener(v -> { useCell(c, c.lac + "-" + c.ci); dlg[0].dismiss(); });
                    row.addView(b1, new LinearLayout.LayoutParams(0, px(38), 1));
                    LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, px(38), 1);
                    lp2.leftMargin = px(6);
                    row.addView(b2, lp2);
                } else {
                    Button b1 = smallBtn("Đo cell này");
                    b1.setOnClickListener(v -> { useCell(c, c.lac + "-" + c.ci); dlg[0].dismiss(); });
                    row.addView(b1, new LinearLayout.LayoutParams(-1, px(38)));
                }
            } else {
                Button b1 = smallBtn("Sao chép CGI");
                b1.setOnClickListener(v -> copyText(c.cgi()));
                row.addView(b1, new LinearLayout.LayoutParams(-1, px(38)));
            }
            box.addView(row);
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        dlg[0] = new AlertDialog.Builder(this).setTitle("Cell của máy").setView(sv).setPositiveButton("Đóng", null).create();
        dlg[0].show();
    }

    private void useCell(CellSnap c, String text) {
        for (int i = 0; i < NET_MNC.length; i++) if (NET_MNC[i] == c.mnc) { spNet.setSelection(i); break; }
        // đang chọn 1 SIM thì chuyển sang đúng SIM của cell vừa chọn
        if (sp.getInt("simSel", 0) != 0 && c.sim >= 1 && c.sim <= 2) {
            sp.edit().putInt("simSel", c.sim).apply();
            spSim.setSelection(c.sim);
        }
        etCgi.setText(text);
        sp.edit().putString("cgi", text).putInt("mnc", c.mnc).apply();
        Toast.makeText(this, "Đã nhập " + text + " (" + CellSnap.netName(c.mnc) + "). Bấm BẮT ĐẦU ĐO.", Toast.LENGTH_LONG).show();
    }

    private void copyText(String t) {
        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("CGI", t));
        Toast.makeText(this, "Đã sao chép " + t, Toast.LENGTH_SHORT).show();
    }

    private void showPoint(TrackStore.Seg sg, TrackStore.Pt p) {
        SimpleDateFormat f = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.US);
        StringBuilder b = new StringBuilder();
        b.append("Thời gian: ").append(f.format(new Date(p.t))).append('\n');
        b.append("SIM ").append(sg.sim).append('\n');
        b.append(sg.isZone() ? "TRONG VÙNG ĐO (đoạn " + sg.no + ")\nTrùng: " + sg.target : "NGOÀI VÙNG ĐO").append("\n\n");
        b.append("Công nghệ: ").append(NetType.labelOf(p.tech)).append('\n');
        b.append(CellSnap.displayFromCgi(p.tech, p.cgi)).append('\n');
        if (p.pci >= 0) b.append(pciName(p.tech)).append(": ").append(p.pci).append('\n');
        if (p.arfcn >= 0) b.append(arfcnName(p.tech)).append(": ").append(p.arfcn).append('\n');
        CellSnap tmp = new CellSnap();
        tmp.tech = p.tech == null ? "" : p.tech;
        tmp.dbm = p.dbm; tmp.q2 = p.q2; tmp.q3 = p.q3;
        String sig = tmp.signalText();
        b.append(sig.isEmpty() ? "Sóng: không đọc được" : sig.replace("  ", "\n")).append('\n');
        int lv = CellSnap.level(p.tech, p.dbm);
        if (lv >= 0) b.append("Mức sóng: ").append(CellSnap.LEVEL_NAMES[lv]).append('\n');
        b.append('\n').append(String.format(Locale.US, "Vị trí: %.6f, %.6f", p.lat, p.lon));
        if (p.acc > 0) b.append("\nSai số GPS: ±").append(Math.round(p.acc)).append(" m");
        b.append("\nTốc độ: ").append(Math.round(p.speed * 3.6f)).append(" km/h");
        if (sg.isZone() && !sg.pts.isEmpty() && p == sg.pts.get(sg.pts.size() - 1) && sg.end > 0)
            b.append("\n\nRa khỏi vùng: ").append(sg.exitCell);
        new AlertDialog.Builder(this).setTitle("Thông số điểm đo").setMessage(b)
                .setPositiveButton("Đóng", (d, w) -> { overlay.selected = null; map.invalidate(); })
                .setOnCancelListener(d -> { overlay.selected = null; map.invalidate(); })
                .show();
    }

    private void confirmClear() {
        TrackStore st = TrackStore.get(this);
        {
                new AlertDialog.Builder(this)
                        .setTitle("Xóa vết đo")
                        .setMessage("Xóa toàn bộ đường đi và nhật ký đã ghi? Không khôi phục được.")
                        .setPositiveButton("Xóa", (d, w) -> {
                            boolean wasIn = MeasureService.Live.inZone;
                            st.clear();
                            if (wasIn) {
                                MeasureService.Live.inZone = false;
                                MeasureService.Live.matchedCell = null;
                            }
                            map.invalidate();
                            refresh();
                        })
                        .setNegativeButton("Hủy", null).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        String content = req == REQ_KML ? TrackStore.get(this).toKml() : TrackStore.get(this).toCsv();
        try (OutputStream os = getContentResolver().openOutputStream(u)) {
            os.write(content.getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, "Đã lưu file", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Lỗi lưu file: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void showLog() {
        TrackStore st = TrackStore.get(this);
        StringBuilder b = new StringBuilder();
        SimpleDateFormat f = new SimpleDateFormat("dd/MM HH:mm:ss", Locale.US);
        for (int i = st.events.size() - 1; i >= 0; i--) {
            TrackStore.Ev e = st.events.get(i);
            b.append(f.format(new Date(e.t))).append("  ").append(e.text).append("\n\n");
        }
        if (b.length() == 0) b.append("Chưa có sự kiện.");
        TextView tv = new TextView(this);
        tv.setText(b);
        tv.setTextSize(13);
        tv.setPadding(px(16), px(8), px(16), px(8));
        tv.setTextIsSelectable(true);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this).setTitle("Nhật ký vào/ra vùng (" + st.zoneCount() + " đoạn, " + st.pointCount() + " điểm)")
                .setView(sv).setPositiveButton("Đóng", null).show();
    }

    /** Tự chỉnh nhịp rung nhắc khi trong vùng theo từng mức sóng (giây). */
    private void showPulseSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(20), px(8), px(20), 0);
        String[] names = {"Sóng MẠNH (xanh)", "Sóng TRUNG BÌNH (đỏ)", "Sóng YẾU (vàng)"};
        String[] keys = {"gapS", "gapM", "gapW"};
        int[] def = {2, 5, 10};
        EditText[] ed = new EditText[3];
        for (int i = 0; i < 3; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView l = new TextView(this);
            l.setText(names[i]);
            l.setTextSize(14);
            row.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
            ed[i] = new EditText(this);
            ed[i].setInputType(InputType.TYPE_CLASS_NUMBER);
            ed[i].setText(String.valueOf(sp.getInt(keys[i], def[i])));
            ed[i].setGravity(Gravity.CENTER);
            ed[i].setSelectAllOnFocus(true);
            row.addView(ed[i], new LinearLayout.LayoutParams(px(64), -2));
            TextView u = new TextView(this);
            u.setText(" giây/lần");
            u.setTextSize(13);
            row.addView(u);
            box.addView(row);
        }
        TextView note = new TextView(this);
        note.setText("Số càng nhỏ rung càng dày. Từ 1 đến 60 giây. Áp dụng ngay, kể cả đang đo.");
        note.setTextSize(12);
        note.setTextColor(0xFF6B7280);
        note.setPadding(0, px(8), 0, 0);
        box.addView(note);
        new AlertDialog.Builder(this).setTitle("Nhịp rung khi trong vùng").setView(box)
                .setPositiveButton("Lưu", (d, w) -> {
                    SharedPreferences.Editor e = sp.edit();
                    for (int i = 0; i < 3; i++) {
                        int v;
                        try { v = Integer.parseInt(ed[i].getText().toString().trim()); } catch (Exception x) { v = def[i]; }
                        e.putInt(keys[i], Math.max(1, Math.min(60, v)));
                    }
                    e.apply();
                    Toast.makeText(this, "Đã lưu nhịp rung: " + sp.getInt("gapS", 2) + "s / " + sp.getInt("gapM", 5) + "s / " + sp.getInt("gapW", 10) + "s", Toast.LENGTH_LONG).show();
                })
                .setNeutralButton("Mặc định", (d, w) -> {
                    sp.edit().putInt("gapS", 2).putInt("gapM", 5).putInt("gapW", 10).apply();
                    Toast.makeText(this, "Đã đặt lại 2s / 5s / 10s", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Hủy", null).show();
    }

    private void showHelp() {
        new AlertDialog.Builder(this).setTitle("Cách dùng")
                .setMessage("1. Chọn nhà mạng, rồi nhập LAC-Cell cần đo, mỗi dòng 1 cell. VD 65002-564365 (Cell là eNB ID hoặc ECI đều được). Dấu ngăn cách tùy ý (-  .  /  khoảng trắng).\n\nCác dạng khác vẫn nhận:\n"
                        + "• 452-04-12345-678901 : MCC-MNC-LAC/TAC-CI (3G nhập CI đầy đủ hoặc CI 16 bit; 4G nhập ECI để trùng đúng 1 cell, hoặc eNB ID để trùng mọi cell của trạm)\n"
                        + "• 452-04-12345-2652-21 : MCC-MNC-TAC-eNB-cell (4G)\n"
                        + "• 65002-564365-31 : TAC-eNB-cell (4G)\n"
                        + "• 12345-678901 : LAC/TAC-CI (theo nhà mạng đã chọn)\n"
                        + "• 678901 : chỉ CI/ECI\n\n"
                        + "2. Bấm BẮT ĐẦU ĐO. App đọc cell đang phục vụ mỗi giây.\n\n"
                        + "3. Khi cell phục vụ trùng CGI: máy rung, báo ĐANG TRONG VÙNG ĐO. Rung nhắc theo sóng: mạnh rung dày, trung bình thưa hơn, yếu thưa nhất (mặc định 2s / 5s / 10s, chỉnh ở nút ⚙ → Chỉnh nhịp rung). Màu theo tín hiệu: XANH = mạnh, ĐỎ = trung bình, VÀNG = yếu (4G RSRP: mạnh ≥ -95, trung bình -96 đến -105, yếu < -105 dBm; 3G RSCP: ≥ -85 / -86 đến -95 / < -95; 2G: ≥ -81 / -82 đến -91 / < -91).\n\n"
                        + "4. Khi ra khỏi vùng (không trùng liên tục " + Math.max(1, sp.getInt("exitDelay", 3)) + " giây): máy rung kiểu khác, báo CGI không còn trùng khoảng 3 giây rồi tự tắt. Đường đi ngoài vùng tô xám. Quay lại vùng thì báo và đo tiếp như ban đầu.\n\n"
                        + "App ghi liên tục cho đến khi bấm DỪNG.\n\n"
                        + "Máy 2 SIM: ô chọn SIM ở dòng trên cùng (Cả 2 SIM / SIM 1 / SIM 2), đổi khi chưa đo. Chọn SIM 1 hoặc SIM 2 thì chỉ đo cell của SIM đó; chọn nhà mạng chỉ có ở 1 SIM thì app tự chuyển sang SIM đó; chọn Cả 2 SIM thì đo cả hai, mỗi SIM có vùng đo và đường đi riêng. Đường SIM 2 có viền xanh dương, điểm vào/ra ghi S2-V/S2-R. Vào vùng: SIM 1 rung dài 1 lần, SIM 2 rung dài 2 lần; rung nhắc SIM 2 là 2 nhịp ngắn.\n\n"
                        + "Lọc GPS: khi đứng yên giữ chấm vị trí cố định, không nhảy do nhiễu GPS (hay gặp trong nhà, gần nhà cao tầng). Tắt nếu muốn dùng vị trí GPS gốc. Không ảnh hưởng số liệu sóng.\n\n"
                        + "Có thể tắt màn hình, app vẫn đo (thông báo ở thanh trạng thái). Nên bật GPS và cho app 'Không hạn chế pin'.\n"
                        + "Bản đồ cần Internet để tải nền; không có mạng vẫn vẽ đường đi trên nền trống và xuất KML/CSV bình thường.")
                .setPositiveButton("Đóng", null).show();
    }

    // ---------------- bắt đầu / dừng ----------------

    private void toggle() {
        if (MeasureService.Live.running) {
            startService(new Intent(this, MeasureService.class).setAction("stop"));
            refresh();
            return;
        }
        String text = etCgi.getText().toString();
        List<CgiTarget> t = CgiTarget.parseAll(text, sp.getInt("mnc", 4));
        if (t.isEmpty()) {
            Toast.makeText(this, "Nhập ít nhất 1 CGI hợp lệ", Toast.LENGTH_LONG).show();
            return;
        }
        sp.edit().putString("cgi", text).apply();
        List<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.READ_PHONE_STATE);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_PERM);
            return;
        }
        startMeasure();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_PERM_SIM) {
            SimMap.invalidate();
            syncCarrierToSim(sp.getInt("simSel", 0), true);
            return;
        }
        if (req == REQ_PERM_CELL) {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) showMyCell();
            else Toast.makeText(this, "Cần quyền Vị trí chính xác để đọc cell của máy", Toast.LENGTH_LONG).show();
            return;
        }
        if (req != REQ_PERM) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) startMeasure();
        else new AlertDialog.Builder(this).setTitle("Cần quyền vị trí")
                .setMessage("Android chỉ cho đọc thông tin cell khi app có quyền Vị trí chính xác. Hãy cấp quyền trong Cài đặt.")
                .setPositiveButton("Mở cài đặt", (d, w) -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))))
                .setNegativeButton("Đóng", null).show();
    }

    private void startMeasure() {
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        boolean gpsOn = false;
        try { gpsOn = lm.isProviderEnabled(LocationManager.GPS_PROVIDER); } catch (Exception ignored) { }
        if (!gpsOn) {
            new AlertDialog.Builder(this).setTitle("GPS đang tắt")
                    .setMessage("Cần bật Vị trí (GPS) để đọc cell và vẽ đường đi.")
                    .setPositiveButton("Bật GPS", (d, w) -> startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)))
                    .setNegativeButton("Đo tiếp", (d, w) -> launchService())
                    .show();
            return;
        }
        launchService();
    }

    private void launchService() {
        startForegroundService(new Intent(this, MeasureService.class));
        follow = true;
        askBattery();
        refresh();
    }

    private void askBattery() {
        if (sp.getBoolean("askedBat", false)) return;
        sp.edit().putBoolean("askedBat", true).apply();
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) { }
        }
    }

    // ---------------- cập nhật màn hình ----------------

    @Override public void onLive() { if (uiReady) runOnUiThread(this::refresh); }

    private String timeLeftText() {
        long r = Activation.remainingMs(this);
        return r < 0 ? "Vĩnh viễn" : "còn " + Activation.durationText(r);
    }

    private void showExpiry() {
        long r = Activation.remainingMs(this);
        String msg;
        if (r < 0) msg = Activation.gateOn() ? "Mã mở khóa vĩnh viễn, không hết hạn." : "App không yêu cầu mã mở khóa.";
        else msg = "Còn " + Activation.durationText(r) + "\nHết hạn lúc: "
                + new SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.US).format(new Date(Activation.expiresAt(this)))
                + "\n\nKhi hết hạn app sẽ khóa và hiện mã máy mới để xin gia hạn.";
        new AlertDialog.Builder(this).setTitle("Thời hạn sử dụng").setMessage(msg).setPositiveButton("Đóng", null).show();
    }

    /** Kiểm tra hạn dùng: hết hạn thì dừng đo và chuyển sang màn hình gia hạn. */
    private final Runnable expiryCheck = new Runnable() {
        @Override public void run() {
            if (!uiReady) return;
            if (!Activation.isActivated(MainActivity.this)) { lockExpired(); return; }
            long r = Activation.remainingMs(MainActivity.this);
            tvStatus.postDelayed(this, r >= 0 && r < 120000 ? 5000 : 30000);
        }
    };

    private void lockExpired() {
        if (MeasureService.Live.running) startService(new Intent(this, MeasureService.class).setAction("stop"));
        if (uiReady) {
            try { map.onPause(); } catch (Exception ignored) { }
            if (MeasureService.listener == this) MeasureService.listener = null;
        }
        uiReady = false;
        setContentView(buildLockUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!uiReady) {
            return;
        }
        if (!Activation.isActivated(this)) { lockExpired(); return; }
        map.onResume();
        MeasureService.listener = this;
        refresh();
        tvStatus.removeCallbacks(expiryCheck);
        tvStatus.postDelayed(expiryCheck, 5000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (!uiReady) return;
        tvStatus.removeCallbacks(expiryCheck);
        map.onPause();
        if (MeasureService.listener == this) MeasureService.listener = null;
        String text = etCgi.getText().toString();
        sp.edit().putString("cgi", text).apply();
    }

    private void centerMe(boolean zoom) {
        Location l = MeasureService.Live.loc;
        if (l == null) {
            if (zoom) Toast.makeText(this, "Chưa có vị trí GPS", Toast.LENGTH_SHORT).show();
            return;
        }
        GeoPoint g = new GeoPoint(l.getLatitude(), l.getLongitude());
        if (zoom || firstFix) {
            map.getController().setZoom(17.0);
            map.getController().setCenter(g);
            firstFix = false;
        } else {
            map.getController().animateTo(g);
        }
    }

    private static String arfcnName(String tech) {
        switch (tech) {
            case "GSM": return "ARFCN";
            case "WCDMA": return "UARFCN";
            case "LTE": return "EARFCN";
            case "NR": return "NRARFCN";
        }
        return "ARFCN";
    }

    private static String pciName(String tech) {
        switch (tech) {
            case "GSM": return "BSIC";
            case "WCDMA": return "PSC";
        }
        return "PCI";
    }

    /** Đặt ô nhà mạng theo mã mạng (MNC); trả về false nếu nhà mạng không có trong danh sách. */
    private boolean setCarrier(int mnc) {
        for (int i = 0; i < NET_MNC.length; i++) if (NET_MNC[i] == mnc) {
            sp.edit().putInt("mnc", mnc).apply();
            spNet.setSelection(i);
            return true;
        }
        return false;
    }

    /** Người dùng chọn nhà mạng: nếu chỉ 1 SIM trong máy thuộc mạng đó thì tự chuyển sang đo riêng SIM đó. */
    private void autoSimForCarrier(int mnc) {
        if (MeasureService.Live.running || mnc < 0 || !SimMap.hasPhonePerm(this)) return;
        List<SimMap.Sim> sims = SimMap.sims(this);
        SimMap.Sim only = null;
        int n = 0;
        for (SimMap.Sim s : sims) if (s.mnc == mnc) { only = s; n++; }
        if (n == 1 && sp.getInt("simSel", 0) != only.slot) {
            sp.edit().putInt("simSel", only.slot).apply();
            spSim.setSelection(only.slot);
            Toast.makeText(this, "Chỉ đo SIM " + only.slot + " • " + only.carrier, Toast.LENGTH_SHORT).show();
        } else if (n == 0 && !sims.isEmpty()) {
            Toast.makeText(this, "Không có SIM " + CellSnap.netName(mnc) + " trong máy", Toast.LENGTH_SHORT).show();
        }
    }

    /** Chọn SIM thì ô nhà mạng tự chuyển sang nhà mạng của SIM đó. */
    private void syncCarrierToSim(int pos, boolean toast) {
        if (!SimMap.hasPhonePerm(this)) {
            if (toast) requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE}, REQ_PERM_SIM);
            return;
        }
        List<SimMap.Sim> sims = SimMap.sims(this);
        String msg;
        if (pos == 0) {
            if (sims.size() >= 2 && sims.get(0).mnc != sims.get(1).mnc) {
                setCarrier(-1);
                msg = "Đo cả 2 SIM (" + sims.get(0).carrier + " + " + sims.get(1).carrier + ") • nhà mạng: Mọi nhà mạng";
            } else if (!sims.isEmpty() && setCarrier(sims.get(0).mnc)) {
                msg = "Đo cả 2 SIM • " + sims.get(0).carrier;
            } else {
                msg = "Đo cả 2 SIM";
            }
        } else {
            SimMap.Sim found = null;
            for (SimMap.Sim s : sims) if (s.slot == pos) found = s;
            if (found == null) msg = "Không thấy SIM " + pos + " trong máy";
            else if (setCarrier(found.mnc)) msg = "Chỉ đo SIM " + pos + " • " + found.carrier;
            else msg = "Chỉ đo SIM " + pos + " • không rõ nhà mạng, hãy chọn tay";
        }
        if (toast) Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    /** Một dòng trạng thái cho từng SIM. */
    private String zoneLine(MeasureService.Zone z) {
        StringBuilder t = new StringBuilder(MeasureService.simName(z)).append(": ");
        if (z.in && z.cell != null) {
            int lv = CellSnap.level(z.cell.tech, z.cell.dbm);
            t.append("TRÙNG • ").append(lv >= 0 ? "Sóng " + CellSnap.LEVEL_NAMES[lv].toUpperCase(Locale.ROOT) + " (" + z.cell.dbm + ")" : "sóng ?")
                    .append(" • ").append(z.netLabel);
        } else {
            t.append("ngoài vùng").append(z.netLabel.isEmpty() ? "" : " • " + z.netLabel);
        }
        return t.toString();
    }

    private String simSelName() {
        int sel = sp.getInt("simSel", 0);
        return sel == 0 ? "cả 2 SIM" : "SIM " + sel;
    }

    private void refresh() {
        boolean run = MeasureService.Live.running;
        btnStart.setText(run ? "DỪNG" : "BẮT ĐẦU ĐO");
        btnStart.setBackground(round(run ? 0xFFDC2626 : 0xFF0F3D5E, 0));
        etCgi.setEnabled(!run);
        btnClear.setEnabled(!run);
        btnClear.setAlpha(run ? 0.4f : 1f);
        spNet.setEnabled(!run);
        spSim.setEnabled(!run);
        if (run) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        long now = System.currentTimeMillis();
        tvStatus.setTextColor(Color.WHITE);
        MeasureService.Zone[] zs = MeasureService.Live.zones;
        List<MeasureService.Zone> act = new ArrayList<>();
        for (int k = 1; k <= 2; k++) if (zs[k].active) act.add(zs[k]);
        MeasureService.Zone firstIn = null;
        for (MeasureService.Zone z : act) if (z.in) { firstIn = z; break; }
        if (!run) {
            tvStatus.setText("CHƯA ĐO");
            tvStatus.setBackground(round(0xFF6B7280, 0));
        } else if (firstIn != null) {
            StringBuilder t = new StringBuilder();
            if (act.size() <= 1) {
                CellSnap mc = firstIn.cell;
                int lv = mc == null ? -1 : CellSnap.level(mc.tech, mc.dbm);
                String lvTxt = lv >= 0 ? "Sóng " + CellSnap.LEVEL_NAMES[lv].toUpperCase(Locale.ROOT) + " (" + mc.dbm + " dBm)" : "Sóng: chưa đọc được";
                t.append("ĐANG TRONG VÙNG ĐO • ").append(lvTxt).append("\n").append(MeasureService.simName(firstIn))
                        .append(" • ").append(firstIn.netLabel).append(" • Trùng ").append(firstIn.target);
            } else {
                t.append("ĐANG TRONG VÙNG ĐO");
                for (MeasureService.Zone z : act) t.append("\n").append(zoneLine(z));
            }
            CellSnap mc = firstIn.cell;
            int lv = mc == null ? -1 : CellSnap.level(mc.tech, mc.dbm);
            tvStatus.setText(t);
            tvStatus.setBackground(round(lv >= 0 ? CellSnap.levelColor(lv) : 0xFF16A34A, 0));
            if (lv == 2) tvStatus.setTextColor(0xFF111827); // nền vàng: chữ đen cho dễ đọc
        } else if (MeasureService.Live.lastExitTime > 0 && now - MeasureService.Live.lastExitTime < 3000) {
            tvStatus.setText("RA KHỎI VÙNG ĐO\n" + MeasureService.Live.lastExit);
            tvStatus.setBackground(round(0xFF6B7280, 0)); // xám = ngoài vùng
        } else {
            StringBuilder t = new StringBuilder("NGOÀI VÙNG ĐO — chưa trùng CGI");
            for (MeasureService.Zone z : act) t.append("\n").append(zoneLine(z));
            if (act.isEmpty()) t.append("\nChưa đọc được cell của ").append(simSelName());
            tvStatus.setText(t);
            tvStatus.setBackground(round(0xFF475569, 0));
        }

        StringBuilder b = new StringBuilder();
        List<CellSnap> cells = MeasureService.Live.cells;
        int nb = 0;
        StringBuilder nbs = new StringBuilder();
        int sel = run ? MeasureService.Live.simSel : sp.getInt("simSel", 0);
        for (CellSnap c : cells) {
            if (c.registered) {
                boolean on = sel == 0 || sel == c.sim;
                if (!on) continue; // đang đo riêng 1 SIM: ẩn SIM kia
                boolean hit = c.sim >= 1 && c.sim <= 2 && zs[c.sim].in && zs[c.sim].cell == c;
                String nl = c.sim >= 1 && c.sim <= 2 && !zs[c.sim].netLabel.isEmpty() ? zs[c.sim].netLabel : NetType.labelOf(c.tech);
                b.append(hit ? "✔ " : "• ")
                        .append(c.sim > 0 ? "SIM " + c.sim + " • " : "")
                        .append(CellSnap.netName(c.mnc)).append(" • ").append(nl)
                        .append("\n  ").append(c.display());
                b.append("\n  ");
                if (c.pci >= 0) b.append(pciName(c.tech)).append(' ').append(c.pci).append("  ");
                if (c.arfcn >= 0) b.append(arfcnName(c.tech)).append(' ').append(c.arfcn);
                b.append("\n  ").append(c.signalText()).append('\n');
            } else if (nb < 6) {
                nb++;
                if (nbs.length() > 0) nbs.append(" | ");
                nbs.append(pciName(c.tech)).append(' ').append(c.pci >= 0 ? String.valueOf(c.pci) : "?")
                        .append(' ').append(c.dbm == Integer.MIN_VALUE ? "?" : String.valueOf(c.dbm));
            }
        }
        if (run && b.length() == 0) b.append("Chưa đọc được cell phục vụ (kiểm tra SIM, quyền vị trí, GPS)\n");
        if (nbs.length() > 0) b.append("Lân cận: ").append(nbs).append('\n');
        Location l = MeasureService.Live.loc;
        if (l != null) {
            b.append(String.format(Locale.US, "GPS %.5f, %.5f", l.getLatitude(), l.getLongitude()));
            if (l.hasAccuracy()) b.append(" ±").append(Math.round(l.getAccuracy())).append("m");
            if (l.hasSpeed()) b.append("  ").append(Math.round(l.getSpeed() * 3.6f)).append(" km/h");
            b.append('\n');
        } else if (run) b.append("Đang chờ GPS…\n");
        TrackStore st = TrackStore.get(this);
        b.append("Đã ghi: ").append(st.zoneCount()).append(" đoạn trùng, ").append(st.pointCount()).append(" điểm");
        tvInfo.setText(b);

        if (follow && l != null && run) centerMe(false);
        map.invalidate();

        // hộp báo ra khỏi vùng
        long ex = MeasureService.Live.lastExitTime;
        if (ex > shownExit) {
            shownExit = ex;
            if (exitDlg != null && exitDlg.isShowing()) exitDlg.dismiss();
            exitDlg = new AlertDialog.Builder(this)
                    .setTitle("⚠ RA KHỎI VÙNG ĐO")
                    .setMessage(MeasureService.Live.lastExit)
                    .setPositiveButton("OK", null).create();
            if (!isFinishing()) {
                exitDlg.show();
                final AlertDialog d = exitDlg;
                tvStatus.postDelayed(() -> { if (d.isShowing()) d.dismiss(); refresh(); }, 3000);
            }
        }
    }
}
