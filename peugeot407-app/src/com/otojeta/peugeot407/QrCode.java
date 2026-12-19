package com.otojeta.peugeot407;

import android.graphics.Bitmap;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Minimal pure-Java QR Code encoder (ISO/IEC 18004, Byte mode, ECC Level L, versions 1-6)
 * plus eject407://pair URI builder/parser for zero-dependency phone pairing.
 */
final class QrCode {
    static final String SCHEME = "eject407";

    // Versions 1..6, ECC Level L (single block for 1-5; 2 blocks for 6)
    private static final int[] TOTAL_CW = {0, 26, 44, 70, 100, 134, 172};
    private static final int[] DATA_CW  = {0, 19, 34, 55,  80, 108, 136};
    private static final int[] BLOCKS   = {0,  1,  1,  1,   1,   1,   2};
    private static final int[][] ALIGN  = {
        {}, {}, {6, 18}, {6, 22}, {6, 26}, {6, 30}, {6, 34}
    };
    // Precomputed 15-bit format strings for ECC Level L (01), mask 0..7, masked with 0x5412
    private static final int[] FORMAT_L = {
        0x77C4, 0x72F3, 0x7DAA, 0x789D, 0x662F, 0x6318, 0x6C41, 0x6976
    };

    private static final int[] GF_EXP = new int[512];
    private static final int[] GF_LOG = new int[256];
    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            GF_EXP[i] = x;
            GF_LOG[x] = i;
            x <<= 1;
            if (x >= 256) x ^= 0x11D;
        }
        for (int i = 255; i < 512; i++) GF_EXP[i] = GF_EXP[i - 255];
    }

    static final class PairingUri {
        final String code;
        final String relay;
        final String host;
        PairingUri(String code, String relay, String host) {
            this.code = code;
            this.relay = relay;
            this.host = host;
        }
    }

    static String buildPairingUri(String code, String relay, String host) {
        StringBuilder sb = new StringBuilder(SCHEME).append("://pair?c=").append(enc(code == null ? "" : code.trim()));
        if (relay != null && !relay.trim().isEmpty() && !"https://ntfy.sh".equals(relay.trim().replaceFirst("/+$", ""))) {
            sb.append("&r=").append(enc(relay.trim()));
        }
        if (host != null && !host.trim().isEmpty()) {
            sb.append("&h=").append(enc(host.trim()));
        }
        return sb.toString();
    }

    static PairingUri parsePairingUri(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (!s.startsWith(SCHEME + "://")) return null;
        int q = s.indexOf('?');
        if (q < 0) return null;
        String path = s.substring((SCHEME + "://").length(), q);
        if (!"pair".equals(path)) return null;
        String code = null, relay = "", host = "";
        for (String part : s.substring(q + 1).split("&")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            String k = part.substring(0, eq);
            String v = dec(part.substring(eq + 1));
            if ("c".equals(k)) code = v;
            else if ("r".equals(k)) relay = v;
            else if ("h".equals(k)) host = v;
        }
        String formatted = RemoteCrypto.formatCode(code);
        if (formatted == null) return null;
        return new PairingUri(formatted, relay.trim(), host.trim());
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (UnsupportedEncodingException e) { return s; }
    }
    private static String dec(String s) {
        try { return URLDecoder.decode(s, "UTF-8"); } catch (UnsupportedEncodingException | IllegalArgumentException e) { return s; }
    }

    static boolean[][] encode(String text) {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        int ver = -1;
        for (int v = 1; v <= 6; v++) {
            // 4-bit mode + 8-bit count + data*8 <= DATA_CW[v]*8
            if (data.length <= DATA_CW[v] - 2) { ver = v; break; }
        }
        if (ver < 0) throw new IllegalArgumentException("QR payload too long: " + data.length);

        byte[] codewords = new byte[DATA_CW[ver]];
        int bitPos = 0;
        bitPos = appendBits(codewords, bitPos, 0x4, 4); // Byte mode
        bitPos = appendBits(codewords, bitPos, data.length, 8);
        for (byte b : data) bitPos = appendBits(codewords, bitPos, b & 0xFF, 8);
        int capBits = DATA_CW[ver] * 8;
        int term = Math.min(4, capBits - bitPos);
        bitPos = appendBits(codewords, bitPos, 0, term);
        if ((bitPos & 7) != 0) bitPos += 8 - (bitPos & 7);
        int padIdx = bitPos / 8;
        int[] pads = {0xEC, 0x11};
        for (int i = 0; padIdx < DATA_CW[ver]; i++, padIdx++) codewords[padIdx] = (byte) pads[i & 1];

        byte[] stream = interleave(codewords, ver);
        int size = ver * 4 + 17;
        boolean[][] best = null;
        int bestPenalty = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            boolean[][] m = new boolean[size][size];
            boolean[][] func = new boolean[size][size];
            placeFunctions(m, func, ver);
            placeData(m, func, stream, mask);
            placeFormat(m, mask);
            int pen = penalty(m);
            if (pen < bestPenalty) { bestPenalty = pen; best = m; }
        }
        return best;
    }

    static Bitmap renderBitmap(String text, int targetPx) {
        boolean[][] m = encode(text);
        int n = m.length;
        int quiet = 4;
        int total = n + quiet * 2;
        int scale = Math.max(4, targetPx / total);
        int px = total * scale;
        int[] pixels = new int[px * px];
        java.util.Arrays.fill(pixels, 0xFFFFFFFF);
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (!m[y][x]) continue;
                int x0 = (x + quiet) * scale;
                int y0 = (y + quiet) * scale;
                for (int dy = 0; dy < scale; dy++) {
                    int row = (y0 + dy) * px + x0;
                    for (int dx = 0; dx < scale; dx++) pixels[row + dx] = 0xFF10151B;
                }
            }
        }
        return Bitmap.createBitmap(pixels, px, px, Bitmap.Config.ARGB_8888);
    }

    private static int appendBits(byte[] buf, int bitPos, int val, int len) {
        for (int i = len - 1; i >= 0; i--) {
            if (((val >>> i) & 1) != 0) buf[bitPos >>> 3] |= (byte) (1 << (7 - (bitPos & 7)));
            bitPos++;
        }
        return bitPos;
    }

    private static byte[] interleave(byte[] data, int ver) {
        int blocks = BLOCKS[ver];
        int dataPer = DATA_CW[ver] / blocks;
        int eccPer = (TOTAL_CW[ver] - DATA_CW[ver]) / blocks;
        byte[][] dBlocks = new byte[blocks][dataPer];
        byte[][] eBlocks = new byte[blocks][eccPer];
        int[] gen = rsGenerator(eccPer);
        for (int b = 0; b < blocks; b++) {
            System.arraycopy(data, b * dataPer, dBlocks[b], 0, dataPer);
            eBlocks[b] = rsRemainder(dBlocks[b], gen);
        }
        byte[] out = new byte[TOTAL_CW[ver]];
        int k = 0;
        for (int i = 0; i < dataPer; i++) for (int b = 0; b < blocks; b++) out[k++] = dBlocks[b][i];
        for (int i = 0; i < eccPer; i++) for (int b = 0; b < blocks; b++) out[k++] = eBlocks[b][i];
        return out;
    }

    private static int gfMul(int a, int b) {
        return (a == 0 || b == 0) ? 0 : GF_EXP[GF_LOG[a] + GF_LOG[b]];
    }

    private static int[] rsGenerator(int deg) {
        int[] poly = new int[]{1};
        for (int i = 0; i < deg; i++) {
            int[] next = new int[poly.length + 1];
            int r = GF_EXP[i];
            for (int j = 0; j < poly.length; j++) {
                next[j] ^= poly[j];
                next[j + 1] ^= gfMul(poly[j], r);
            }
            poly = next;
        }
        return poly;
    }

    private static byte[] rsRemainder(byte[] data, int[] gen) {
        int deg = gen.length - 1;
        int[] rem = new int[data.length + deg];
        for (int i = 0; i < data.length; i++) rem[i] = data[i] & 0xFF;
        for (int i = 0; i < data.length; i++) {
            int factor = rem[i];
            if (factor != 0) {
                for (int j = 1; j <= deg; j++) rem[i + j] ^= gfMul(gen[j], factor);
            }
        }
        byte[] out = new byte[deg];
        for (int i = 0; i < deg; i++) out[i] = (byte) rem[data.length + i];
        return out;
    }

    private static void setFunc(boolean[][] m, boolean[][] func, int x, int y, boolean dark) {
        int n = m.length;
        if (x < 0 || y < 0 || x >= n || y >= n) return;
        m[y][x] = dark;
        func[y][x] = true;
    }

    private static void placeFinder(boolean[][] m, boolean[][] func, int cx, int cy) {
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                setFunc(m, func, cx + dx, cy + dy, dist != 2 && dist != 4);
            }
        }
    }

    private static void placeAlign(boolean[][] m, boolean[][] func, int cx, int cy) {
        if (func[cy][cx]) return;
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                setFunc(m, func, cx + dx, cy + dy, Math.max(Math.abs(dx), Math.abs(dy)) != 1);
            }
        }
    }

    private static void placeFunctions(boolean[][] m, boolean[][] func, int ver) {
        int n = m.length;
        for (int i = 0; i < n; i++) {
            setFunc(m, func, 6, i, (i & 1) == 0);
            setFunc(m, func, i, 6, (i & 1) == 0);
        }
        placeFinder(m, func, 3, 3);
        placeFinder(m, func, n - 4, 3);
        placeFinder(m, func, 3, n - 4);
        int[] pos = ALIGN[ver];
        for (int y : pos) for (int x : pos) placeAlign(m, func, x, y);
        // Reserve format info + dark module
        for (int i = 0; i <= 8; i++) {
            func[8][i] = true; func[i][8] = true;
            if (i < 8) { func[8][n - 1 - i] = true; func[n - 1 - i][8] = true; }
        }
        setFunc(m, func, 8, n - 8, true);
    }

    private static void placeData(boolean[][] m, boolean[][] func, byte[] stream, int mask) {
        int n = m.length;
        int bitIdx = 0;
        int totalBits = stream.length * 8;
        for (int right = n - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            boolean upward = ((right + 1) & 2) == 0;
            for (int vert = 0; vert < n; vert++) {
                int y = upward ? (n - 1 - vert) : vert;
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    if (func[y][x]) continue;
                    boolean dark = false;
                    if (bitIdx < totalBits) {
                        dark = ((stream[bitIdx >>> 3] >>> (7 - (bitIdx & 7))) & 1) != 0;
                        bitIdx++;
                    }
                    if (masked(mask, x, y)) dark = !dark;
                    m[y][x] = dark;
                }
            }
        }
    }

    private static boolean masked(int mask, int x, int y) {
        switch (mask) {
            case 0: return ((x + y) & 1) == 0;
            case 1: return (y & 1) == 0;
            case 2: return x % 3 == 0;
            case 3: return (x + y) % 3 == 0;
            case 4: return ((y / 2 + x / 3) & 1) == 0;
            case 5: return (x * y) % 2 + (x * y) % 3 == 0;
            case 6: return ((x * y) % 2 + (x * y) % 3) % 2 == 0;
            default: return ((x + y) % 2 + (x * y) % 3) % 2 == 0;
        }
    }

    private static void placeFormat(boolean[][] m, int mask) {
        int n = m.length;
        int bits = FORMAT_L[mask];
        for (int i = 0; i <= 5; i++) m[8][i] = ((bits >>> (14 - i)) & 1) != 0;
        m[8][7] = ((bits >>> 8) & 1) != 0;
        m[8][8] = ((bits >>> 7) & 1) != 0;
        m[7][8] = ((bits >>> 6) & 1) != 0;
        for (int i = 0; i <= 5; i++) m[5 - i][8] = ((bits >>> (5 - i)) & 1) != 0;
        for (int i = 0; i < 8; i++) m[8][n - 1 - i] = ((bits >>> i) & 1) != 0;
        for (int i = 0; i < 7; i++) m[n - 1 - i][8] = ((bits >>> (14 - i)) & 1) != 0;
    }

    private static int penalty(boolean[][] m) {
        int n = m.length, score = 0;
        for (int y = 0; y < n; y++) {
            int run = 1;
            for (int x = 1; x < n; x++) {
                if (m[y][x] == m[y][x - 1]) run++;
                else { if (run >= 5) score += run - 2; run = 1; }
            }
            if (run >= 5) score += run - 2;
        }
        for (int x = 0; x < n; x++) {
            int run = 1;
            for (int y = 1; y < n; y++) {
                if (m[y][x] == m[y - 1][x]) run++;
                else { if (run >= 5) score += run - 2; run = 1; }
            }
            if (run >= 5) score += run - 2;
        }
        return score;
    }
}
