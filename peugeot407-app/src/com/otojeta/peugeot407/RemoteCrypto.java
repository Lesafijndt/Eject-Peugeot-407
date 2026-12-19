package com.otojeta.peugeot407;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

public final class RemoteCrypto {
    private RemoteCrypto() {}
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static String activeCode;
    private static SecretKeySpec activeKey;

    public static String generatePairingCode() {
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 16; i++) code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        return formatCode(code.toString());
    }

    public static String normalizeCode(String code) {
        if (code == null) return null;
        String raw = code.replace(" ", "").replace("-", "");
        return raw.matches("[a-zA-Z2-9]{12,32}") ? raw.toUpperCase(Locale.ROOT) : null;
    }

    private static String requireCode(String code) {
        String n = normalizeCode(code);
        if (n == null) throw new IllegalArgumentException("Invalid pairing code");
        return n;
    }

    public static String formatCode(String code) {
        String n = normalizeCode(code);
        if (n == null || n.length() != 16) return n;
        return n.substring(0,4)+"-"+n.substring(4,8)+"-"+n.substring(8,12)+"-"+n.substring(12);
    }

    static String hex(byte[] data) {
        StringBuilder s = new StringBuilder(data.length * 2);
        for (byte b : data) s.append(Character.forDigit((b & 255) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
        return s.toString();
    }

    private static String hash(String domain, String code) {
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(
                    (domain + requireCode(code)).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public static String deriveStateTopic(String code) {
        return "p407s_" + hash("p407-topic-state-v1:", code).substring(0,28);
    }
    public static String deriveCommandTopic(String code) {
        return "p407c_" + hash("p407-topic-cmd-v1:", code).substring(0,28);
    }
    public static String deriveLanToken(String code) {
        return hash("p407-lan-auth-v1:", code).substring(0,32);
    }

    public static synchronized SecretKeySpec deriveAesKey(String code) throws GeneralSecurityException {
        String n = normalizeCode(code);
        if (n == null) throw new GeneralSecurityException("Invalid pairing code");
        if (!n.equals(activeCode)) {
            PBEKeySpec spec = new PBEKeySpec(n.toCharArray(),
                    "com.otojeta.peugeot407.e2ee.v1".getBytes(StandardCharsets.UTF_8), 10000, 256);
            try {
                byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
                activeKey = new SecretKeySpec(key, "AES");
                Arrays.fill(key, (byte) 0);
                activeCode = n;
            } finally {
                spec.clearPassword();
            }
        }
        return activeKey;
    }

    public static String encrypt(String plaintextUtf8, String code) throws GeneralSecurityException {
        byte[] iv = new byte[12];
        RANDOM.nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, deriveAesKey(code), new GCMParameterSpec(128, iv));
        byte[] body = c.doFinal(plaintextUtf8.getBytes(StandardCharsets.UTF_8));
        byte[] data = Arrays.copyOf(iv, 12 + body.length);
        System.arraycopy(body, 0, data, 12, body.length);
        return "v1." + Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    public static String decrypt(String envelope, String code) throws GeneralSecurityException {
        if (envelope == null || !envelope.startsWith("v1.")) throw new GeneralSecurityException("Invalid version");
        String payload = envelope.substring(3);
        byte[] data;
        try {
            data = Base64.getUrlDecoder().decode(payload);
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("Invalid encoding", e);
        }
        if (data.length < 28 || !Base64.getUrlEncoder().withoutPadding().encodeToString(data).equals(payload))
            throw new GeneralSecurityException("Invalid envelope");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, deriveAesKey(code), new GCMParameterSpec(128, data, 0, 12));
        return new String(c.doFinal(data, 12, data.length - 12), StandardCharsets.UTF_8);
    }
}
