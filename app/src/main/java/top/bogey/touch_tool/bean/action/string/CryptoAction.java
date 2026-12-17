package top.bogey.touch_tool.bean.action.string;

import android.util.Base64;

import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.CalculateAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.CryptoUtil;

// 通用加解密：摘要、对称与非对称加解密，编码可选 Base64/HEX
public class CryptoAction extends CalculateAction {
    private final transient Pin modePin = new NotLinkAblePin(new PinSingleSelect(R.array.crypto_mode), R.string.crypto_action_mode);
    private final transient Pin textPin = new Pin(new PinString(), R.string.crypto_action_text);
    private final transient Pin digestPin = new Pin(new PinSingleSelect(R.array.string_encrypt_type), R.string.crypto_action_digest, false, false, true);
    private final transient Pin cipherPin = new Pin(new PinSingleSelect(R.array.crypto_cipher), R.string.crypto_action_cipher, false, false, true);
    private final transient Pin keyPin = new Pin(new PinString(), R.string.crypto_action_key, false, false, true);
    private final transient Pin ivPin = new Pin(new PinString(), R.string.crypto_action_iv, false, false, true);
    private final transient Pin encodingPin = new Pin(new PinSingleSelect(R.array.crypto_encoding), R.string.crypto_action_encoding, false, false, true);
    private final transient Pin resultPin = new Pin(new PinString(), R.string.crypto_action_result, true);
    private final transient Pin successPin = new Pin(new PinBoolean(), R.string.crypto_action_success, true);

    public CryptoAction() {
        super(ActionType.CRYPTO);
        addPins(modePin, textPin, digestPin, cipherPin, keyPin, ivPin, encodingPin, resultPin, successPin);
    }

    public CryptoAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(modePin, textPin, digestPin, cipherPin, keyPin, ivPin, encodingPin, resultPin, successPin);
    }

    @Override
    public void calculate(TaskRunnable runnable, Pin pin) {
        PinSingleSelect mode = modePin.getValue();
        PinString text = getPinValue(runnable, textPin);

        resultPin.getValue(PinString.class).setValue("");
        successPin.getValue(PinBoolean.class).setValue(false);

        String value = text.getValue();
        if (value == null) return;

        try {
            String result;
            if (mode.getIndex() == 0) {
                // 摘要：算法取自摘要针脚（MD5 / SHA-1 / SHA-256）
                result = CryptoUtil.digest(digestPin.getValue(PinSingleSelect.class).getValue(), value);
            } else {
                PinSingleSelect cipher = cipherPin.getValue();
                PinString key = getPinValue(runnable, keyPin);
                PinString iv = getPinValue(runnable, ivPin);
                PinSingleSelect encoding = encodingPin.getValue();

                boolean encrypt = mode.getIndex() == 1;
                byte[] input = encrypt ? value.getBytes(StandardCharsets.UTF_8) : decodeResult(value, encoding.getIndex());
                byte[] output = CryptoUtil.process(encrypt, cipher.getValue(), input, key.getValue(), iv.getValue());
                result = encodeResult(output, encoding.getIndex());
            }
            resultPin.getValue(PinString.class).setValue(result);
            successPin.getValue(PinBoolean.class).setValue(true);
        } catch (Throwable e) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.crypto_action_error, String.valueOf(e.getMessage())));
        }
    }

    // 编码选项：0 Base64、1 HEX
    private static String encodeResult(byte[] bytes, int index) {
        if (index == 1) return CryptoUtil.Hex.encode(bytes);
        return Base64.encodeToString(bytes, Base64.NO_WRAP);
    }

    private static byte[] decodeResult(String text, int index) {
        if (index == 1) return CryptoUtil.Hex.decode(text);
        return Base64.decode(text, Base64.DEFAULT);
    }
}
