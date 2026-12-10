package io.github.minhcell.dosong;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;

/**
 * Kích hoạt bằng chữ ký số (giống app Gọi Ẩn): app chỉ chứa KHÓA CÔNG KHAI nên chỉ kiểm tra được,
 * không tạo được mã. Người quản lý dùng TaoMaKhoa.html (câu mật khẩu riêng) để ký "unlock2|MÃMÁY".
 * GitHub chèn khóa công khai khi build (secret UNLOCK_PUBKEY); để trống = không yêu cầu kích hoạt.
 */
public final class Activation {
    static final String PUBKEY = "__UNLOCKPUB__";
    private static final String P = "act";

    private Activation() { }

    public static boolean gateOn() {
        return PUBKEY.length() > 20 && !PUBKEY.startsWith("__");
    }

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences(P, Context.MODE_PRIVATE); }

    /**
     * Mã máy 28 ký tự hex, cùng kiểu app Gọi Mã Hóa v4.15:
     * 12 hex ngẫu nhiên theo lần cài + 16 hex mã thiết bị (ANDROID_ID) ở cuối
     * (công cụ Tạo Mã Khóa giải 16 hex cuối ra số thập phân để ghi sổ).
     */
    public static String deviceCodeRaw(Context c) {
        SharedPreferences s = sp(c);
        String id = s.getString("installId", null);
        if (id == null || id.length() < 16) {
            byte[] r = new byte[12];
            new SecureRandom().nextBytes(r);
            StringBuilder b = new StringBuilder();
            String a = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
            for (byte x : r) b.append(a.charAt((x & 0xFF) % 32)).append(a.charAt(((x & 0xFF) >> 3) % 32));
            id = b.toString();
            s.edit().putString("installId", id).commit();
        }
        String head;
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(("dev2|" + id).getBytes(StandardCharsets.UTF_8));
            StringBuilder o = new StringBuilder();
            for (int i = 0; i < 6; i++) o.append(String.format("%02X", h[i] & 0xFF));
            head = o.toString();
        } catch (Exception e) {
            head = "000000000000";
        }
        return head + deviceId16(c);
    }

    private static String deviceId16(Context c) {
        String a = "";
        try {
            a = android.provider.Settings.Secure.getString(c.getContentResolver(), android.provider.Settings.Secure.ANDROID_ID);
            if (a == null) a = "";
            a = a.replaceAll("[^0-9a-fA-F]", "");
            if (a.length() > 16) a = a.substring(0, 16);
            if (!a.isEmpty()) while (a.length() < 16) a = "0" + a;
        } catch (Exception ignored) { a = ""; }
        if (a.length() < 16) { // không lấy được: dùng mã ổn định lưu riêng
            SharedPreferences s = sp(c);
            a = s.getString("devId16", "");
            if (a.length() < 16) {
                byte[] r = new byte[8];
                new SecureRandom().nextBytes(r);
                StringBuilder b = new StringBuilder();
                for (byte x : r) b.append(String.format("%02X", x & 0xFF));
                a = b.toString();
                s.edit().putString("devId16", a).commit();
            }
        }
        return a.toUpperCase();
    }

    public static String deviceCodeShow(Context c) {
        String r = deviceCodeRaw(c);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < r.length(); i += 4) {
            if (b.length() > 0) b.append('-');
            b.append(r, i, Math.min(r.length(), i + 4));
        }
        return b.toString();
    }

    /** Đã kích hoạt: kiểm tra lại chữ ký đã lưu mỗi lần mở app (không tin cờ lưu sẵn). */
    public static boolean isActivated(Context c) {
        if (!gateOn()) return true;
        String sig = sp(c).getString("sig", null);
        return sig != null && verify(deviceCodeRaw(c), sig);
    }

    public static boolean tryActivate(Context c, String input) {
        if (input == null) return false;
        String hex = input.toUpperCase().replaceAll("[^0-9A-F]", "");
        if (verify(deviceCodeRaw(c), hex)) {
            sp(c).edit().putString("sig", hex).commit();
            return true;
        }
        return false;
    }

    static boolean verify(String dev, String sigHex) {
        try {
            if (sigHex.length() % 2 == 1) sigHex = sigHex.substring(0, sigHex.length() - 1);
            byte[] sig = new byte[sigHex.length() / 2];
            for (int i = 0; i < sig.length; i++) sig[i] = (byte) Integer.parseInt(sigHex.substring(i * 2, i * 2 + 2), 16);
            if (sig.length != 64) return false;
            Signature v = Signature.getInstance("SHA256withECDSA");
            v.initVerify(publicKey());
            v.update(("unlock2|" + dev).getBytes(StandardCharsets.UTF_8));
            return v.verify(toDer(sig));
        } catch (Exception e) {
            return false;
        }
    }

    private static PublicKey publicKey() throws Exception {
        String s = PUBKEY.trim().replace('-', '+').replace('_', '/');
        while (s.length() % 4 != 0) s += "=";
        byte[] raw = android.util.Base64.decode(s, android.util.Base64.DEFAULT);
        return keyFromRaw(raw);
    }

    static PublicKey keyFromRaw(byte[] raw) throws Exception {
        if (raw.length != 65 || raw[0] != 4) throw new IllegalArgumentException("bad key");
        BigInteger x = new BigInteger(1, Arrays.copyOfRange(raw, 1, 33));
        BigInteger y = new BigInteger(1, Arrays.copyOfRange(raw, 33, 65));
        AlgorithmParameters ap = AlgorithmParameters.getInstance("EC");
        ap.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec ps = ap.getParameterSpec(ECParameterSpec.class);
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), ps));
    }

    /** Chữ ký dạng r||s (64 byte) → DER cho Java. */
    static byte[] toDer(byte[] rs) {
        byte[] r = intDer(Arrays.copyOfRange(rs, 0, 32));
        byte[] s = intDer(Arrays.copyOfRange(rs, 32, 64));
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(0x30);
        o.write(r.length + s.length);
        o.write(r, 0, r.length);
        o.write(s, 0, s.length);
        return o.toByteArray();
    }

    private static byte[] intDer(byte[] v) {
        int i = 0;
        while (i < v.length - 1 && v[i] == 0) i++;
        byte[] t = Arrays.copyOfRange(v, i, v.length);
        boolean pad = (t[0] & 0x80) != 0;
        byte[] out = new byte[t.length + (pad ? 1 : 0) + 2];
        out[0] = 0x02;
        out[1] = (byte) (t.length + (pad ? 1 : 0));
        System.arraycopy(t, 0, out, pad ? 3 : 2, t.length);
        return out;
    }
}
