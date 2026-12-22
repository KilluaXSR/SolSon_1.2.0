#include <android/log.h>
#include <jni.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#ifdef SOLSON_HAS_SD_CPP
#include "stable-diffusion.h"
#endif

namespace {

constexpr const char * TAG = "SolSonSD";
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

std::mutex g_sd_mutex;
std::atomic<bool> g_sd_abort{false};
std::atomic<int32_t> g_sd_total_steps{0};

#ifdef SOLSON_HAS_SD_CPP
sd_ctx_t * g_sd_ctx = nullptr;
std::string g_loaded_model_path;
#endif

struct ProgressBridge {
    JNIEnv * env = nullptr;
    jobject callback = nullptr;
    jmethodID on_progress = nullptr;
};

#ifdef SOLSON_HAS_SD_CPP
struct ProgressCallbackGuard {
    ~ProgressCallbackGuard() {
        sd_set_progress_callback(nullptr, nullptr);
    }
};
#endif

std::string jstring_to_std(JNIEnv * env, jstring jstr) {
    if (!jstr) return {};
    const char * utf = env->GetStringUTFChars(jstr, nullptr);
    if (!utf) return {};
    std::string out(utf);
    env->ReleaseStringUTFChars(jstr, utf);
    return out;
}

jstring std_to_jstring(JNIEnv * env, const std::string & s) {
    std::vector<jchar> utf16;
    utf16.reserve(s.size());
    const unsigned char * bytes = reinterpret_cast<const unsigned char *>(s.data());
    const size_t len = s.size();
    size_t i = 0;
    while (i < len) {
        uint32_t cp = 0xFFFD;
        unsigned char b0 = bytes[i];
        if (b0 < 0x80) {
            cp = b0;
            i += 1;
        } else if ((b0 & 0xE0) == 0xC0 && i + 1 < len && (bytes[i + 1] & 0xC0) == 0x80) {
            cp = ((b0 & 0x1F) << 6) | (bytes[i + 1] & 0x3F);
            if (cp < 0x80) cp = 0xFFFD;
            i += 2;
        } else if ((b0 & 0xF0) == 0xE0 && i + 2 < len &&
                   (bytes[i + 1] & 0xC0) == 0x80 && (bytes[i + 2] & 0xC0) == 0x80) {
            cp = ((b0 & 0x0F) << 12) | ((bytes[i + 1] & 0x3F) << 6) | (bytes[i + 2] & 0x3F);
            if (cp < 0x800 || (cp >= 0xD800 && cp <= 0xDFFF)) cp = 0xFFFD;
            i += 3;
        } else if ((b0 & 0xF8) == 0xF0 && i + 3 < len &&
                   (bytes[i + 1] & 0xC0) == 0x80 && (bytes[i + 2] & 0xC0) == 0x80 &&
                   (bytes[i + 3] & 0xC0) == 0x80) {
            cp = ((b0 & 0x07) << 18) | ((bytes[i + 1] & 0x3F) << 12) |
                 ((bytes[i + 2] & 0x3F) << 6) | (bytes[i + 3] & 0x3F);
            if (cp < 0x10000 || cp > 0x10FFFF) cp = 0xFFFD;
            i += 4;
        } else {
            i += 1;
        }
        if (cp <= 0xFFFF) {
            utf16.push_back(static_cast<jchar>(cp));
        } else {
            cp -= 0x10000;
            utf16.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
            utf16.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
        }
    }
    return env->NewString(utf16.empty() ? reinterpret_cast<const jchar *>(u"") : utf16.data(), static_cast<jsize>(utf16.size()));
}

std::string escape_json(const std::string & input) {
    std::ostringstream os;
    for (unsigned char c : input) {
        switch (c) {
            case '\"': os << "\\\""; break;
            case '\\': os << "\\\\"; break;
            case '\b': os << "\\b"; break;
            case '\f': os << "\\f"; break;
            case '\n': os << "\\n"; break;
            case '\r': os << "\\r"; break;
            case '\t': os << "\\t"; break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                    os << buf;
                } else {
                    os << static_cast<char>(c);
                }
        }
    }
    return os.str();
}

std::string make_error_json(const std::string & msg) {
    return "{\"ok\":false,\"cancelled\":false,\"error\":\"" + escape_json(msg) + "\"}";
}

#ifdef SOLSON_HAS_SD_CPP
void sd_log_callback(enum sd_log_level_t level, const char * text, void * /*data*/) {
    if (!text) return;
    int prio = ANDROID_LOG_DEBUG;
    switch (level) {
        case SD_LOG_ERROR: prio = ANDROID_LOG_ERROR; break;
        case SD_LOG_WARN:  prio = ANDROID_LOG_WARN;  break;
        case SD_LOG_INFO:  prio = ANDROID_LOG_INFO;  break;
        default: return;
    }
    __android_log_write(prio, TAG, text);
}

void sd_progress_callback(int step, int steps, float /*time*/, void * data) {
    auto * bridge = static_cast<ProgressBridge *>(data);
    if (bridge && bridge->env && bridge->callback && bridge->on_progress) {
        bridge->env->CallVoidMethod(bridge->callback, bridge->on_progress, (jint) step, (jint) steps);
        if (bridge->env->ExceptionCheck()) {
            bridge->env->ExceptionClear();
        }
    }
    g_sd_total_steps.store(steps, std::memory_order_relaxed);
}

void unload_locked() {
    if (g_sd_ctx != nullptr) {
        free_sd_ctx(g_sd_ctx);
        g_sd_ctx = nullptr;
    }
    g_loaded_model_path.clear();
}
#endif

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_solson_inference_nativeengine_NativeStableDiffusionBridge_nativeInit(
        JNIEnv * /*env*/,
        jobject /*thiz*/,
        jstring /*jNativeLibDir*/) {
#ifdef SOLSON_HAS_SD_CPP
    sd_set_log_callback(sd_log_callback, nullptr);
    LOGI("SolSon stable-diffusion.cpp bridge initialized");
#else
    LOGW("SolSon stable-diffusion.cpp bridge compiled without SOLSON_HAS_SD_CPP");
#endif
}

JNIEXPORT jstring JNICALL
Java_com_solson_inference_nativeengine_NativeStableDiffusionBridge_nativeProbe(
        JNIEnv * env,
        jobject /*thiz*/) {
#ifdef SOLSON_HAS_SD_CPP
    return std_to_jstring(env, "{\"linked\":true,\"backend\":\"stable-diffusion.cpp\",\"detail\":\"Native stable-diffusion.cpp ARM64 bridge linked and ready for compatible GGUF/safetensors weights.\"}");
#else
    return std_to_jstring(env, "{\"linked\":false,\"backend\":\"none\",\"detail\":\"libsolson_sd compiled without stable-diffusion.cpp sources.\"}");
#endif
}

JNIEXPORT jstring JNICALL
Java_com_solson_inference_nativeengine_NativeStableDiffusionBridge_nativeLoadModel(
        JNIEnv * env,
        jobject /*thiz*/,
        jstring jModelPath,
        jint jThreads) {
    const std::string model_path = jstring_to_std(env, jModelPath);
    if (model_path.empty() || access(model_path.c_str(), R_OK) != 0) {
        return std_to_jstring(env, make_error_json("Image generation model file missing or unreadable."));
    }
#ifdef SOLSON_HAS_SD_CPP
    std::lock_guard<std::mutex> lock(g_sd_mutex);
    if (g_sd_ctx != nullptr && g_loaded_model_path == model_path) {
        return std_to_jstring(env, "{\"ok\":true,\"error\":\"\"}");
    }
    unload_locked();

    const int32_t safe_threads = std::clamp((int32_t) jThreads, 1, 8);
    sd_ctx_params_t params;
    sd_ctx_params_init(&params);
    params.model_path = model_path.c_str();
    params.n_threads = safe_threads;
    params.vae_decode_only = true;
    params.free_params_immediately = true;
    params.offload_params_to_cpu = true;
    params.keep_clip_on_cpu = true;
    params.keep_vae_on_cpu = true;
    params.wtype = SD_TYPE_COUNT; // respect quantized weights inside file
    params.rng_type = STD_DEFAULT_RNG;

    g_sd_ctx = new_sd_ctx(&params);
    if (!g_sd_ctx) {
        return std_to_jstring(env, make_error_json(
            "Failed to initialize stable-diffusion.cpp context (check RAM headroom or model format compatibility)."
        ));
    }
    g_loaded_model_path = model_path;
    LOGI("Loaded diffusion model: %s (threads=%d)", model_path.c_str(), safe_threads);
    return std_to_jstring(env, "{\"ok\":true,\"error\":\"\"}");
#else
    (void) jThreads;
    return std_to_jstring(env, make_error_json("stable-diffusion.cpp backend not compiled into this binary."));
#endif
}

JNIEXPORT void JNICALL
Java_com_solson_inference_nativeengine_NativeStableDiffusionBridge_nativeUnloadModel(
        JNIEnv * /*env*/,
        jobject /*thiz*/) {
    g_sd_abort.store(true, std::memory_order_relaxed);
#ifdef SOLSON_HAS_SD_CPP
    std::lock_guard<std::mutex> lock(g_sd_mutex);
    unload_locked();
#endif
    g_sd_abort.store(false, std::memory_order_relaxed);
}

JNIEXPORT void JNICALL
Java_com_solson_inference_nativeengine_NativeStableDiffusionBridge_nativeRequestAbort(
        JNIEnv * /*env*/,
        jobject /*thiz*/) {
    g_sd_abort.store(true, std::memory_order_relaxed);
}

JNIEXPORT jbyteArray JNICALL
Java_com_solson_inference_nativeengine_NativeStableDiffusionBridge_nativeGenerateImageRgb(
        JNIEnv * env,
        jobject /*thiz*/,
        jstring jPrompt,
        jstring jNegativePrompt,
        jint jWidth,
        jint jHeight,
        jint jSteps,
        jfloat jCfgScale,
        jlong jSeed,
        jobject jCallback) {
#ifdef SOLSON_HAS_SD_CPP
    const std::string prompt = jstring_to_std(env, jPrompt);
    const std::string neg = jstring_to_std(env, jNegativePrompt);
    if (prompt.empty()) {
        return nullptr;
    }

    std::lock_guard<std::mutex> lock(g_sd_mutex);
    if (!g_sd_ctx) {
        return nullptr;
    }

    g_sd_abort.store(false, std::memory_order_relaxed);

    jclass cb_cls = jCallback ? env->GetObjectClass(jCallback) : nullptr;
    jmethodID mid_prog = cb_cls ? env->GetMethodID(cb_cls, "onStepProgress", "(II)V") : nullptr;
    if (cb_cls) {
        env->DeleteLocalRef(cb_cls);
    }

    ProgressBridge bridge;
    bridge.env = env;
    bridge.callback = jCallback;
    bridge.on_progress = mid_prog;
    sd_set_progress_callback(sd_progress_callback, &bridge);
    ProgressCallbackGuard callback_guard;

    const int32_t safe_w = std::max(256, std::clamp((int32_t) jWidth, 256, 768) & ~63);
    const int32_t safe_h = std::max(256, std::clamp((int32_t) jHeight, 256, 768) & ~63);
    const int32_t safe_steps = std::clamp((int32_t) jSteps, 1, 32);

    if (g_sd_abort.load(std::memory_order_relaxed)) {
        return nullptr;
    }

    sd_img_gen_params_t gen;
    sd_img_gen_params_init(&gen);
    gen.prompt = prompt.c_str();
    gen.negative_prompt = neg.c_str();
    gen.width = safe_w;
    gen.height = safe_h;
    gen.sample_params.sample_steps = safe_steps;
    gen.sample_params.guidance.txt_cfg = std::clamp((float) jCfgScale, 1.0f, 15.0f);
    gen.sample_params.sample_method = EULER_A_SAMPLE_METHOD;
    gen.seed = (int64_t) jSeed;
    gen.batch_count = 1;
    gen.vae_tiling_params.enabled = true; // lower peak RAM on 4 GB devices

    // Note: upstream sd_progress_cb_t returns void, so cancellation takes effect
    // immediately upon return of generate_image() and discards the output buffer.
    sd_image_t * images = generate_image(g_sd_ctx, &gen);

    if (!images || !images[0].data || g_sd_abort.load(std::memory_order_relaxed)) {
        if (images) {
            if (images[0].data) free(images[0].data);
            free(images);
        }
        return nullptr;
    }

    const uint32_t out_w = images[0].width;
    const uint32_t out_h = images[0].height;
    const uint32_t out_ch = images[0].channel;
    const bool valid_dims = (out_w > 0 && out_h > 0 && out_w <= 2048 && out_h <= 2048 && (out_ch == 3 || out_ch == 4));
    jbyteArray out = nullptr;
    if (valid_dims) {
        const size_t expected_bytes = static_cast<size_t>(out_w) *
                                      static_cast<size_t>(out_h) *
                                      static_cast<size_t>(out_ch);
        if (expected_bytes > 0 && expected_bytes <= static_cast<size_t>(INT32_MAX - 12)) {
            // Pack header [width(4), height(4), channel(4)] + raw pixels for lossless Kotlin Bitmap encoding
            const jsize total_size = static_cast<jsize>(12 + expected_bytes);
            out = env->NewByteArray(total_size);
            if (out != nullptr) {
                int32_t header[3] = {
                    static_cast<int32_t>(out_w),
                    static_cast<int32_t>(out_h),
                    static_cast<int32_t>(out_ch)
                };
                env->SetByteArrayRegion(out, 0, 12, reinterpret_cast<const jbyte *>(header));
                env->SetByteArrayRegion(out, 12, static_cast<jsize>(expected_bytes),
                                        reinterpret_cast<const jbyte *>(images[0].data));
            }
        }
    }

    free(images[0].data);
    free(images);
    return out;
#else
    (void) env;
    (void) jPrompt;
    (void) jNegativePrompt;
    (void) jWidth;
    (void) jHeight;
    (void) jSteps;
    (void) jCfgScale;
    (void) jSeed;
    (void) jCallback;
    return nullptr;
#endif
}

JNIEXPORT void JNICALL
Java_com_solson_inference_nativeengine_NativeStableDiffusionBridge_nativeShutdown(
        JNIEnv * /*env*/,
        jobject /*thiz*/) {
    g_sd_abort.store(true, std::memory_order_relaxed);
#ifdef SOLSON_HAS_SD_CPP
    std::lock_guard<std::mutex> lock(g_sd_mutex);
    unload_locked();
#endif
}

} // extern "C"
