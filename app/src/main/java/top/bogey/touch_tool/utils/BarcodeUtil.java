package top.bogey.touch_tool.utils;

import android.graphics.Bitmap;
import android.graphics.Rect;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

// MLKit 条码识别：二维码与常见一维码（EAN/UPC/Code128/Code39/ITF/DataMatrix/Aztec 等）
public class BarcodeUtil {
    private static final long TIMEOUT_SECONDS = 10;

    // 识别器常驻复用，重复创建代价较大
    private static BarcodeScanner scanner;

    // 单条识别结果：原始文本、码制名称、在图片中的区域
    public record BarcodeInfo(String text, String format, Rect area) {
    }

    // 同步识别，调用方需保证在后台线程执行
    public static List<BarcodeInfo> parse(Bitmap bitmap) throws Exception {
        List<BarcodeInfo> results = new ArrayList<>();
        if (bitmap == null || bitmap.isRecycled()) return results;

        InputImage image = InputImage.fromBitmap(bitmap, 0);
        List<Barcode> barcodes = Tasks.await(getScanner().process(image), TIMEOUT_SECONDS, TimeUnit.SECONDS);
        for (Barcode barcode : barcodes) {
            String text = barcode.getRawValue();
            if (text == null || text.isEmpty()) text = barcode.getDisplayValue();
            if (text == null) text = "";
            Rect box = barcode.getBoundingBox();
            results.add(new BarcodeInfo(text, formatName(barcode.getFormat()), box == null ? new Rect() : box));
        }
        return results;
    }

    private static synchronized BarcodeScanner getScanner() {
        if (scanner == null) scanner = BarcodeScanning.getClient();
        return scanner;
    }

    // 码制常量是位标志，逐项翻译成可读名称
    public static String formatName(int format) {
        return switch (format) {
            case Barcode.FORMAT_CODE_128 -> "CODE_128";
            case Barcode.FORMAT_CODE_39 -> "CODE_39";
            case Barcode.FORMAT_CODE_93 -> "CODE_93";
            case Barcode.FORMAT_CODABAR -> "CODABAR";
            case Barcode.FORMAT_DATA_MATRIX -> "DATA_MATRIX";
            case Barcode.FORMAT_EAN_13 -> "EAN_13";
            case Barcode.FORMAT_EAN_8 -> "EAN_8";
            case Barcode.FORMAT_ITF -> "ITF";
            case Barcode.FORMAT_QR_CODE -> "QR_CODE";
            case Barcode.FORMAT_UPC_A -> "UPC_A";
            case Barcode.FORMAT_UPC_E -> "UPC_E";
            case Barcode.FORMAT_PDF417 -> "PDF417";
            case Barcode.FORMAT_AZTEC -> "AZTEC";
            default -> "UNKNOWN";
        };
    }
}
