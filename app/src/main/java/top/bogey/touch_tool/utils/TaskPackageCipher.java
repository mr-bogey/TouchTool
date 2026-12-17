package top.bogey.touch_tool.utils;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

// 任务包加密：8 字节文件头 + 盐 + IV + AES-GCM 密文；混淆级，用于防止随手改任务代码
public class TaskPackageCipher {
    // 文件头魔数，固定 8 字节，导入时据此判断是否是加密包
    public final static byte[] MAGIC = {'T', 'T', 'E', 'N', 'C', '0', '0', '1'};
    private final static int SALT_LENGTH = 16;
    private final static int IV_LENGTH = 12;
    private final static int TAG_BITS = 128;
    private final static int ITERATIONS = 20000;
    private final static int KEY_BITS = 256;

    private TaskPackageCipher() {
    }

    public static boolean isEncrypted(byte[] data) {
        if (data == null || data.length < MAGIC.length + SALT_LENGTH + IV_LENGTH) return false;
        for (int i = 0; i < MAGIC.length; i++) {
            if (data[i] != MAGIC[i]) return false;
        }
        return true;
    }

    // 加密：口令派生 256 位密钥，随机盐与 IV 一并写进文件头之后
    public static byte[] encrypt(byte[] plain, String password) throws Exception {
        if (password == null || password.isEmpty()) throw new IllegalArgumentException("口令为空");

        byte[] salt = new byte[SALT_LENGTH];
        byte[] iv = new byte[IV_LENGTH];
        SecureRandom random = new SecureRandom();
        random.nextBytes(salt);
        random.nextBytes(iv);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt), new GCMParameterSpec(TAG_BITS, iv));
        byte[] cipherText = cipher.doFinal(plain == null ? new byte[0] : plain);

        byte[] output = new byte[MAGIC.length + SALT_LENGTH + IV_LENGTH + cipherText.length];
        System.arraycopy(MAGIC, 0, output, 0, MAGIC.length);
        System.arraycopy(salt, 0, output, MAGIC.length, SALT_LENGTH);
        System.arraycopy(iv, 0, output, MAGIC.length + SALT_LENGTH, IV_LENGTH);
        System.arraycopy(cipherText, 0, output, MAGIC.length + SALT_LENGTH + IV_LENGTH, cipherText.length);
        return output;
    }

    // 解密：口令错或文件被改过都会抛异常（GCM 校验失败）
    public static byte[] decrypt(byte[] data, String password) throws Exception {
        if (!isEncrypted(data)) throw new IllegalArgumentException("不是加密任务包");
        if (password == null || password.isEmpty()) throw new IllegalArgumentException("口令为空");

        byte[] salt = new byte[SALT_LENGTH];
        byte[] iv = new byte[IV_LENGTH];
        System.arraycopy(data, MAGIC.length, salt, 0, SALT_LENGTH);
        System.arraycopy(data, MAGIC.length + SALT_LENGTH, iv, 0, IV_LENGTH);

        int offset = MAGIC.length + SALT_LENGTH + IV_LENGTH;
        byte[] cipherText = new byte[data.length - offset];
        System.arraycopy(data, offset, cipherText, 0, cipherText.length);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), new GCMParameterSpec(TAG_BITS, iv));
        return cipher.doFinal(cipherText);
    }

    public static byte[] decrypt(byte[] data, char[] password) throws Exception {
        return decrypt(data, password == null ? null : new String(password));
    }

    // 口令 → 密钥：PBKDF2-HMAC-SHA256，迭代 2 万次
    private static SecretKeySpec deriveKey(String password, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_BITS);
        SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        byte[] key = factory.generateSecret(spec).getEncoded();
        return new SecretKeySpec(key, "AES");
    }

    // 加密包文件名后缀
    public static String encryptedFileName(String baseName) {
        String name = baseName == null || baseName.isEmpty() ? "task" : baseName;
        return name + ".ttp";
    }

    static String describeMagic() {
        return new String(MAGIC, StandardCharsets.US_ASCII);
    }
}
