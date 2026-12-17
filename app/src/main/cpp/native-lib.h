#pragma once

#include <android/bitmap.h>
#include <jni.h>
#include <opencv2/opencv.hpp>
#include <string>
#include <vector>

inline std::string jstring_to_cpp_string(JNIEnv *env, jstring jstr) {
    if (!jstr) {
        return "";
    }
    const jclass stringClass = env->GetObjectClass(jstr);
    const jmethodID getBytes = env->GetMethodID(stringClass, "getBytes", "(Ljava/lang/String;)[B");
    const auto stringJbytes = (jbyteArray) env->CallObjectMethod(jstr, getBytes, env->NewStringUTF("UTF-8"));

    auto length = (size_t) env->GetArrayLength(stringJbytes);
    jbyte *pBytes = env->GetByteArrayElements(stringJbytes, nullptr);

    std::string ret = std::string(reinterpret_cast<char *>(pBytes), length);
    env->ReleaseByteArrayElements(stringJbytes, pBytes, JNI_ABORT);

    env->DeleteLocalRef(stringJbytes);
    env->DeleteLocalRef(stringClass);
    return ret;
}

inline jstring cpp_string_to_jstring(JNIEnv *env, std::string str) {
    auto *data = str.c_str();
    jclass strClass = env->FindClass("java/lang/String");
    jmethodID strClassInitMethodID = env->GetMethodID(strClass, "<init>", "([BLjava/lang/String;)V");

    jbyteArray bytes = env->NewByteArray(strlen(data));
    env->SetByteArrayRegion(bytes, 0, strlen(data), reinterpret_cast<const jbyte *>(data));

    jstring encoding = env->NewStringUTF("UTF-8");
    jstring res = (jstring) (env->NewObject(strClass, strClassInitMethodID, bytes, encoding));

    env->DeleteLocalRef(strClass);
    env->DeleteLocalRef(encoding);
    env->DeleteLocalRef(bytes);

    return res;
}

inline jfloatArray cpp_array_to_jfloatarray(JNIEnv *env, const float *buf, int64_t len) {
    if (len == 0) {
        return env->NewFloatArray(0);
    }
    jfloatArray result = env->NewFloatArray(len);
    env->SetFloatArrayRegion(result, 0, len, buf);
    return result;
}

inline jintArray cpp_array_to_jintarray(JNIEnv *env, const int *buf, int64_t len) {
    jintArray result = env->NewIntArray(len);
    env->SetIntArrayRegion(result, 0, len, buf);
    return result;
}

inline jbyteArray cpp_array_to_jbytearray(JNIEnv *env, const int8_t *buf, int64_t len) {
    jbyteArray result = env->NewByteArray(len);
    env->SetByteArrayRegion(result, 0, len, buf);
    return result;
}

inline jlongArray int64_vector_to_jlongarray(JNIEnv *env, const std::vector<int64_t> &vec) {
    jlongArray result = env->NewLongArray(vec.size());
    jlong *buf = new jlong[vec.size()];
    for (size_t i = 0; i < vec.size(); ++i) {
        buf[i] = (jlong) vec[i];
    }
    env->SetLongArrayRegion(result, 0, vec.size(), buf);
    delete[] buf;
    return result;
}

inline std::vector<int64_t> jlongarray_to_int64_vector(JNIEnv *env, jlongArray data) {
    int data_size = env->GetArrayLength(data);
    jlong *data_ptr = env->GetLongArrayElements(data, nullptr);
    std::vector<int64_t> data_vec(data_ptr, data_ptr + data_size);
    env->ReleaseLongArrayElements(data, data_ptr, 0);
    return data_vec;
}

inline std::vector<int> jintarray_to_int_vector(JNIEnv *env, jintArray data) {
    int data_size = env->GetArrayLength(data);
    jint *data_ptr = env->GetIntArrayElements(data, nullptr);
    std::vector<int> data_vec(data_ptr, data_ptr + data_size);
    env->ReleaseIntArrayElements(data, data_ptr, 0);
    return data_vec;
}

inline std::vector<float> jfloatarray_to_float_vector(JNIEnv *env, jfloatArray data) {
    int data_size = env->GetArrayLength(data);
    jfloat *data_ptr = env->GetFloatArrayElements(data, nullptr);
    std::vector<float> data_vec(data_ptr, data_ptr + data_size);
    env->ReleaseFloatArrayElements(data, data_ptr, 0);
    return data_vec;
}

// 锁定期只读 Bitmap 的实际行跨度，解锁前把需要保留的数据写入独立 Mat。
class LockedRgba {
    JNIEnv *env;
    jobject bitmap;
    cv::Mat pixels;
    bool locked = false;

public:
    LockedRgba(JNIEnv *env, jobject bitmap) : env(env), bitmap(bitmap) {
        AndroidBitmapInfo info{};
        void *data = nullptr;
        if (bitmap && AndroidBitmap_getInfo(env, bitmap, &info) == ANDROID_BITMAP_RESULT_SUCCESS &&
            info.format == ANDROID_BITMAP_FORMAT_RGBA_8888 &&
            AndroidBitmap_lockPixels(env, bitmap, &data) == ANDROID_BITMAP_RESULT_SUCCESS) {
            locked = true;
            if (data) pixels = cv::Mat(info.height, info.width, CV_8UC4, data, info.stride);
        }
    }

    LockedRgba(const LockedRgba &) = delete;
    LockedRgba &operator=(const LockedRgba &) = delete;

    ~LockedRgba() {
        if (locked) AndroidBitmap_unlockPixels(env, bitmap);
    }

    const cv::Mat &view() const { return pixels; }
};

// 识别源图直接从 RGBA 转目标色彩空间，省去整帧清零和复制。
inline cv::Mat readBitmapColors(JNIEnv *env, jobject bitmap, int code = cv::COLOR_RGBA2BGR) {
    LockedRgba locked(env, bitmap);
    cv::Mat colors;
    if (!locked.view().empty()) cv::cvtColor(locked.view(), colors, code);
    return colors;
}

inline cv::Mat bitmap_to_cv_mat(JNIEnv *env, jobject bitmap, int code) {
    AndroidBitmapInfo info;
    int result = AndroidBitmap_getInfo(env, bitmap, &info);
    if (result != ANDROID_BITMAP_RESULT_SUCCESS) {
        return cv::Mat{};
    }
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
        return cv::Mat{};
    }
    unsigned char *srcData = nullptr;
    AndroidBitmap_lockPixels(env, bitmap, (void **) &srcData);
    cv::Mat mat = cv::Mat::zeros(info.height, info.width, CV_8UC4);
    memcpy(mat.data, srcData, info.height * info.width * 4);
    AndroidBitmap_unlockPixels(env, bitmap);
    cv::cvtColor(mat, mat, code);
    return mat;
}

// 读取为 3 通道 BGR；若位图存在半透明像素，同时输出 8UC1 掩码（alpha > 127 为 255），
// 透明 PNG 模板靠掩码只比较可见像素，避免透明区域的垃圾颜色造成假匹配
inline cv::Mat rgba_to_bgr_with_mask(const cv::Mat &rgba, cv::Mat &mask) {
    mask.release();
    if (rgba.empty()) return {};

    bool hasAlpha = false;
    for (int y = 0; y < rgba.rows && !hasAlpha; ++y) {
        const unsigned char *row = rgba.ptr<unsigned char>(y);
        for (int x = 0; x < rgba.cols; ++x) {
            if (row[x * 4 + 3] < 255) {
                hasAlpha = true;
                break;
            }
        }
    }

    if (hasAlpha) {
        cv::Mat alpha;
        cv::extractChannel(rgba, alpha, 3);
        cv::threshold(alpha, mask, 127, 255, cv::THRESH_BINARY);
        // 完全透明不能当作不透明黑图匹配。
        if (cv::countNonZero(mask) == 0) return {};
    }

    cv::Mat bgr;
    cv::cvtColor(rgba, bgr, cv::COLOR_RGBA2BGR);
    return bgr;
}

// 已持有像素锁时复用上面的转换，避免二次加锁。
inline cv::Mat bitmap_to_cv_mat_with_mask(JNIEnv *env, jobject bitmap, cv::Mat &mask) {
    LockedRgba locked(env, bitmap);
    return rgba_to_bgr_with_mask(locked.view(), mask);
}
