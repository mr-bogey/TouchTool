package top.bogey.touch_tool.utils;

import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.model.ZipParameters;
import net.lingala.zip4j.model.enums.CompressionLevel;
import net.lingala.zip4j.model.enums.CompressionMethod;
import net.lingala.zip4j.model.enums.EncryptionMethod;

import java.io.File;

// zip 压缩与解压，参数由动作卡传入
public class ZipUtil {
    private ZipUtil() {
    }

    // 压缩：source 可以是文件或目录（目录连同子目录一起打包）；target 为 .zip 文件
    public static void compress(File source, File target, String password, int level) throws Exception {
        if (source == null || !source.exists()) throw new IllegalArgumentException("源路径不存在");
        if (target == null) throw new IllegalArgumentException("目标路径为空");

        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IllegalArgumentException("无法创建目标目录");

        boolean encrypted = password != null && !password.isEmpty();
        ZipFile zipFile = encrypted ? new ZipFile(target, password.toCharArray()) : new ZipFile(target);

        ZipParameters parameters = new ZipParameters();
        parameters.setCompressionMethod(CompressionMethod.DEFLATE);
        parameters.setCompressionLevel(toLevel(level));
        if (encrypted) {
            parameters.setEncryptFiles(true);
            parameters.setEncryptionMethod(EncryptionMethod.ZIP_STANDARD);
        }

        if (source.isDirectory()) zipFile.addFolder(source, parameters);
        else zipFile.addFile(source, parameters);
    }

    // 解压：source 为 .zip 文件，target 为解压目录（不存在时自动创建）
    public static void extract(File source, File target, String password) throws Exception {
        if (source == null || !source.exists()) throw new IllegalArgumentException("压缩包不存在");
        if (target == null) throw new IllegalArgumentException("目标路径为空");

        if (!target.exists() && !target.mkdirs()) throw new IllegalArgumentException("无法创建解压目录");

        boolean encrypted = password != null && !password.isEmpty();
        ZipFile zipFile = encrypted ? new ZipFile(source, password.toCharArray()) : new ZipFile(source);
        zipFile.extractAll(target.getAbsolutePath());
    }

    // 压缩级别选项：0 最快、1 标准、2 更高、3 最强
    private static CompressionLevel toLevel(int index) {
        return switch (index) {
            case 0 -> CompressionLevel.FASTEST;
            case 2 -> CompressionLevel.HIGHER;
            case 3 -> CompressionLevel.MAXIMUM;
            default -> CompressionLevel.NORMAL;
        };
    }
}
