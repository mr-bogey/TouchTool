package top.bogey.touch_tool.utils;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public class TaskPackageCipherTest {
    private static final String PASSWORD = "tt-test-123";

    @Test
    public void roundTrip() throws Exception {
        byte[] plain = "{\"tasks\":[]}".getBytes(StandardCharsets.UTF_8);

        byte[] encrypted = TaskPackageCipher.encrypt(plain, PASSWORD);
        assertTrue(TaskPackageCipher.isEncrypted(encrypted));
        assertNotEquals(plain.length, encrypted.length);
        assertArrayEquals(plain, TaskPackageCipher.decrypt(encrypted, PASSWORD));
    }

    @Test
    public void samePlainProducesDifferentCipher() throws Exception {
        byte[] plain = "same".getBytes(StandardCharsets.UTF_8);
        byte[] first = TaskPackageCipher.encrypt(plain, PASSWORD);
        byte[] second = TaskPackageCipher.encrypt(plain, PASSWORD);

        // 随机盐与 IV：同样内容两次加密结果不同，但都能解回原文
        assertFalse(Arrays.equals(first, second));
        assertArrayEquals(plain, TaskPackageCipher.decrypt(second, PASSWORD));
    }

    @Test(expected = Exception.class)
    public void wrongPasswordFails() throws Exception {
        byte[] encrypted = TaskPackageCipher.encrypt("secret".getBytes(StandardCharsets.UTF_8), PASSWORD);
        TaskPackageCipher.decrypt(encrypted, "wrong-password");
    }

    @Test(expected = Exception.class)
    public void tamperedContentFails() throws Exception {
        byte[] encrypted = TaskPackageCipher.encrypt("secret".getBytes(StandardCharsets.UTF_8), PASSWORD);
        // 改密文最后一个字节：GCM 校验必须失败
        encrypted[encrypted.length - 1] ^= 0x01;
        TaskPackageCipher.decrypt(encrypted, PASSWORD);
    }

    @Test
    public void detectsPlainJson() {
        assertFalse(TaskPackageCipher.isEncrypted("{\"tasks\":[]}".getBytes(StandardCharsets.UTF_8)));
        assertFalse(TaskPackageCipher.isEncrypted(new byte[0]));
        assertFalse(TaskPackageCipher.isEncrypted(null));
    }

    @Test
    public void encryptedFileNameHasSuffix() {
        assertTrue(TaskPackageCipher.encryptedFileName("我的任务").endsWith(".ttp"));
        assertTrue(TaskPackageCipher.encryptedFileName(null).endsWith(".ttp"));
    }
}
