#include <android/log.h>
#include <jni.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#include "llama.h"
#include "common.h"
#include "chat.h"
#include "sampling.h"
#include "json.h"

namespace {

constexpr const char * TAG = "SolSonLlama";

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

void android_llama_log(enum ggml_log_level level, const char * text, void * /*user_data*/) {
    if (!text) return;
    int prio = ANDROID_LOG_DEBUG;
    switch (level) {
        case GGML_LOG_LEVEL_ERROR: prio = ANDROID_LOG_ERROR; break;
        case GGML_LOG_LEVEL_WARN:  prio = ANDROID_LOG_WARN;  break;
        case GGML_LOG_LEVEL_INFO:  prio = ANDROID_LOG_INFO;  break;
        default: return; // keep debug/cont quiet on release/normal logs
    }
    __android_log_write(prio, TAG, text);
}

std::mutex g_engine_mutex;
std::atomic<bool> g_backend_initialized{false};
std::atomic<bool> g_abort_requested{false};

llama_model * g_model = nullptr;
llama_context * g_ctx = nullptr;
common_chat_templates_ptr g_chat_templates;
bool g_supports_thinking_toggle = false;
int32_t g_n_batch = 256;
int32_t g_n_ubatch = 128;
llama_tokens g_cached_prompt_tokens;

struct ProcessMemMb {
    int64_t rss_mb = 0;
    int64_t peak_rss_mb = 0;
};

ProcessMemMb read_process_mem_mb() {
    ProcessMemMb out;
    FILE * f = std::fopen("/proc/self/status", "r");
    if (!f) return out;
    char line[256];
    long long val_kb = 0;
    while (std::fgets(line, sizeof(line), f)) {
        if (std::sscanf(line, "VmHWM: %lld kB", &val_kb) == 1) {
            out.peak_rss_mb = val_kb > 0 ? static_cast<int64_t>(val_kb / 1024) : 0;
        } else if (std::sscanf(line, "VmRSS: %lld kB", &val_kb) == 1) {
            out.rss_mb = val_kb > 0 ? static_cast<int64_t>(val_kb / 1024) : 0;
        }
    }
    std::fclose(f);
    if (out.peak_rss_mb == 0) out.peak_rss_mb = out.rss_mb;
    return out;
}

struct AbortCallbackGuard {
    llama_context * ctx;
    ~AbortCallbackGuard() {
        if (ctx != nullptr) {
            llama_set_abort_callback(ctx, nullptr, nullptr);
        }
    }
};

std::string detect_simd_features() {
    std::vector<std::string> feats;
    #if defined(__aarch64__)
    feats.emplace_back("neon");
    #endif
    if (ggml_cpu_has_dotprod()) feats.emplace_back("dotprod");
    if (ggml_cpu_has_fp16_va()) feats.emplace_back("fp16");
    if (ggml_cpu_has_matmul_int8()) feats.emplace_back("i8mm");
    if (ggml_cpu_has_sve()) feats.emplace_back("sve");
    std::ostringstream os;
    for (size_t i = 0; i < feats.size(); ++i) {
        if (i > 0) os << "+";
        os << feats[i];
    }
    return os.str();
}

enum ggml_type parse_kv_cache_type(const std::string & wire) {
    if (wire == "q8_0") return GGML_TYPE_Q8_0;
    if (wire == "q4_0") return GGML_TYPE_Q4_0;
    return GGML_TYPE_F16;
}

const char * kv_cache_type_to_wire(enum ggml_type t) {
    switch (t) {
        case GGML_TYPE_Q8_0: return "q8_0";
        case GGML_TYPE_Q4_0: return "q4_0";
        default: return "f16";
    }
}

bool solson_abort_callback(void * /*data*/) {
    return g_abort_requested.load(std::memory_order_relaxed);
}

void unload_locked() {
    g_cached_prompt_tokens.clear();
    g_chat_templates.reset();
    g_supports_thinking_toggle = false;
    if (g_ctx != nullptr) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
}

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

std::string make_error_json(const std::string & msg) {
    common_json obj = common_json::object();
    obj["ok"] = false;
    obj["error"] = msg;
    return obj.dump_safe();
}

void notify_callback(JNIEnv * env, jobject callback, jmethodID mid, int32_t arg1, int32_t arg2 = 0, bool two_args = false) {
    if (!callback || !mid) return;
    if (two_args) {
        env->CallVoidMethod(callback, mid, (jint) arg1, (jint) arg2);
    } else {
        env->CallVoidMethod(callback, mid, (jint) arg1);
    }
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }
}

bool decode_tokens_chunked(
        llama_context * ctx,
        const llama_tokens & tokens,
        int32_t start_index,
        int32_t batch_size,
        bool logits_on_last) {
    common_batch batch(ctx);
    const int32_t total = (int32_t) tokens.size();
    const int32_t step = std::max(1, batch_size);

    for (int32_t i = std::max(0, start_index); i < total; i += step) {
        if (g_abort_requested.load(std::memory_order_relaxed)) {
            return false;
        }
        const int32_t chunk = std::min(step, total - i);
        batch.clear();
        for (int32_t j = 0; j < chunk; ++j) {
            const bool want_logits = logits_on_last && (i + j == total - 1);
            batch.add(tokens[i + j], (llama_pos) (i + j), 0, want_logits);
        }
        const int32_t rc = llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get());
        if (rc != 0) {
            LOGW("decode_tokens_chunked: llama_process returned %d", rc);
            return false;
        }
    }
    return true;
}

// Buffers partial control-token prefixes across token pieces so leaked markers like
// "<|im_" + "start|>assistant" never appear in output, while preserving markers inside
// Markdown fenced (```) or inline (`) code spans.
class StreamingTemplateFilter {
public:
    static const std::vector<std::string> & control_tokens() {
        static const std::vector<std::string> kTokens = {
            "<|im_start|>assistant\n",
            "<|im_start|>assistant",
            "<|im_start|>user\n",
            "<|im_start|>user",
            "<|im_start|>system\n",
            "<|im_start|>system",
            "<|im_start|>",
            "<|im_end|>",
            "<|endoftext|>",
            "<|begin_of_text|>",
            "<|end_of_text|>",
            "<|eot_id|>",
            "<|start_header_id|>assistant<|end_header_id|>",
            "<|start_header_id|>user<|end_header_id|>",
            "<|start_header_id|>system<|end_header_id|>",
            "<|start_header_id|>",
            "<|end_header_id|>",
            "<｜begin▁of▁sentence｜>",
            "<｜end▁of▁sentence｜>",
            "<｜Assistant｜>",
            "<｜User｜>",
            "</s>"
        };
        return kTokens;
    }

    static bool is_turn_stop_token(const std::string & tok) {
        return tok == "<|im_end|>" ||
               tok == "<|im_start|>user\n" ||
               tok == "<|im_start|>user" ||
               tok == "<|eot_id|>" ||
               tok == "<|end_of_text|>" ||
               tok == "<|start_header_id|>user<|end_header_id|>" ||
               tok == "<｜end▁of▁sentence｜>" ||
               tok == "<｜User｜>" ||
               tok == "<|endoftext|>" ||
               tok == "</s>";
    }

    bool hit_stop() const { return hit_stop_; }

    std::string push(const std::string & chunk) {
        if (chunk.empty()) return {};
        pending_ += chunk;
        return drain(false);
    }

    std::string finish() {
        return drain(true);
    }

private:
    static size_t max_token_len() {
        static size_t max_len = 0;
        if (max_len == 0) {
            for (const auto & t : control_tokens()) {
                if (t.size() > max_len) max_len = t.size();
            }
        }
        return max_len;
    }

    std::string drain(bool flush) {
        std::string out;
        size_t i = 0;
        const size_t n = pending_.size();
        const size_t max_len = max_token_len();
        const auto & tokens = control_tokens();

        while (i < n) {
            if (!in_inline_ && n - i >= 3 && pending_.compare(i, 3, "```") == 0) {
                in_fence_ = !in_fence_;
                out.append("```");
                i += 3;
                continue;
            }
            if (!flush && !in_inline_ && (n - i) < 3 && std::string("```").rfind(pending_.substr(i), 0) == 0) {
                break;
            }
            if (!in_fence_ && pending_[i] == '`') {
                in_inline_ = !in_inline_;
                out.push_back('`');
                i += 1;
                continue;
            }
            if (!in_fence_ && !in_inline_) {
                size_t matched_len = 0;
                for (const auto & tok : tokens) {
                    if (n - i >= tok.size() && pending_.compare(i, tok.size(), tok) == 0) {
                        matched_len = tok.size();
                        if (is_turn_stop_token(tok)) {
                            hit_stop_ = true;
                        }
                        break;
                    }
                }
                if (matched_len > 0) {
                    i += matched_len;
                    if (hit_stop_) {
                        pending_.clear();
                        return out;
                    }
                    continue;
                }
                if (!flush) {
                    const size_t rem = n - i;
                    if (rem < max_len) {
                        bool is_prefix = false;
                        for (const auto & tok : tokens) {
                            if (tok.size() > rem && tok.compare(0, rem, pending_, i, rem) == 0) {
                                is_prefix = true;
                                break;
                            }
                        }
                        if (is_prefix) {
                            break;
                        }
                    }
                }
            }
            out.push_back(pending_[i]);
            i += 1;
        }
        pending_.erase(0, i);
        return out;
    }

    std::string pending_;
    bool in_fence_ = false;
    bool in_inline_ = false;
    bool hit_stop_ = false;
};

std::string strip_control_tokens_outside_code(const std::string & input) {
    StreamingTemplateFilter filter;
    std::string cleaned = filter.push(input);
    cleaned += filter.finish();
    return cleaned;
}

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_solson_inference_nativeengine_NativeLlamaBridge_nativeInit(
        JNIEnv * env,
        jobject /*thiz*/,
        jstring jNativeLibDir) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (g_backend_initialized.load()) {
        return;
    }
    llama_log_set(android_llama_log, nullptr);
    const std::string lib_dir = jstring_to_std(env, jNativeLibDir);
    LOGI("Initializing llama.cpp backends (nativeLibraryDir=%s)", lib_dir.c_str());
    if (!ggml_backend_reg_count()) {
        ggml_backend_load_all();
    }
    llama_backend_init();
    g_backend_initialized.store(true);
    LOGI("SolSon llama.cpp backend initialized");
}

JNIEXPORT jstring JNICALL
Java_com_solson_inference_nativeengine_NativeLlamaBridge_nativeValidateGguf(
        JNIEnv * env,
        jobject /*thiz*/,
        jstring jModelPath) {
    const std::string path = jstring_to_std(env, jModelPath);
    if (path.empty() || access(path.c_str(), R_OK) != 0) {
        common_json obj = common_json::object();
        obj["valid"] = false;
        obj["error"] = "Model file does not exist or is not readable";
        return std_to_jstring(env, obj.dump_safe());
    }

    std::lock_guard<std::mutex> lock(g_engine_mutex);
    llama_model_params mparams = llama_model_default_params();
    mparams.vocab_only = true;
    mparams.check_tensors = false;
    mparams.load_mode = LLAMA_LOAD_MODE_NONE;

    llama_model * probe = llama_model_load_from_file(path.c_str(), mparams);
    if (!probe) {
        common_json obj = common_json::object();
        obj["valid"] = false;
        obj["error"] = "Failed to parse GGUF header and vocabulary";
        return std_to_jstring(env, obj.dump_safe());
    }

    char arch_buf[128] = {0};
    llama_model_meta_val_str(probe, "general.architecture", arch_buf, sizeof(arch_buf));

    const llama_vocab * vocab = llama_model_get_vocab(probe);
    const int32_t vocab_size = vocab ? llama_vocab_n_tokens(vocab) : 0;
    const int32_t n_ctx_train = llama_model_n_ctx_train(probe);
    const char * raw_tmpl = llama_model_chat_template(probe, nullptr);
    const bool has_template = (raw_tmpl != nullptr && raw_tmpl[0] != '\0');

    bool supports_thinking = false;
    if (has_template) {
        try {
            auto tmpls = common_chat_templates_init(probe, "");
            if (tmpls) {
                supports_thinking = common_chat_templates_support_enable_thinking(tmpls.get());
            }
        } catch (const std::exception & e) {
            LOGW("Template verification warning: %s", e.what());
        }
    }

    llama_model_free(probe);

    common_json obj = common_json::object();
    obj["valid"] = true;
    obj["arch"] = std::string(arch_buf);
    obj["vocabSize"] = (int64_t) vocab_size;
    obj["nCtxTrain"] = (int64_t) n_ctx_train;
    obj["hasChatTemplate"] = has_template;
    obj["supportsEnableThinking"] = supports_thinking;
    obj["error"] = "";
    return std_to_jstring(env, obj.dump_safe());
}

JNIEXPORT jstring JNICALL
Java_com_solson_inference_nativeengine_NativeLlamaBridge_nativeLoadModel(
        JNIEnv * env,
        jobject /*thiz*/,
        jstring jModelPath,
        jint nCtx,
        jint nBatch,
        jint nUbatch,
        jint nThreads,
        jint nThreadsBatch,
        jstring jKvCacheType) {
    const std::string path = jstring_to_std(env, jModelPath);
    const std::string kv_wire = jstring_to_std(env, jKvCacheType);
    if (path.empty() || access(path.c_str(), R_OK) != 0) {
        return std_to_jstring(env, make_error_json("Model file missing or unreadable"));
    }

    std::lock_guard<std::mutex> lock(g_engine_mutex);
    // Strict single-model-in-RAM policy: always unload existing model/context first.
    unload_locked();

    const int64_t t_start = ggml_time_us();

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;
    mparams.load_mode = LLAMA_LOAD_MODE_MMAP;
    mparams.check_tensors = false;

    llama_model * model = llama_model_load_from_file(path.c_str(), mparams);
    if (!model) {
        return std_to_jstring(env, make_error_json("Native model allocation failed (check available RAM or GGUF integrity)"));
    }

    const int32_t trained_ctx = std::max(256, llama_model_n_ctx_train(model));
    const uint32_t target_ctx = (uint32_t) std::clamp((int32_t) nCtx, 256, std::min(4096, trained_ctx));
    const uint32_t target_batch = (uint32_t) std::clamp((int32_t) nBatch, 32, std::min(512, (int32_t) target_ctx));
    const uint32_t target_ubatch = (uint32_t) std::clamp((int32_t) nUbatch, 32, (int32_t) target_batch);
    const int32_t safe_threads = std::clamp((int32_t) nThreads, 1, 8);
    const int32_t safe_threads_batch = std::clamp((int32_t) nThreadsBatch, 1, 8);
    const enum ggml_type kv_type = parse_kv_cache_type(kv_wire);

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = target_ctx;
    cparams.n_batch = target_batch;
    cparams.n_ubatch = target_ubatch;
    cparams.n_seq_max = 1;
    cparams.n_threads = safe_threads;
    cparams.n_threads_batch = safe_threads_batch;
    cparams.type_k = kv_type;
    cparams.type_v = kv_type;
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
    cparams.no_perf = false;

    enum ggml_type actual_kv_type = kv_type;
    llama_context * ctx = llama_init_from_model(model, cparams);
    if (!ctx && kv_type != GGML_TYPE_F16) {
        // Explicit fallback to FP16 KV cache if quantized KV is unsupported; surfaced to Kotlin/UI.
        cparams.type_k = GGML_TYPE_F16;
        cparams.type_v = GGML_TYPE_F16;
        actual_kv_type = GGML_TYPE_F16;
        ctx = llama_init_from_model(model, cparams);
        if (ctx) {
            LOGW("KV cache type %s unsupported for model; fell back to f16", kv_wire.c_str());
        }
    }
    if (!ctx) {
        llama_model_free(model);
        return std_to_jstring(env, make_error_json("Native KV context allocation failed (try lower context length)"));
    }

    common_chat_templates_ptr tmpls;
    bool supports_thinking = false;
    try {
        tmpls = common_chat_templates_init(model, "");
        if (tmpls) {
            supports_thinking = common_chat_templates_support_enable_thinking(tmpls.get());
        }
    } catch (const std::exception & e) {
        LOGW("Chat template init fallback: %s", e.what());
    }

    g_model = model;
    g_ctx = ctx;
    g_chat_templates = std::move(tmpls);
    g_supports_thinking_toggle = supports_thinking;
    g_n_batch = (int32_t) llama_n_batch(ctx);
    g_n_ubatch = (int32_t) llama_n_ubatch(ctx);
    g_cached_prompt_tokens.clear();

    const int64_t load_ms = (ggml_time_us() - t_start) / 1000;
    const uint32_t actual_ctx = llama_n_ctx(ctx);
    const std::string actual_kv_wire = kv_cache_type_to_wire(actual_kv_type);

    LOGI("Loaded model in %lld ms (actual_ctx=%u, batch=%d, ubatch=%d, kv=%s, simd=%s, thinking_toggle=%d)",
         (long long) load_ms, actual_ctx, g_n_batch, g_n_ubatch, actual_kv_wire.c_str(),
         detect_simd_features().c_str(), supports_thinking ? 1 : 0);

    common_json obj = common_json::object();
    obj["ok"] = true;
    obj["supportsThinkingToggle"] = supports_thinking;
    obj["nCtxActual"] = (int64_t) actual_ctx;
    obj["actualKvCacheType"] = actual_kv_wire;
    obj["loadMs"] = load_ms;
    obj["error"] = "";
    return std_to_jstring(env, obj.dump_safe());
}

JNIEXPORT void JNICALL
Java_com_solson_inference_nativeengine_NativeLlamaBridge_nativeUnloadModel(
        JNIEnv * /*env*/,
        jobject /*thiz*/) {
    g_abort_requested.store(true, std::memory_order_relaxed);
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    unload_locked();
    g_abort_requested.store(false, std::memory_order_relaxed);
}

JNIEXPORT void JNICALL
Java_com_solson_inference_nativeengine_NativeLlamaBridge_nativeRequestAbort(
        JNIEnv * /*env*/,
        jobject /*thiz*/) {
    g_abort_requested.store(true, std::memory_order_relaxed);
}

JNIEXPORT jstring JNICALL
Java_com_solson_inference_nativeengine_NativeLlamaBridge_nativeGenerateChatResponse(
        JNIEnv * env,
        jobject /*thiz*/,
        jstring jMessagesJson,
        jboolean jEnableThinking,
        jboolean jEnablePrefixCache,
        jint jMaxTokens,
        jfloat jTemperature,
        jfloat jTopP,
        jint jTopK,
        jfloat jRepeatPenalty,
        jobject jCallback) {
    const std::string messages_json_str = jstring_to_std(env, jMessagesJson);

    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (!g_model || !g_ctx) {
        return std_to_jstring(env, make_error_json("No model is loaded"));
    }

    jclass cb_cls = jCallback ? env->GetObjectClass(jCallback) : nullptr;
    jmethodID mid_phase = cb_cls ? env->GetMethodID(cb_cls, "onPhase", "(I)V") : nullptr;
    jmethodID mid_tok = cb_cls ? env->GetMethodID(cb_cls, "onTokenCount", "(I)V") : nullptr;
    if (cb_cls) {
        env->DeleteLocalRef(cb_cls);
    }

    g_abort_requested.store(false, std::memory_order_relaxed);
    llama_set_abort_callback(g_ctx, solson_abort_callback, nullptr);
    AbortCallbackGuard abort_guard{g_ctx};

    notify_callback(env, jCallback, mid_phase, 0); // PREPARING_PROMPT

    std::string prompt_str;
    common_chat_params chat_params;
    bool used_jinja_template = false;

    try {
        common_json jmsgs = common_json::parse(messages_json_str);
        if (g_chat_templates) {
            common_chat_templates_inputs inputs;
            inputs.messages = common_chat_msgs_parse_oaicompat(jmsgs);
            inputs.use_jinja = true;
            inputs.add_generation_prompt = true;
            inputs.enable_thinking = (bool) jEnableThinking;
            inputs.reasoning_format = COMMON_REASONING_FORMAT_DEEPSEEK;

            chat_params = common_chat_templates_apply(g_chat_templates.get(), inputs);
            prompt_str = chat_params.prompt.str();
            used_jinja_template = true;
        } else {
            std::ostringstream fallback;
            for (const auto & item : jmsgs) {
                const std::string role = item.value("role", "user");
                const std::string content = item.value("content", "");
                fallback << "<|im_start|>" << role << "\n" << content << "<|im_end|>\n";
            }
            fallback << "<|im_start|>assistant\n";
            if (!jEnableThinking) {
                fallback << "<think>\n\n</think>\n\n";
            }
            prompt_str = fallback.str();
        }
    } catch (const std::exception & e) {
        return std_to_jstring(env, make_error_json(std::string("Prompt construction failed: ") + e.what()));
    }

    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    if (!vocab) {
        return std_to_jstring(env, make_error_json("Model vocabulary unavailable"));
    }

    llama_tokens prompt_tokens = common_tokenize(vocab, prompt_str, /*add_special=*/false, /*parse_special=*/true);
    if (prompt_tokens.empty()) {
        return std_to_jstring(env, make_error_json("Tokenized prompt is empty"));
    }

    const int32_t n_ctx = (int32_t) llama_n_ctx(g_ctx);
    const int32_t max_prompt_tokens = std::max(64, n_ctx - 32);
    bool prompt_truncated = false;
    int32_t dropped_prompt_tokens = 0;
    if ((int32_t) prompt_tokens.size() > max_prompt_tokens) {
        prompt_truncated = true;
        dropped_prompt_tokens = (int32_t) prompt_tokens.size() - max_prompt_tokens;
        const int32_t head_keep = std::min(128, max_prompt_tokens / 4);
        const int32_t tail_keep = max_prompt_tokens - head_keep;
        llama_tokens trimmed;
        trimmed.reserve(max_prompt_tokens);
        trimmed.insert(trimmed.end(), prompt_tokens.begin(), prompt_tokens.begin() + head_keep);
        trimmed.insert(trimmed.end(), prompt_tokens.end() - tail_keep, prompt_tokens.end());
        prompt_tokens.swap(trimmed);
        LOGW("Prompt exceeded safe context window; dropped %d middle tokens (kept %d)",
             dropped_prompt_tokens, max_prompt_tokens);
    }

    // Reuse matching KV prefix across turns when enabled to avoid re-prefilling full chat history.
    int32_t common_prefix = 0;
    if ((bool) jEnablePrefixCache && !g_cached_prompt_tokens.empty()) {
        const size_t min_len = std::min(g_cached_prompt_tokens.size(), prompt_tokens.size());
        while ((size_t) common_prefix < min_len &&
               g_cached_prompt_tokens[common_prefix] == prompt_tokens[common_prefix]) {
            common_prefix++;
        }
        // Always re-evaluate at least the final prompt token so logits are valid for sampling.
        if (common_prefix >= (int32_t) prompt_tokens.size()) {
            common_prefix = std::max(0, (int32_t) prompt_tokens.size() - 1);
        }
    }

    if (common_prefix > 0) {
        llama_memory_seq_rm(llama_get_memory(g_ctx), 0, (llama_pos) common_prefix, -1);
    } else {
        llama_memory_clear(llama_get_memory(g_ctx), false);
    }
    notify_callback(env, jCallback, mid_phase, 1); // PREFILLING

    const int64_t t_prefill_start = ggml_time_us();
    if (!decode_tokens_chunked(g_ctx, prompt_tokens, common_prefix, g_n_batch, /*logits_on_last=*/true)) {
        g_cached_prompt_tokens.clear();
        const bool aborted = g_abort_requested.load(std::memory_order_relaxed);
        if (aborted) {
            common_json obj = common_json::object();
            obj["ok"] = true;
            obj["content"] = "";
            obj["reasoning"] = "";
            obj["cancelled"] = true;
            obj["promptTokens"] = (int64_t) prompt_tokens.size();
            obj["generatedTokens"] = 0;
            obj["prefillMs"] = (ggml_time_us() - t_prefill_start) / 1000;
            obj["decodeMs"] = 0;
            obj["ttftMs"] = 0;
            obj["tokPerSec"] = 0.0;
            obj["truncated"] = prompt_truncated;
            obj["droppedPromptTokens"] = (int64_t) dropped_prompt_tokens;
            obj["error"] = "";
            return std_to_jstring(env, obj.dump_safe());
        }
        return std_to_jstring(env, make_error_json("Prompt prefill failed"));
    }
    if ((bool) jEnablePrefixCache) {
        g_cached_prompt_tokens = prompt_tokens;
    } else {
        g_cached_prompt_tokens.clear();
    }
    const int64_t prefill_ms = std::max<int64_t>(1, (ggml_time_us() - t_prefill_start) / 1000);

    common_params_sampling sparams;
    sparams.temp = jTemperature;
    sparams.top_p = jTopP;
    sparams.top_k = jTopK;
    sparams.penalty_repeat = jRepeatPenalty;
    sparams.penalty_last_n = 64;

    common_sampler * smpl = common_sampler_init(g_model, sparams);
    if (!smpl) {
        return std_to_jstring(env, make_error_json("Failed to initialize native sampler"));
    }

    notify_callback(env, jCallback, mid_phase, 2); // GENERATING

    const int32_t available_slots = std::max(0, n_ctx - (int32_t) prompt_tokens.size() - 1);
    const int32_t gen_limit = std::min((int32_t) jMaxTokens, available_slots);

    common_batch next_batch(g_ctx);
    llama_pos cur_pos = (llama_pos) prompt_tokens.size();
    std::string raw_generated;
    StreamingTemplateFilter stream_filter;
    int32_t generated_count = 0;
    bool was_cancelled = false;

    const int64_t t_decode_start = ggml_time_us();
    int64_t ttft_ms = 0;

    for (int32_t step = 0; step < gen_limit; ++step) {
        if (g_abort_requested.load(std::memory_order_relaxed)) {
            was_cancelled = true;
            break;
        }

        const llama_token tok = common_sampler_sample(smpl, g_ctx, -1);
        common_sampler_accept(smpl, tok, true);

        if (llama_vocab_is_eog(vocab, tok)) {
            break;
        }

        const std::string piece = common_token_to_piece(vocab, tok, /*special=*/false);
        raw_generated += stream_filter.push(piece);
        generated_count++;
        if (generated_count == 1) {
            ttft_ms = std::max<int64_t>(1, (ggml_time_us() - t_prefill_start) / 1000);
        }

        if ((generated_count % 4) == 0 || generated_count == 1) {
            notify_callback(env, jCallback, mid_tok, generated_count);
        }

        if (stream_filter.hit_stop()) {
            break;
        }

        // Check additional template stop strings
        bool hit_stop = false;
        for (const auto & stop : chat_params.additional_stops) {
            if (!stop.empty() && raw_generated.size() >= stop.size() &&
                raw_generated.compare(raw_generated.size() - stop.size(), stop.size(), stop) == 0) {
                raw_generated.erase(raw_generated.size() - stop.size());
                hit_stop = true;
                break;
            }
        }
        if (hit_stop) {
            break;
        }

        if (step + 1 >= gen_limit) {
            break;
        }

        next_batch.clear();
        next_batch.add(tok, cur_pos, 0, true);
        cur_pos++;
        const int32_t rc = llama_process(g_ctx, LLAMA_PROCESS_TYPE_DECODE, next_batch.get());
        if (rc != 0) {
            if (g_abort_requested.load(std::memory_order_relaxed) || rc == 2) {
                was_cancelled = true;
            } else {
                LOGW("llama_process returned %d during generation", rc);
            }
            break;
        }
    }

    if (!stream_filter.hit_stop()) {
        raw_generated += stream_filter.finish();
    }

    const int64_t decode_us = std::max<int64_t>(1, ggml_time_us() - t_decode_start);
    const int64_t decode_ms = std::max<int64_t>(1, decode_us / 1000);
    const double tok_per_sec = generated_count > 0
        ? (double) generated_count / ((double) decode_us / 1000000.0)
        : 0.0;

    common_sampler_free(smpl);
    notify_callback(env, jCallback, mid_phase, 3); // FINALIZING

    std::string final_content = raw_generated;
    std::string final_reasoning;
    if (used_jinja_template && !raw_generated.empty()) {
        try {
            common_chat_parser_params parser_params(chat_params);
            common_chat_msg parsed = common_chat_parse(
                common_chat_input(raw_generated),
                /*is_partial=*/was_cancelled,
                parser_params
            );
            if (!parsed.content.empty() || !parsed.reasoning_content.empty()) {
                final_content = parsed.content;
                final_reasoning = parsed.reasoning_content;
            }
        } catch (const std::exception & e) {
            LOGW("common_chat_parse fallback to raw text: %s", e.what());
        }
    }
    final_content = strip_control_tokens_outside_code(final_content);

    common_json obj = common_json::object();
    obj["ok"] = true;
    obj["content"] = final_content;
    obj["reasoning"] = final_reasoning;
    obj["cancelled"] = was_cancelled;
    obj["promptTokens"] = (int64_t) prompt_tokens.size();
    obj["generatedTokens"] = (int64_t) generated_count;
    obj["prefillMs"] = prefill_ms;
    obj["decodeMs"] = decode_ms;
    obj["ttftMs"] = ttft_ms;
    obj["tokPerSec"] = tok_per_sec;
    obj["truncated"] = prompt_truncated;
    obj["droppedPromptTokens"] = (int64_t) dropped_prompt_tokens;
    obj["error"] = "";
    return std_to_jstring(env, obj.dump_safe());
}

JNIEXPORT jstring JNICALL
Java_com_solson_inference_nativeengine_NativeLlamaBridge_nativeRunBenchmark(
        JNIEnv * env,
        jobject /*thiz*/,
        jstring jModelPath,
        jint jThreads,
        jint jThreadsBatch,
        jint jCtx,
        jint jBatch,
        jint jUbatch,
        jstring jKvCacheType,
        jint jPpTokens,
        jint jTgTokens) {
    const std::string path = jstring_to_std(env, jModelPath);
    const std::string kv_wire = jstring_to_std(env, jKvCacheType);
    if (path.empty() || access(path.c_str(), R_OK) != 0) {
        return std_to_jstring(env, make_error_json("Benchmark model file missing"));
    }

    std::lock_guard<std::mutex> lock(g_engine_mutex);
    unload_locked();

    const int64_t t_load_start = ggml_time_us();
    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;
    mparams.load_mode = LLAMA_LOAD_MODE_MMAP;
    mparams.check_tensors = false;

    llama_model * model = llama_model_load_from_file(path.c_str(), mparams);
    if (!model) {
        return std_to_jstring(env, make_error_json("Failed to load model for benchmark"));
    }

    const int32_t safe_ctx = std::clamp((int32_t) jCtx, 256, 4096);
    const int32_t safe_batch = std::clamp((int32_t) jBatch, 32, std::min(512, safe_ctx));
    const int32_t safe_ubatch = std::clamp((int32_t) jUbatch, 32, safe_batch);
    const int32_t safe_threads = std::clamp((int32_t) jThreads, 1, 8);
    const int32_t safe_threads_batch = std::clamp((int32_t) jThreadsBatch, 1, 8);
    const int32_t pp = std::clamp((int32_t) jPpTokens, 16, safe_ctx - 32);
    const int32_t tg = std::clamp((int32_t) jTgTokens, 8, 128);
    const enum ggml_type kv_type = parse_kv_cache_type(kv_wire);

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = (uint32_t) safe_ctx;
    cparams.n_batch = (uint32_t) safe_batch;
    cparams.n_ubatch = (uint32_t) safe_ubatch;
    cparams.n_seq_max = 1;
    cparams.n_threads = safe_threads;
    cparams.n_threads_batch = safe_threads_batch;
    cparams.type_k = kv_type;
    cparams.type_v = kv_type;
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;

    enum ggml_type actual_kv_type = kv_type;
    llama_context * ctx = llama_init_from_model(model, cparams);
    if (!ctx && kv_type != GGML_TYPE_F16) {
        cparams.type_k = GGML_TYPE_F16;
        cparams.type_v = GGML_TYPE_F16;
        actual_kv_type = GGML_TYPE_F16;
        ctx = llama_init_from_model(model, cparams);
    }
    const int64_t load_ms = (ggml_time_us() - t_load_start) / 1000;
    if (!ctx) {
        llama_model_free(model);
        return std_to_jstring(env, make_error_json("Failed to initialize context for benchmark"));
    }

    // Use varied valid token indices within vocab instead of repeating token 0
    const llama_vocab * vocab = llama_model_get_vocab(model);
    const int32_t n_vocab = vocab ? std::max(1, llama_vocab_n_tokens(vocab)) : 1;
    llama_tokens pp_tokens(pp, 0);
    for (int32_t i = 0; i < pp; ++i) {
        pp_tokens[i] = (llama_token) ((i * 37 + 11) % std::min(n_vocab, 4096));
    }

    llama_memory_clear(llama_get_memory(ctx), false);
    const int64_t t_pp_start = ggml_time_us();
    const bool pp_ok = decode_tokens_chunked(ctx, pp_tokens, 0, safe_batch, true);
    const int64_t pp_us = std::max<int64_t>(1, ggml_time_us() - t_pp_start);

    double tg_tok_per_sec = 0.0;
    bool tg_ok = true;
    if (pp_ok) {
        llama_memory_clear(llama_get_memory(ctx), false);
        common_batch tg_batch(ctx);
        const int64_t t_tg_start = ggml_time_us();
        for (int32_t i = 0; i < tg; ++i) {
            tg_batch.clear();
            const llama_token t_id = (llama_token) ((i * 19 + 7) % std::min(n_vocab, 4096));
            tg_batch.add(t_id, (llama_pos) i, 0, true);
            if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, tg_batch.get()) != 0) {
                tg_ok = false;
                break;
            }
        }
        const int64_t tg_us = std::max<int64_t>(1, ggml_time_us() - t_tg_start);
        if (tg_ok) {
            tg_tok_per_sec = (double) tg / ((double) tg_us / 1000000.0);
        }
    }

    const ProcessMemMb mem = read_process_mem_mb();
    const std::string simd = detect_simd_features();

    char desc_buf[128] = {0};
    llama_model_desc(model, desc_buf, sizeof(desc_buf));

    std::string backend_name = "CPU";
    for (size_t i = 0; i < ggml_backend_reg_count(); ++i) {
        auto * reg = ggml_backend_reg_get(i);
        if (reg) {
            const char * rname = ggml_backend_reg_name(reg);
            if (rname && std::string(rname) == "CPU") {
                backend_name = "ggml CPU arm64-v8a";
            }
        }
    }

    llama_free(ctx);
    llama_model_free(model);

    if (!pp_ok || !tg_ok) {
        return std_to_jstring(env, make_error_json("Benchmark execution failed during decode"));
    }

    const double pp_tok_per_sec = (double) pp / ((double) pp_us / 1000000.0);

    common_json obj = common_json::object();
    obj["ok"] = true;
    obj["loadMs"] = load_ms;
    obj["ppTokPerSec"] = pp_tok_per_sec;
    obj["tgTokPerSec"] = tg_tok_per_sec;
    obj["rssMb"] = mem.rss_mb;
    obj["peakRssMb"] = mem.peak_rss_mb;
    obj["actualKvCacheType"] = std::string(kv_cache_type_to_wire(actual_kv_type));
    obj["simd"] = simd;
    obj["backend"] = backend_name;
    obj["modelDesc"] = std::string(desc_buf);
    obj["error"] = "";
    return std_to_jstring(env, obj.dump_safe());
}

JNIEXPORT jstring JNICALL
Java_com_solson_inference_nativeengine_NativeLlamaBridge_nativeSystemInfo(
        JNIEnv * env,
        jobject /*thiz*/) {
    const char * info = llama_print_system_info();
    return std_to_jstring(env, info ? std::string(info) : "unknown");
}

JNIEXPORT void JNICALL
Java_com_solson_inference_nativeengine_NativeLlamaBridge_nativeShutdown(
        JNIEnv * /*env*/,
        jobject /*thiz*/) {
    g_abort_requested.store(true, std::memory_order_relaxed);
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    unload_locked();
    // Intentionally omit process-global llama_backend_free() (calls ggml_quantize_free()),
    // because libsolson_vision.so shares the same libllama.so/libggml.so runtime in-process.
    g_backend_initialized.store(false);
}

} // extern "C"
