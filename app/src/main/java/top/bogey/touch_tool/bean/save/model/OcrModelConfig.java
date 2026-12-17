package top.bogey.touch_tool.bean.save.model;

// OCR 检测阶段可调参数：缺省值与旧版硬编码一致，旧存档没有这些字段时按默认值读取
public class OcrModelConfig extends ModelConfig {
    public final static float DEFAULT_DET_THRESHOLD = 0.1f;
    public final static float DEFAULT_BOX_SCORE = 0.3f;
    public final static float DEFAULT_UNCLIP_RATIO = 1.5f;

    private float detThreshold = DEFAULT_DET_THRESHOLD;
    private float boxScore = DEFAULT_BOX_SCORE;
    private float unclipRatio = DEFAULT_UNCLIP_RATIO;

    public OcrModelConfig(String modelName) {
        super(modelName);
    }

    // Gson 反序列化不走构造器，字段可能是 0，取值时兜住非法值
    public float getDetThreshold() {
        return detThreshold > 0f && detThreshold <= 1f ? detThreshold : DEFAULT_DET_THRESHOLD;
    }

    public void setDetThreshold(float detThreshold) {
        this.detThreshold = detThreshold;
    }

    public float getBoxScore() {
        return boxScore > 0f && boxScore <= 1f ? boxScore : DEFAULT_BOX_SCORE;
    }

    public void setBoxScore(float boxScore) {
        this.boxScore = boxScore;
    }

    public float getUnclipRatio() {
        return unclipRatio > 0f && unclipRatio <= 10f ? unclipRatio : DEFAULT_UNCLIP_RATIO;
    }

    public void setUnclipRatio(float unclipRatio) {
        this.unclipRatio = unclipRatio;
    }
}
