#include <android/log.h>
#include <jni.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstdio>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#ifdef SOLSON_HAS_MTMD
#include "llama.h"
#include "common.h"
#include "mtmd.h"
#include "mtmd-helper.h"
#endif

namespace {

constexpr const char * TAG = "SolSonVision";
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

std::mutex g_vision_mutex;
std::atomic<bool> g_vision_abort{false};
std::atomic<bool> g_vision_backend_init{false};

#ifdef SOLSON_HAS_MTMD
llama_model * g_v_model = nullptr;
llama_context * g_v_ctx = nullptr;
mtmd_context * g_mtmd_ctx = nullptr;
std::string g_loaded_v_model;
std::string g_loaded_mmproj;

void unload_vision_locked() {
    if (g_mtmd_ctx != nullptr) {
        mtmd_free(g_mtmd_ctx);
        g_mtmd_ctx = nullptr;
    }
    if (g_v_ctx != nullptr) {
        llama_free(g_v_ctx);
        g_v_ctx = nullptr;
    }
    if (g_v_model != nullptr) {
        llama_model_free(g_v_model);
        g_v_model = nullptr;
    }
    g_loaded_v_model.clear();
    g_loaded_mmproj.clear();
}

bool vision_abort_cb(void * /*data*/) {
    return g_vision_abort.load(std::memory_order_relaxed);
}

struct VisionAbortGuard {
    llama_context * ctx;
    ~VisionAbortGuard() {
        if (ctx != nullptr) {
            llama_set_abort_callback(ctx, nullptr, nullptr);
        }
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
    return "{\"ok\":false,\"answer\":\"\",\"cancelled\":false,\"error\":\"" + escape_json(msg) + "\"}";
}

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_solson_inference_nativeengine_NativeVisionBridge_nativeProbe(
        JNIEnv * env,
        jobject /*thiz*/) {
#ifdef SOLSON_HAS_MTMD
    return std_to_jstring(env,
        "{\"linked\":true,\"backend\":\"llama_mtmd\",\"detail\":\"Native llama.cpp multimodal (mtmd/clip) bridge linked.\"}"
    );
#else
    return std_to_jstring(env,
        "{\"linked\":false,\"backend\":\"none\",\"detail\":\"solson_vision built without mtmd headers.\"}"
    );
#endif
}

JNIEXPORT jstring JNICALL
Java_com_solson_inference_nativeengine_NativeVisionBridge_nativeLoadVisionModel(
        JNIEnv * env,
        jobject /*thiz*/,
        jstring jModelPath,
        jstring jProjectorPath,
        jint jThreads,
        jint jCtx) {
    const std::string model_path = jstring_to_std(env, jModelPath);
    const std::string proj_path = jstring_to_std(env, jProjectorPath);

    if (model_path.empty() || access(model_path.c_str(), R_OK) != 0) {
        return std_to_jstring(env, make_error_json("Vision model GGUF missing or unreadable."));
    }
    if (proj_path.empty() || access(proj_path.c_str(), R_OK) != 0) {
        return std_to_jstring(env, make_error_json("Vision projector (mmproj) GGUF missing or unreadable."));
    }

#ifdef SOLSON_HAS_MTMD
    std::lock_guard<std::mutex> lock(g_vision_mutex);
    if (!g_vision_backend_init.exchange(true)) {
        if (!ggml_backend_reg_count()) {
            ggml_backend_load_all();
        }
        llama_backend_init();
    }
    if (g_mtmd_ctx && g_loaded_v_model == model_path && g_loaded_mmproj == proj_path) {
        return std_to_jstring(env, "{\"ok\":true,\"error\":\"\"}");
    }
    unload_vision_locked();

    const int32_t safe_threads = std::clamp((int32_t) jThreads, 1, 8);
    const uint32_t safe_ctx = (uint32_t) std::clamp((int32_t) jCtx, 512, 2048);

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;
    mparams.load_mode = LLAMA_LOAD_MODE_MMAP;
    mparams.check_tensors = false;

    llama_model * model = llama_model_load_from_file(model_path.c_str(), mparams);
    if (!model) {
        return std_to_jstring(env, make_error_json("Failed to load multimodal GGUF model."));
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = safe_ctx;
    cparams.n_batch = 256;
    cparams.n_ubatch = 128;
    cparams.n_seq_max = 1;
    cparams.n_threads = safe_threads;
    cparams.n_threads_batch = safe_threads;
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;

    llama_context * ctx = llama_init_from_model(model, cparams);
    if (!ctx) {
        llama_model_free(model);
        return std_to_jstring(env, make_error_json("Failed to create multimodal KV context."));
    }

    mtmd_context_params vp = mtmd_context_params_default();
    vp.use_gpu = false;
    vp.n_threads = safe_threads;
    vp.print_timings = false;
    vp.warmup = false;

    mtmd_context * mctx = mtmd_init_from_file(proj_path.c_str(), model, vp);
    if (!mctx) {
        llama_free(ctx);
        llama_model_free(model);
        return std_to_jstring(env, make_error_json("Failed to initialize mmproj vision projector."));
    }

    g_v_model = model;
    g_v_ctx = ctx;
    g_mtmd_ctx = mctx;
    g_loaded_v_model = model_path;
    g_loaded_mmproj = proj_path;
    LOGI("Loaded multimodal vision model + mmproj (threads=%d, ctx=%u)", safe_threads, safe_ctx);
    return std_to_jstring(env, "{\"ok\":true,\"error\":\"\"}");
#else
    (void) jThreads;
    (void) jCtx;
    return std_to_jstring(env, make_error_json("mtmd multimodal support is not compiled in this binary."));
#endif
}

JNIEXPORT void JNICALL
Java_com_solson_inference_nativeengine_NativeVisionBridge_nativeUnloadVisionModel(
        JNIEnv * /*env*/,
        jobject /*thiz*/) {
    g_vision_abort.store(true, std::memory_order_relaxed);
#ifdef SOLSON_HAS_MTMD
    std::lock_guard<std::mutex> lock(g_vision_mutex);
    unload_vision_locked();
#endif
    g_vision_abort.store(false, std::memory_order_relaxed);
}

JNIEXPORT void JNICALL
Java_com_solson_inference_nativeengine_NativeVisionBridge_nativeRequestAbort(
        JNIEnv * /*env*/,
        jobject /*thiz*/) {
    g_vision_abort.store(true, std::memory_order_relaxed);
}

JNIEXPORT jstring JNICALL
Java_com_solson_inference_nativeengine_NativeVisionBridge_nativeAnalyzeFrames(
        JNIEnv * env,
        jobject /*thiz*/,
        jstring jPrompt,
        jobjectArray jFrameBytesArray,
        jintArray jWidths,
        jintArray jHeights,
        jlongArray jTimestampsMs,
        jint jMaxTokens) {
#ifdef SOLSON_HAS_MTMD
    const std::string prompt_raw = jstring_to_std(env, jPrompt);
    if (!jFrameBytesArray || !jWidths || !jHeights) {
        return std_to_jstring(env, make_error_json("No image frames provided."));
    }

    const jsize raw_frame_count = env->GetArrayLength(jFrameBytesArray);
    const jsize width_count = env->GetArrayLength(jWidths);
    const jsize height_count = env->GetArrayLength(jHeights);
    if (raw_frame_count <= 0 || width_count < raw_frame_count || height_count < raw_frame_count) {
        return std_to_jstring(env, make_error_json("Invalid frame array or mismatched dimension array lengths."));
    }
    const jsize frame_count = std::min<jsize>(raw_frame_count, 6);

    std::lock_guard<std::mutex> lock(g_vision_mutex);
    if (!g_v_model || !g_v_ctx || !g_mtmd_ctx) {
        return std_to_jstring(env, make_error_json("Vision model is not loaded."));
    }

    g_vision_abort.store(false, std::memory_order_relaxed);
    llama_set_abort_callback(g_v_ctx, vision_abort_cb, nullptr);
    VisionAbortGuard abort_guard{g_v_ctx};

    std::vector<jint> widths(frame_count);
    std::vector<jint> heights(frame_count);
    std::vector<jlong> timestamps(frame_count, 0);
    env->GetIntArrayRegion(jWidths, 0, frame_count, widths.data());
    env->GetIntArrayRegion(jHeights, 0, frame_count, heights.data());
    if (jTimestampsMs) {
        const jsize ts_count = std::min<jsize>(env->GetArrayLength(jTimestampsMs), frame_count);
        if (ts_count > 0) {
            env->GetLongArrayRegion(jTimestampsMs, 0, ts_count, timestamps.data());
        }
    }

    std::vector<mtmd_bitmap *> bitmaps;
    std::vector<int64_t> decoded_timestamps;
    bitmaps.reserve(frame_count);
    decoded_timestamps.reserve(frame_count);

    for (jsize i = 0; i < frame_count; ++i) {
        auto jbuf = static_cast<jbyteArray>(env->GetObjectArrayElement(jFrameBytesArray, i));
        if (!jbuf) continue;
        const jsize len = env->GetArrayLength(jbuf);
        const int w = widths[i];
        const int h = heights[i];
        if (w <= 0 || h <= 0 || w > 2048 || h > 2048) {
            env->DeleteLocalRef(jbuf);
            continue;
        }
        const size_t expected = static_cast<size_t>(w) * static_cast<size_t>(h) * 3u;
        if (len <= 0 || static_cast<size_t>(len) != expected) {
            env->DeleteLocalRef(jbuf);
            continue;
        }
        std::vector<unsigned char> rgb(expected);
        env->GetByteArrayRegion(jbuf, 0, len, reinterpret_cast<jbyte *>(rgb.data()));
        env->DeleteLocalRef(jbuf);
        // mtmd_bitmap_init copies RGB pixels internally; rgb vector is released each iteration to cut peak RAM.
        mtmd_bitmap * bmp = mtmd_bitmap_init(static_cast<uint32_t>(w), static_cast<uint32_t>(h), rgb.data());
        if (bmp) {
            bitmaps.push_back(bmp);
            decoded_timestamps.push_back(static_cast<int64_t>(timestamps[i]));
        }
    }

    if (bitmaps.empty()) {
        return std_to_jstring(env, make_error_json("Failed to decode RGB image frame buffers."));
    }

    const int32_t decoded_frames = static_cast<int32_t>(bitmaps.size());
    const char * marker = mtmd_default_marker();
    std::ostringstream prompt_builder;
    if (decoded_frames > 1) {
        prompt_builder << "Ordered frames from a video/media sequence (" << decoded_frames << " frames):\n";
        for (int32_t i = 0; i < decoded_frames; ++i) {
            const int64_t sec = std::max<int64_t>(0, decoded_timestamps[i] / 1000);
            const int64_t mm = sec / 60;
            const int64_t ss = sec % 60;
            char tbuf[32];
            std::snprintf(tbuf, sizeof(tbuf), "%02lld:%02lld", static_cast<long long>(mm), static_cast<long long>(ss));
            prompt_builder << "[Frame " << (i + 1) << " @ " << tbuf << "] " << marker << "\n";
        }
        prompt_builder << "Describe events in chronological order and answer the question:\n";
    } else {
        prompt_builder << marker << "\n";
    }
    prompt_builder << prompt_raw;
    const std::string full_prompt = prompt_builder.str();

    mtmd_input_text input_text = {};
    input_text.text = full_prompt.c_str();
    input_text.text_len = full_prompt.size();
    input_text.add_special = true;
    input_text.parse_special = true;

    mtmd_input_chunks * chunks = mtmd_input_chunks_init();
    const int32_t tok_rc = mtmd_tokenize(g_mtmd_ctx, chunks, &input_text, bitmaps.data(), bitmaps.size());

    for (auto * bmp : bitmaps) {
        mtmd_bitmap_free(bmp);
    }
    bitmaps.clear();

    if (tok_rc != 0) {
        mtmd_input_chunks_free(chunks);
        return std_to_jstring(env, make_error_json("Multimodal tokenization failed."));
    }

    llama_memory_clear(llama_get_memory(g_v_ctx), false);
    llama_pos new_n_past = 0;
    const int32_t eval_rc = mtmd_helper_eval_chunks(
        g_mtmd_ctx,
        g_v_ctx,
        chunks,
        /*n_past=*/0,
        /*seq_id=*/0,
        /*n_batch=*/128,
        /*logits_last=*/true,
        &new_n_past
    );
    mtmd_input_chunks_free(chunks);

    if (eval_rc != 0) {
        const bool cancelled = g_vision_abort.load(std::memory_order_relaxed);
        return std_to_jstring(env,
            cancelled ? "{\"ok\":false,\"answer\":\"\",\"cancelled\":true,\"frames\":0,\"error\":\"Cancelled\"}"
                      : make_error_json("Failed evaluating vision embeddings.")
        );
    }

    const llama_pos n_ctx_limit = static_cast<llama_pos>(llama_n_ctx(g_v_ctx));
    const llama_vocab * vocab = llama_model_get_vocab(g_v_model);
    const int32_t max_available = std::max<int32_t>(0, static_cast<int32_t>(n_ctx_limit - new_n_past - 1));
    const int32_t gen_limit = std::min(std::clamp((int32_t) jMaxTokens, 16, 512), max_available);

    llama_sampler * smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.2f));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(42));

    std::string answer;
    llama_pos cur_pos = new_n_past;
    bool was_cancelled = false;
    common_batch single_batch(g_v_ctx);

    for (int32_t i = 0; i < gen_limit; ++i) {
        if (g_vision_abort.load(std::memory_order_relaxed)) {
            was_cancelled = true;
            break;
        }
        if (cur_pos >= n_ctx_limit - 1) {
            break;
        }
        const llama_token tok = llama_sampler_sample(smpl, g_v_ctx, -1);
        llama_sampler_accept(smpl, tok);
        if (llama_vocab_is_eog(vocab, tok)) {
            break;
        }
        char piece_buf[128] = {0};
        const int32_t n = llama_token_to_piece(vocab, tok, piece_buf, sizeof(piece_buf) - 1, 0, false);
        if (n > 0) {
            answer.append(piece_buf, static_cast<size_t>(n));
        }
        single_batch.clear();
        single_batch.add(tok, cur_pos, 0, true);
        if (llama_process(g_v_ctx, LLAMA_PROCESS_TYPE_DECODE, single_batch.get()) != 0) {
            was_cancelled = g_vision_abort.load(std::memory_order_relaxed);
            break;
        }
        cur_pos++;
    }

    llama_sampler_free(smpl);

    std::ostringstream res;
    res << "{\"ok\":true,\"answer\":\"" << escape_json(answer)
        << "\",\"cancelled\":" << (was_cancelled ? "true" : "false")
        << ",\"frames\":" << decoded_frames
        << ",\"error\":\"\"}";
    return std_to_jstring(env, res.str());
#else
    (void) jPrompt;
    (void) jFrameBytesArray;
    (void) jWidths;
    (void) jHeights;
    (void) jTimestampsMs;
    (void) jMaxTokens;
    return std_to_jstring(env, make_error_json("mtmd vision backend not compiled in this binary."));
#endif
}

JNIEXPORT void JNICALL
Java_com_solson_inference_nativeengine_NativeVisionBridge_nativeShutdown(
        JNIEnv * /*env*/,
        jobject /*thiz*/) {
    g_vision_abort.store(true, std::memory_order_relaxed);
#ifdef SOLSON_HAS_MTMD
    std::lock_guard<std::mutex> lock(g_vision_mutex);
    unload_vision_locked();
#endif
}

} // extern "C"
