package top.bogey.touch_tool.utils;

import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

// 摘要与对称/非对称加解密：全部走 JDK 自带实现，不引入第三方密码库
public class CryptoUtil {

    // 摘要：MD5 / SHA-1 / SHA-256 / SHA-512，输出小写十六进制
    public static String digest(String algorithm, String text) throws Exception {
        MessageDigest messageDigest = MessageDigest.getInstance(algorithm);
        byte[] bytes = messageDigest.digest(text.getBytes(StandardCharsets.UTF_8));
        return Hex.encode(bytes);
    }

    // 加密/解密：transformation 形如 AES/CBC/PKCS5Padding
    public static byte[] process(boolean encrypt, String transformation, byte[] input, String key, String iv) throws Exception {
        Cipher cipher = Cipher.getInstance(transformations(transformation));
        String algorithm = transformation.substring(0, transformation.indexOf('/'));

        if ("RSA".equals(algorithm)) {
            // RSA 的密钥是 PEM 正文（去头尾后的 base64）
            if (encrypt) {
                PublicKey publicKey = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(decodeKey(key)));
                cipher.init(Cipher.ENCRYPT_MODE, publicKey);
            } else {
                PrivateKey privateKey = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(decodeKey(key)));
                cipher.init(Cipher.DECRYPT_MODE, privateKey);
            }
            return cipher.doFinal(input);
        }

        SecretKeySpec keySpec = buildSecretKey(algorithm, key);
        int mode = encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE;

        // GCM 用 GCMParameterSpec，其余需要 IV 的模式用 IvParameterSpec，ECB 不带 IV
        if (transformation.contains("/ECB/")) {
            cipher.init(mode, keySpec);
        } else if (transformation.contains("/GCM/")) {
            cipher.init(mode, keySpec, new GCMParameterSpec(128, deriveIv(iv, key, 12)));
        } else {
            cipher.init(mode, keySpec, new IvParameterSpec(deriveIv(iv, key, 16)));
        }
        return cipher.doFinal(input);
    }

    // 兼容写法补全：只写 AES 时按 AES/ECB/PKCS5Padding 处理
    private static String transformations(String transformation) {
        if (transformation == null || transformation.isEmpty()) return "AES/ECB/PKCS5Padding";
        if (transformation.indexOf('/') < 0) return transformation + "/ECB/PKCS5Padding";
        return transformation;
    }

    // AES 需要 16/24/32 字节密钥，长度不合法时用 SHA-256 派生；DESede 固定 24 字节
    private static SecretKeySpec buildSecretKey(String algorithm, String key) throws Exception {
        if (key == null) throw new IllegalArgumentException("密钥为空");
        byte[] raw = key.getBytes(StandardCharsets.UTF_8);

        if (algorithm.startsWith("AES")) {
            byte[] keyBytes;
            if (raw.length == 16 || raw.length == 24 || raw.length == 32) keyBytes = raw;
            else keyBytes = sha256(raw);  // 派生 32 字节
            return new SecretKeySpec(keyBytes, "AES");
        }
        if (algorithm.startsWith("DESede")) {
            byte[] keyBytes = raw.length == 24 ? raw : Arrays.copyOf(sha256(raw), 24);
            return new SecretKeySpec(keyBytes, "DESede");
        }
        if (algorithm.startsWith("DES")) {
            byte[] keyBytes = raw.length == 8 ? raw : Arrays.copyOf(sha256(raw), 8);
            return new SecretKeySpec(keyBytes, "DES");
        }
        // 其它算法按原样交给 JDK
        return new SecretKeySpec(raw, algorithm);
    }

    // IV 未填时由密钥派生，保证同一密钥加密/解密可复现；填了但不是标准长度同样派生
    private static byte[] deriveIv(String iv, String key, int length) throws Exception {
        byte[] ivBytes = iv == null || iv.isEmpty() ? null : iv.getBytes(StandardCharsets.UTF_8);
        byte[] source = ivBytes != null ? ivBytes : key.getBytes(StandardCharsets.UTF_8);
        if (ivBytes != null && ivBytes.length == length) return ivBytes;
        return Arrays.copyOf(sha256(source), length);
    }

    private static byte[] sha256(byte[] data) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(data);
    }

    // RSA 密钥允许带 PEM 头尾与换行，统一清洗后再解码
    private static byte[] decodeKey(String key) {
        String clean = key == null ? "" : key
                .replaceAll("-----BEGIN [^-]+-----", "")
                .replaceAll("-----END [^-]+-----", "")
                .replaceAll("\\s", "");
        return Base64.decode(clean, Base64.DEFAULT);
    }

    // 十六进制编解码（大写输入兼容）
    public static class Hex {
        private static final char[] DIGITS = "0123456789abcdef".toCharArray();

        public static String encode(byte[] bytes) {
            char[] chars = new char[bytes.length * 2];
            for (int i = 0; i < bytes.length; i++) {
                int value = bytes[i] & 0xFF;
                chars[i * 2] = DIGITS[value >>> 4];
                chars[i * 2 + 1] = DIGITS[value & 0x0F];
            }
            return new String(chars);
        }

        public static byte[] decode(String hex) {
            String clean = hex == null ? "" : hex.replaceAll("\\s", "");
            if (clean.length() % 2 != 0) throw new IllegalArgumentException("十六进制长度不是偶数");
            byte[] bytes = new byte[clean.length() / 2];
            for (int i = 0; i < bytes.length; i++) {
                int high = Character.digit(clean.charAt(i * 2), 16);
                int low = Character.digit(clean.charAt(i * 2 + 1), 16);
                if (high < 0 || low < 0) throw new IllegalArgumentException("不是合法的十六进制文本");
                bytes[i] = (byte) ((high << 4) | low);
            }
            return bytes;
        }
    }
}
