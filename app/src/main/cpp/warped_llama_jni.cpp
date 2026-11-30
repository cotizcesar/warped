#include <android/log.h>
#include <jni.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstring>
#include <memory>
#include <mutex>
#include <sstream>
#include <string>
#include <unordered_map>
#include <vector>

#include "chat.h"
#include "common.h"
#include "json.h"
#include "llama.h"
#include "sampling.h"

#define LOG_TAG "WarpedLlamaJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::once_flag g_backend_once;

struct LlamaSession;
std::mutex g_sessions_mu;
std::unordered_map<jlong, std::shared_ptr<LlamaSession>> g_sessions;
std::atomic<jlong> g_next_session_id{1};

std::shared_ptr<LlamaSession> lookup_session(jlong handle) {
    if (handle <= 0) return nullptr;
    std::lock_guard<std::mutex> lock(g_sessions_mu);
    auto it = g_sessions.find(handle);
    return (it != g_sessions.end()) ? it->second : nullptr;
}

/**
 * Converts standard UTF-8 (including 4-byte emoji / supplementary planes) into
 * UTF-16 `jchar` surrogate pairs and creates a JVM `jstring` via `NewString`.
 * Avoids ART CheckJNI SIGABRT from passing 4-byte UTF-8 into `NewStringUTF`
 * (which requires Modified UTF-8).
 */
jstring utf8_to_jstring(JNIEnv * env, const std::string & s) {
    std::vector<jchar> utf16;
    utf16.reserve(s.size());
    const auto * bytes = reinterpret_cast<const unsigned char *>(s.data());
    size_t i = 0;
    const size_t n = s.size();
    while (i < n) {
        uint32_t cp = 0xFFFD;
        unsigned char b0 = bytes[i];
        if ((b0 & 0x80) == 0x00) {
            cp = b0;
            i += 1;
        } else if ((b0 & 0xE0) == 0xC0 && i + 1 < n && (bytes[i + 1] & 0xC0) == 0x80) {
            cp = ((b0 & 0x1Fu) << 6) | (bytes[i + 1] & 0x3Fu);
            i += 2;
        } else if ((b0 & 0xF0) == 0xE0 && i + 2 < n &&
                   (bytes[i + 1] & 0xC0) == 0x80 && (bytes[i + 2] & 0xC0) == 0x80) {
            cp = ((b0 & 0x0Fu) << 12) | ((bytes[i + 1] & 0x3Fu) << 6) | (bytes[i + 2] & 0x3Fu);
            i += 3;
        } else if ((b0 & 0xF8) == 0xF0 && i + 3 < n &&
                   (bytes[i + 1] & 0xC0) == 0x80 && (bytes[i + 2] & 0xC0) == 0x80 &&
                   (bytes[i + 3] & 0xC0) == 0x80) {
            cp = ((b0 & 0x07u) << 18) | ((bytes[i + 1] & 0x3Fu) << 12) |
                 ((bytes[i + 2] & 0x3Fu) << 6) | (bytes[i + 3] & 0x3Fu);
            i += 4;
        } else {
            i += 1;
        }
        if (cp <= 0xFFFF) {
            utf16.push_back(static_cast<jchar>(cp));
        } else if (cp <= 0x10FFFF) {
            cp -= 0x10000;
            utf16.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
            utf16.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
        } else {
            utf16.push_back(static_cast<jchar>(0xFFFD));
        }
    }
    return env->NewString(utf16.data(), static_cast<jsize>(utf16.size()));
}

void android_log_callback(ggml_log_level level, const char * text, void * /*user_data*/) {
    if (!text) return;
    if (level == GGML_LOG_LEVEL_ERROR) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "%s", text);
    } else if (level == GGML_LOG_LEVEL_WARN) {
        __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "%s", text);
    }
}

struct LlamaSession {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    common_chat_templates_ptr templates;
    std::vector<llama_token> eval_tokens;
    int n_ctx = 4096;
    int n_batch = 512;
    std::atomic<bool> cancel_flag{false};
    std::mutex exec_mutex;

    ~LlamaSession() {
        templates.reset();
        if (ctx) {
            llama_free(ctx);
            ctx = nullptr;
        }
        if (model) {
            llama_model_free(model);
            model = nullptr;
        }
    }
};

std::string json_escape(const std::string & in) {
    std::string out;
    out.reserve(in.size() + 8);
    for (unsigned char c : in) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out += static_cast<char>(c);
                }
        }
    }
    return out;
}

bool is_valid_utf8(const std::string & s) {
    const auto * bytes = reinterpret_cast<const unsigned char *>(s.data());
    size_t i = 0;
    const size_t n = s.size();
    while (i < n) {
        int len = 0;
        if ((bytes[i] & 0x80) == 0x00) len = 1;
        else if ((bytes[i] & 0xE0) == 0xC0) len = 2;
        else if ((bytes[i] & 0xF0) == 0xE0) len = 3;
        else if ((bytes[i] & 0xF8) == 0xF0) len = 4;
        else return false;
        if (i + len > n) return false;
        for (int j = 1; j < len; ++j) {
            if ((bytes[i + j] & 0xC0) != 0x80) return false;
        }
        i += len;
    }
    return true;
}

std::string jstring_to_std(JNIEnv * env, jstring js) {
    if (!js) return "";
    const char * utf = env->GetStringUTFChars(js, nullptr);
    if (!utf) return "";
    std::string out(utf);
    env->ReleaseStringUTFChars(js, utf);
    return out;
}

bool decode_range(
    llama_context * ctx,
    const std::vector<llama_token> & tokens,
    size_t start_idx,
    int n_batch,
    const std::atomic<bool> & cancel_flag
) {
    common_batch batch(ctx);
    const size_t total = tokens.size();
    for (size_t i = start_idx; i < total; i += static_cast<size_t>(n_batch)) {
        if (cancel_flag.load(std::memory_order_relaxed)) {
            return false;
        }
        const size_t end = std::min(i + static_cast<size_t>(n_batch), total);
        batch.clear();
        for (size_t j = i; j < end; ++j) {
            const bool want_logit = (j == total - 1);
            batch.add(tokens[j], static_cast<llama_pos>(j), 0, want_logit);
        }
        if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
            LOGE("llama_process failed during prompt prefill at pos %zu", i);
            return false;
        }
    }
    return true;
}

}  // namespace

extern "C" JNIEXPORT void JNICALL
Java_com_warped_data_local_inference_LlamaCppEngine_nativeInitBackend(
    JNIEnv * env,
    jobject /*thiz*/,
    jstring jNativeLibDir
) {
    const std::string lib_dir = jstring_to_std(env, jNativeLibDir);
    std::call_once(g_backend_once, [&lib_dir]() {
        llama_log_set(android_log_callback, nullptr);
        (void) lib_dir;
        // Load the highest-ISA CPU backend variant supported by this device.
        // Using bare library names works with useLegacyPackaging=false (16 KB ELF
        // alignment) because Android's linker dlopens them directly from the APK.
        // ggml_backend_load() calls ggml_backend_score() internally and returns
        // nullptr when the CPU lacks the variant's ISA features.
#if defined(__aarch64__)
        static const char * kArmVariants[] = {
            "libggml-cpu-android_armv9.2_2.so",
            "libggml-cpu-android_armv9.2_1.so",
            "libggml-cpu-android_armv9.0_1.so",
            "libggml-cpu-android_armv8.6_1.so",
            "libggml-cpu-android_armv8.2_2.so",
            "libggml-cpu-android_armv8.2_1.so",
            "libggml-cpu-android_armv8.0_1.so",
            "libggml-cpu.so",
        };
        for (const char * soname : kArmVariants) {
            if (ggml_backend_load(soname) != nullptr) {
                LOGI("Loaded optimal ARM64 CPU backend: %s", soname);
                break;
            }
        }
#else
        ggml_backend_load("libggml-cpu.so");
#endif
        llama_backend_init();
        LOGI("llama.cpp backend initialized: %s", llama_print_system_info());
    });
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_warped_data_local_inference_LlamaCppEngine_nativeLoadModel(
    JNIEnv * env,
    jobject /*thiz*/,
    jstring jModelPath,
    jint nCtx,
    jint nThreads,
    jint nThreadsBatch,
    jboolean kvQ8
) {
    const std::string model_path = jstring_to_std(env, jModelPath);
    LOGI("Loading GGUF model: %s (nCtx=%d, threads=%d/%d, kvQ8=%d)",
         model_path.c_str(), nCtx, nThreads, nThreadsBatch, kvQ8 ? 1 : 0);

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;

    llama_model * model = llama_model_load_from_file(model_path.c_str(), mparams);
    if (!model) {
        LOGE("Failed to load GGUF model: %s", model_path.c_str());
        return 0L;
    }

    const int trained_ctx = llama_model_n_ctx_train(model);
    const int effective_ctx = (trained_ctx > 0) ? std::min(static_cast<int>(nCtx), trained_ctx) : static_cast<int>(nCtx);

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(std::max(512, effective_ctx));
    cparams.n_batch = 512;
    cparams.n_ubatch = 256;
    cparams.n_threads = std::max(1, static_cast<int>(nThreads));
    cparams.n_threads_batch = std::max(1, static_cast<int>(nThreadsBatch));
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
    if (kvQ8) {
        cparams.type_k = GGML_TYPE_Q8_0;
        cparams.type_v = GGML_TYPE_Q8_0;
    }

    llama_context * ctx = llama_init_from_model(model, cparams);
    if (!ctx) {
        LOGE("Failed to create llama_context for %s", model_path.c_str());
        llama_model_free(model);
        return 0L;
    }

    auto session = std::make_shared<LlamaSession>();
    session->model = model;
    session->ctx = ctx;
    session->n_ctx = static_cast<int>(llama_n_ctx(ctx));
    session->n_batch = static_cast<int>(cparams.n_batch);
    session->templates = common_chat_templates_init(model, "");

    LOGI("GGUF model loaded successfully (n_ctx=%d, explicit_tmpl=%d, supports_thinking=%d)",
         session->n_ctx,
         common_chat_templates_was_explicit(session->templates.get()) ? 1 : 0,
         common_chat_templates_support_enable_thinking(session->templates.get()) ? 1 : 0);

    const jlong id = g_next_session_id.fetch_add(1, std::memory_order_relaxed);
    {
        std::lock_guard<std::mutex> lock(g_sessions_mu);
        g_sessions[id] = std::move(session);
    }
    return id;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_warped_data_local_inference_LlamaCppEngine_nativeGetCapabilitiesJson(
    JNIEnv * env,
    jobject /*thiz*/,
    jlong handle
) {
    auto session = lookup_session(handle);
    if (!session || !session->model) {
        return env->NewStringUTF("{}");
    }
    std::lock_guard<std::mutex> lock(session->exec_mutex);
    char desc[160] = {0};
    llama_model_desc(session->model, desc, sizeof(desc));
    const bool explicit_tmpl =
        session->templates && common_chat_templates_was_explicit(session->templates.get());
    const bool supports_thinking =
        session->templates && common_chat_templates_support_enable_thinking(session->templates.get());
    bool supports_tools = false;
    bool supports_tool_calls = false;
    if (explicit_tmpl) {
        try {
            const common_json caps = common_chat_templates_get_caps(session->templates.get());
            supports_tools = caps.value<bool>("supports_tools", false);
            supports_tool_calls = caps.value<bool>("supports_tool_calls", false);
        } catch (const std::exception & ex) {
            LOGW("Failed to query GGUF template caps: %s", ex.what());
        }
    }
    std::ostringstream ss;
    ss << "{"
       << "\"desc\":\"" << json_escape(desc) << "\","
       << "\"nParams\":" << llama_model_n_params(session->model) << ","
       << "\"nCtxTrain\":" << llama_model_n_ctx_train(session->model) << ","
       << "\"nCtx\":" << session->n_ctx << ","
       << "\"supportsThinking\":" << (supports_thinking ? "true" : "false") << ","
       << "\"supportsTools\":" << (supports_tools ? "true" : "false") << ","
       << "\"supportsToolCalls\":" << ((supports_tools && supports_tool_calls) ? "true" : "false")
       << "}";
    return utf8_to_jstring(env, ss.str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_warped_data_local_inference_LlamaCppEngine_nativeFormatAndGenerate(
    JNIEnv * env,
    jobject /*thiz*/,
    jlong handle,
    jobjectArray jRoles,
    jobjectArray jContents,
    jboolean enableThinking,
    jint maxTokens,
    jfloat temperature,
    jint topK,
    jfloat topP,
    jfloat repeatPenalty,
    jobject jCallback
) {
    auto session = lookup_session(handle);
    if (!session || !session->model || !session->ctx) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"Engine not initialized\"}");
    }

    std::lock_guard<std::mutex> lock(session->exec_mutex);
    session->cancel_flag.store(false, std::memory_order_relaxed);

    // 1. Build message list
    std::vector<common_chat_msg> msgs;
    const jsize count = jRoles ? env->GetArrayLength(jRoles) : 0;
    msgs.reserve(static_cast<size_t>(count));
    for (jsize i = 0; i < count; ++i) {
        auto jRole = static_cast<jstring>(env->GetObjectArrayElement(jRoles, i));
        auto jContent = static_cast<jstring>(env->GetObjectArrayElement(jContents, i));
        common_chat_msg msg;
        msg.role = jstring_to_std(env, jRole);
        msg.content = jstring_to_std(env, jContent);
        if (jRole) env->DeleteLocalRef(jRole);
        if (jContent) env->DeleteLocalRef(jContent);
        msgs.push_back(std::move(msg));
    }

    // 2. Render chat prompt via Jinja template embedded in GGUF
    std::string rendered_prompt;
    std::vector<std::string> additional_stops;
    bool supports_thinking = false;
    std::string think_start;
    std::string think_end;

    try {
        common_chat_templates_inputs inputs;
        inputs.messages = msgs;
        inputs.add_generation_prompt = true;
        inputs.use_jinja = true;
        inputs.enable_thinking = (enableThinking == JNI_TRUE);
        inputs.reasoning_format = COMMON_REASONING_FORMAT_NONE;

        common_chat_params chat_params = common_chat_templates_apply(session->templates.get(), inputs);
        rendered_prompt = chat_params.prompt.str();
        additional_stops = chat_params.additional_stops;
        supports_thinking = chat_params.supports_thinking;
        think_start = chat_params.thinking_start_tag;
        if (!chat_params.thinking_end_tags.empty()) {
            think_end = chat_params.thinking_end_tags.front();
        }
    } catch (const std::exception & ex) {
        LOGW("Jinja chat template failed (%s), falling back to non-jinja format", ex.what());
        common_chat_templates_inputs fallback_inputs;
        fallback_inputs.messages = msgs;
        fallback_inputs.add_generation_prompt = true;
        fallback_inputs.use_jinja = false;
        common_chat_params chat_params = common_chat_templates_apply(session->templates.get(), fallback_inputs);
        rendered_prompt = chat_params.prompt.str();
    }

    // 3. Tokenize prompt
    const llama_vocab * vocab = llama_model_get_vocab(session->model);
    std::vector<llama_token> prompt_tokens = common_tokenize(vocab, rendered_prompt, true, true);
    if (prompt_tokens.empty()) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"Empty tokenized prompt\"}");
    }

    // Guard context window: leave room for generation
    const int min_gen_room = std::min(static_cast<int>(maxTokens), std::max(64, session->n_ctx / 4));
    const int max_prompt_tokens = std::max(64, session->n_ctx - min_gen_room - 8);
    if (static_cast<int>(prompt_tokens.size()) > max_prompt_tokens) {
        // Keep BOS + tail of prompt so most recent turns always fit
        std::vector<llama_token> trimmed;
        trimmed.reserve(static_cast<size_t>(max_prompt_tokens));
        trimmed.push_back(prompt_tokens.front());
        const size_t tail_start = prompt_tokens.size() - static_cast<size_t>(max_prompt_tokens - 1);
        trimmed.insert(trimmed.end(), prompt_tokens.begin() + static_cast<std::ptrdiff_t>(tail_start), prompt_tokens.end());
        prompt_tokens.swap(trimmed);
    }

    // 4. Compute longest reusable KV-cache prefix
    size_t n_keep = 0;
    const size_t max_common = std::min(session->eval_tokens.size(), prompt_tokens.size());
    while (n_keep < max_common && session->eval_tokens[n_keep] == prompt_tokens[n_keep]) {
        ++n_keep;
    }
    // Always re-evaluate at least the final token so logits are freshly available at index -1
    if (n_keep == prompt_tokens.size() && n_keep > 0) {
        --n_keep;
    }

    auto * mem = llama_get_memory(session->ctx);
    if (n_keep == 0) {
        llama_memory_clear(mem, false);
        session->eval_tokens.clear();
    } else if (n_keep < session->eval_tokens.size()) {
        if (!llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(n_keep), -1)) {
            // Some hybrid/recurrent architectures (e.g. Mamba/LFM/Qwen3.5 GDN) do not
            // support partial seq_rm — cleanly clear and re-prefill from 0.
            LOGI("Partial KV seq_rm unsupported for this architecture, re-evaluating full prompt");
            llama_memory_clear(mem, false);
            session->eval_tokens.clear();
            n_keep = 0;
        } else {
            session->eval_tokens.resize(n_keep);
        }
    }

    const auto t_prefill_start = std::chrono::steady_clock::now();
    if (!decode_range(session->ctx, prompt_tokens, n_keep, session->n_batch, session->cancel_flag)) {
        if (session->cancel_flag.load(std::memory_order_relaxed)) {
            return env->NewStringUTF("{\"ok\":true,\"cancelled\":true,\"generatedTokens\":0}");
        }
        llama_memory_clear(mem, false);
        session->eval_tokens.clear();
        return env->NewStringUTF("{\"ok\":false,\"error\":\"Prefill decode failed\"}");
    }
    const auto t_prefill_end = std::chrono::steady_clock::now();
    const long long prefill_ms =
        std::chrono::duration_cast<std::chrono::milliseconds>(t_prefill_end - t_prefill_start).count();

    session->eval_tokens = prompt_tokens;
    int cur_pos = static_cast<int>(prompt_tokens.size());

    // 5. Initialize sampler
    common_params_sampling sparams;
    sparams.temp = temperature;
    sparams.top_k = topK > 0 ? topK : 40;
    sparams.top_p = (topP > 0.0f && topP <= 1.0f) ? topP : 0.95f;
    sparams.penalty_repeat = repeatPenalty > 0.0f ? repeatPenalty : 1.05f;
    sparams.penalty_last_n = 64;

    common_sampler * sampler = common_sampler_init(session->model, sparams);
    if (!sampler) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"Sampler init failed\"}");
    }

    jclass cbClass = jCallback ? env->GetObjectClass(jCallback) : nullptr;
    jmethodID onTokenMethod = cbClass ? env->GetMethodID(cbClass, "onToken", "(Ljava/lang/String;)V") : nullptr;

    // 6. Autoregressive decode loop
    const auto t_decode_start = std::chrono::steady_clock::now();
    int generated = 0;
    bool cancelled = false;
    std::string utf8_buf;
    std::string recent_tail;
    const size_t max_stop_len = [&]() {
        size_t m = 0;
        for (const auto & s : additional_stops) m = std::max(m, s.size());
        return m;
    }();

    common_batch step_batch(session->ctx);
    const int gen_limit = std::max(1, static_cast<int>(maxTokens));

    while (generated < gen_limit && cur_pos < session->n_ctx - 4) {
        if (session->cancel_flag.load(std::memory_order_relaxed)) {
            cancelled = true;
            break;
        }

        const llama_token token_id = common_sampler_sample(sampler, session->ctx, -1);
        common_sampler_accept(sampler, token_id, true);

        if (llama_vocab_is_eog(vocab, token_id)) {
            break;
        }

        std::string piece = common_token_to_piece(session->ctx, token_id, /*special*/ false);
        utf8_buf += piece;

        if (is_valid_utf8(utf8_buf)) {
            bool hit_stop = false;
            if (!additional_stops.empty()) {
                recent_tail += utf8_buf;
                if (recent_tail.size() > max_stop_len + 64) {
                    recent_tail.erase(0, recent_tail.size() - (max_stop_len + 64));
                }
                for (const auto & stop : additional_stops) {
                    if (!stop.empty() && recent_tail.size() >= stop.size() &&
                        recent_tail.compare(recent_tail.size() - stop.size(), stop.size(), stop) == 0) {
                        hit_stop = true;
                        break;
                    }
                }
            }

            if (hit_stop) {
                utf8_buf.clear();
                break;
            }

            if (jCallback && onTokenMethod && !utf8_buf.empty()) {
                jstring jPiece = utf8_to_jstring(env, utf8_buf);
                if (jPiece) {
                    env->CallVoidMethod(jCallback, onTokenMethod, jPiece);
                    env->DeleteLocalRef(jPiece);
                    if (env->ExceptionCheck()) {
                        env->ExceptionClear();
                        cancelled = true;
                        break;
                    }
                }
            }
            utf8_buf.clear();
        }

        // Advance KV cache for next token
        step_batch.clear();
        step_batch.add(token_id, cur_pos, 0, true);
        if (llama_process(session->ctx, LLAMA_PROCESS_TYPE_DECODE, step_batch.get()) != 0) {
            LOGE("llama_process failed during generation at pos %d", cur_pos);
            break;
        }
        session->eval_tokens.push_back(token_id);
        ++cur_pos;
        ++generated;
    }

    if (cbClass) env->DeleteLocalRef(cbClass);
    common_sampler_free(sampler);

    const auto t_decode_end = std::chrono::steady_clock::now();
    const long long decode_ms =
        std::chrono::duration_cast<std::chrono::milliseconds>(t_decode_end - t_decode_start).count();

    std::ostringstream ss;
    ss << "{"
       << "\"ok\":true,"
       << "\"cancelled\":" << (cancelled ? "true" : "false") << ","
       << "\"promptTokens\":" << prompt_tokens.size() << ","
       << "\"cachedTokens\":" << n_keep << ","
       << "\"generatedTokens\":" << generated << ","
       << "\"prefillMs\":" << prefill_ms << ","
       << "\"decodeMs\":" << decode_ms << ","
       << "\"supportsThinking\":" << (supports_thinking ? "true" : "false") << ","
       << "\"thinkStart\":\"" << json_escape(think_start) << "\","
       << "\"thinkEnd\":\"" << json_escape(think_end) << "\""
       << "}";
    return utf8_to_jstring(env, ss.str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_warped_data_local_inference_LlamaCppEngine_nativeChatWithTools(
    JNIEnv * env,
    jobject /*thiz*/,
    jlong handle,
    jstring jMessagesJson,
    jstring jToolsJson,
    jboolean enableThinking,
    jint maxTokens,
    jfloat temperature,
    jint topK,
    jfloat topP,
    jfloat repeatPenalty,
    jobject jStreamCallback
) {
    auto session = lookup_session(handle);
    if (!session || !session->model || !session->ctx) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"Engine not initialized\"}");
    }

    std::lock_guard<std::mutex> lock(session->exec_mutex);
    session->cancel_flag.store(false, std::memory_order_relaxed);

    const std::string messages_json_str = jstring_to_std(env, jMessagesJson);
    const std::string tools_json_str = jstring_to_std(env, jToolsJson);

    // 1. Parse OpenAI-compat messages + tools JSON
    std::vector<common_chat_msg> msgs;
    std::vector<common_chat_tool> tools;
    try {
        const common_json msgs_json = common_json::parse(messages_json_str);
        msgs = common_chat_msgs_parse_oaicompat(msgs_json);
        if (!tools_json_str.empty()) {
            const common_json tools_json = common_json::parse(tools_json_str);
            tools = common_chat_tools_parse_oaicompat(tools_json);
        }
    } catch (const std::exception & ex) {
        LOGE("nativeChatWithTools: JSON parse failed: %s", ex.what());
        std::string err = "{\"ok\":false,\"error\":\"Invalid chat/tool JSON: " + json_escape(ex.what()) + "\"}";
        return env->NewStringUTF(err.c_str());
    }

    const llama_vocab * vocab = llama_model_get_vocab(session->model);

    // 2. Build common_chat_session (renders Jinja template + configures PEG tool parser & lazy grammar)
    common_chat_templates_inputs inputs;
    inputs.messages = std::move(msgs);
    inputs.tools = std::move(tools);
    inputs.tool_choice = COMMON_CHAT_TOOL_CHOICE_AUTO;
    inputs.parallel_tool_calls = false;
    inputs.add_generation_prompt = true;
    inputs.use_jinja = true;
    inputs.enable_thinking = (enableThinking == JNI_TRUE);
    inputs.reasoning_format = (enableThinking == JNI_TRUE)
        ? COMMON_REASONING_FORMAT_DEEPSEEK
        : COMMON_REASONING_FORMAT_NONE;

    const int min_gen_room = std::min(static_cast<int>(maxTokens), std::max(64, session->n_ctx / 4));
    const int max_prompt_tokens = std::max(64, session->n_ctx - min_gen_room - 8);

    common_chat_session chat_session;
    std::vector<llama_token> prompt_tokens;
    auto build_session = [&]() -> bool {
        try {
            chat_session = common_chat_session(session->templates.get(), vocab, inputs);
        } catch (const std::exception & ex) {
            LOGW("nativeChatWithTools: Jinja tool session failed (%s), retrying without tools", ex.what());
            try {
                inputs.tools.clear();
                inputs.use_jinja = false;
                chat_session = common_chat_session(session->templates.get(), vocab, inputs);
            } catch (const std::exception & ex2) {
                LOGE("nativeChatWithTools: fallback chat template failed: %s", ex2.what());
                return false;
            }
        }
        prompt_tokens = common_tokenize(vocab, chat_session.prompt().str(), true, true);
        return true;
    };

    if (!build_session()) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"Chat template failed\"}");
    }
    if (prompt_tokens.empty()) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"Empty tokenized prompt\"}");
    }

    // Drop oldest non-system history messages before slicing raw tokens so system + tool schemas stay intact.
    while (static_cast<int>(prompt_tokens.size()) > max_prompt_tokens && inputs.messages.size() > 2) {
        size_t drop_idx = 0;
        if (!inputs.messages.empty() && inputs.messages[0].role == "system") {
            drop_idx = 1;
        }
        if (drop_idx + 1 >= inputs.messages.size()) break;
        inputs.messages.erase(inputs.messages.begin() + static_cast<std::ptrdiff_t>(drop_idx));
        if (!build_session()) break;
    }

    const std::vector<std::string> & additional_stops = chat_session.additional_stops();

    if (static_cast<int>(prompt_tokens.size()) > max_prompt_tokens) {
        std::vector<llama_token> trimmed;
        trimmed.reserve(static_cast<size_t>(max_prompt_tokens));
        trimmed.push_back(prompt_tokens.front());
        const size_t tail_start = prompt_tokens.size() - static_cast<size_t>(max_prompt_tokens - 1);
        trimmed.insert(trimmed.end(), prompt_tokens.begin() + static_cast<std::ptrdiff_t>(tail_start), prompt_tokens.end());
        prompt_tokens.swap(trimmed);
    }

    // 4. Compute longest reusable KV-cache prefix
    size_t n_keep = 0;
    const size_t max_common = std::min(session->eval_tokens.size(), prompt_tokens.size());
    while (n_keep < max_common && session->eval_tokens[n_keep] == prompt_tokens[n_keep]) {
        ++n_keep;
    }
    if (n_keep == prompt_tokens.size() && n_keep > 0) {
        --n_keep;
    }

    auto * mem = llama_get_memory(session->ctx);
    if (n_keep == 0) {
        llama_memory_clear(mem, false);
        session->eval_tokens.clear();
    } else if (n_keep < session->eval_tokens.size()) {
        if (!llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(n_keep), -1)) {
            llama_memory_clear(mem, false);
            session->eval_tokens.clear();
            n_keep = 0;
        } else {
            session->eval_tokens.resize(n_keep);
        }
    }

    const auto t_prefill_start = std::chrono::steady_clock::now();
    if (!decode_range(session->ctx, prompt_tokens, n_keep, session->n_batch, session->cancel_flag)) {
        if (session->cancel_flag.load(std::memory_order_relaxed)) {
            return env->NewStringUTF("{\"ok\":true,\"cancelled\":true,\"generatedTokens\":0,\"toolCalls\":[]}");
        }
        llama_memory_clear(mem, false);
        session->eval_tokens.clear();
        return env->NewStringUTF("{\"ok\":false,\"error\":\"Prefill decode failed\"}");
    }
    const auto t_prefill_end = std::chrono::steady_clock::now();
    const long long prefill_ms =
        std::chrono::duration_cast<std::chrono::milliseconds>(t_prefill_end - t_prefill_start).count();

    session->eval_tokens = prompt_tokens;
    int cur_pos = static_cast<int>(prompt_tokens.size());

    // 5. Initialize sampler with chat_session lazy grammar + preserved tool tokens
    common_params_sampling sparams;
    sparams.temp = temperature;
    sparams.top_k = topK > 0 ? topK : 40;
    sparams.top_p = (topP > 0.0f && topP <= 1.0f) ? topP : 0.95f;
    sparams.penalty_repeat = repeatPenalty > 0.0f ? repeatPenalty : 1.05f;
    sparams.penalty_last_n = 64;
    chat_session.apply_sampling(sparams);

    common_sampler * sampler = common_sampler_init(session->model, sparams);
    if (!sampler) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"Sampler init failed\"}");
    }

    jclass cbClass = jStreamCallback ? env->GetObjectClass(jStreamCallback) : nullptr;
    jmethodID onContentMethod = cbClass ? env->GetMethodID(cbClass, "onContent", "(Ljava/lang/String;)V") : nullptr;
    jmethodID onReasoningMethod = cbClass ? env->GetMethodID(cbClass, "onReasoning", "(Ljava/lang/String;)V") : nullptr;

    std::string pending_content_utf8;
    std::string pending_reasoning_utf8;

    auto emit_diffs = [&](const common_chat_msg & prev, const common_chat_msg & cur) -> bool {
        if (!jStreamCallback || (!onContentMethod && !onReasoningMethod)) return true;
        auto diffs = common_chat_msg_diff::compute_diffs(prev, cur);
        for (const auto & d : diffs) {
            if (!d.reasoning_content_delta.empty() && onReasoningMethod) {
                pending_reasoning_utf8 += d.reasoning_content_delta;
                if (is_valid_utf8(pending_reasoning_utf8)) {
                    jstring jDelta = utf8_to_jstring(env, pending_reasoning_utf8);
                    pending_reasoning_utf8.clear();
                    if (jDelta) {
                        env->CallVoidMethod(jStreamCallback, onReasoningMethod, jDelta);
                        env->DeleteLocalRef(jDelta);
                        if (env->ExceptionCheck()) {
                            env->ExceptionClear();
                            return false;
                        }
                    }
                }
            }
            if (!d.content_delta.empty() && onContentMethod) {
                pending_content_utf8 += d.content_delta;
                if (is_valid_utf8(pending_content_utf8)) {
                    jstring jDelta = utf8_to_jstring(env, pending_content_utf8);
                    pending_content_utf8.clear();
                    if (jDelta) {
                        env->CallVoidMethod(jStreamCallback, onContentMethod, jDelta);
                        env->DeleteLocalRef(jDelta);
                        if (env->ExceptionCheck()) {
                            env->ExceptionClear();
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    };

    // 6. Autoregressive decode loop with incremental PEG tool/reasoning parsing
    const auto t_decode_start = std::chrono::steady_clock::now();
    int generated = 0;
    bool cancelled = false;
    common_chat_msg prev_msg = chat_session.msg();
    std::string raw_tail;
    const size_t max_stop_len = [&]() {
        size_t m = 0;
        for (const auto & s : additional_stops) m = std::max(m, s.size());
        return m;
    }();

    common_batch step_batch(session->ctx);
    const int gen_limit = std::max(1, static_cast<int>(maxTokens));

    while (generated < gen_limit && cur_pos < session->n_ctx - 4) {
        if (session->cancel_flag.load(std::memory_order_relaxed)) {
            cancelled = true;
            break;
        }

        const llama_token token_id = common_sampler_sample(sampler, session->ctx, -1);
        common_sampler_accept(sampler, token_id, true);

        if (llama_vocab_is_eog(vocab, token_id)) {
            break;
        }

        const bool is_preserved = sparams.preserved_tokens.count(token_id) > 0;
        std::string piece = common_token_to_piece(session->ctx, token_id, /*special*/ is_preserved);

        bool hit_stop = false;
        if (!additional_stops.empty() && !piece.empty()) {
            raw_tail += piece;
            if (raw_tail.size() > max_stop_len + 64) {
                raw_tail.erase(0, raw_tail.size() - (max_stop_len + 64));
            }
            for (const auto & stop : additional_stops) {
                if (!stop.empty() && raw_tail.size() >= stop.size() &&
                    raw_tail.compare(raw_tail.size() - stop.size(), stop.size(), stop) == 0) {
                    hit_stop = true;
                    break;
                }
            }
        }
        if (hit_stop) {
            break;
        }

        if (!piece.empty()) {
            common_chat_input chunk;
            chunk.append(piece, token_id);
            const common_chat_msg & cur_msg = chat_session.feed(chunk);
            if (!emit_diffs(prev_msg, cur_msg)) {
                cancelled = true;
                break;
            }
            prev_msg = cur_msg;
        }

        step_batch.clear();
        step_batch.add(token_id, cur_pos, 0, true);
        if (llama_process(session->ctx, LLAMA_PROCESS_TYPE_DECODE, step_batch.get()) != 0) {
            LOGE("nativeChatWithTools: llama_process failed at pos %d", cur_pos);
            break;
        }
        session->eval_tokens.push_back(token_id);
        ++cur_pos;
        ++generated;
    }

    const common_chat_msg final_msg = chat_session.finish();
    if (!cancelled) {
        emit_diffs(prev_msg, final_msg);
    }

    if (cbClass) env->DeleteLocalRef(cbClass);
    common_sampler_free(sampler);

    const auto t_decode_end = std::chrono::steady_clock::now();
    const long long decode_ms =
        std::chrono::duration_cast<std::chrono::milliseconds>(t_decode_end - t_decode_start).count();

    std::ostringstream ss;
    ss << "{"
       << "\"ok\":true,"
       << "\"cancelled\":" << (cancelled ? "true" : "false") << ","
       << "\"promptTokens\":" << prompt_tokens.size() << ","
       << "\"cachedTokens\":" << n_keep << ","
       << "\"generatedTokens\":" << generated << ","
       << "\"prefillMs\":" << prefill_ms << ","
       << "\"decodeMs\":" << decode_ms << ","
       << "\"content\":\"" << json_escape(final_msg.content) << "\","
       << "\"reasoning\":\"" << json_escape(final_msg.reasoning_content) << "\","
       << "\"toolCalls\":[";
    for (size_t i = 0; i < final_msg.tool_calls.size(); ++i) {
        const auto & tc = final_msg.tool_calls[i];
        const std::string tc_id = tc.id.empty() ? ("call_" + std::to_string(i)) : tc.id;
        if (i > 0) ss << ",";
        ss << "{"
           << "\"id\":\"" << json_escape(tc_id) << "\","
           << "\"name\":\"" << json_escape(tc.name) << "\","
           << "\"arguments\":\"" << json_escape(tc.arguments) << "\""
           << "}";
    }
    ss << "]}";
    return utf8_to_jstring(env, ss.str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_warped_data_local_inference_LlamaCppEngine_nativeCancel(
    JNIEnv * /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto session = lookup_session(handle);
    if (session) {
        session->cancel_flag.store(true, std::memory_order_relaxed);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_warped_data_local_inference_LlamaCppEngine_nativeResetContext(
    JNIEnv * /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto session = lookup_session(handle);
    if (!session || !session->ctx) return;
    std::lock_guard<std::mutex> lock(session->exec_mutex);
    llama_memory_clear(llama_get_memory(session->ctx), false);
    session->eval_tokens.clear();
}

extern "C" JNIEXPORT void JNICALL
Java_com_warped_data_local_inference_LlamaCppEngine_nativeUnload(
    JNIEnv * /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    std::shared_ptr<LlamaSession> session;
    {
        std::lock_guard<std::mutex> lock(g_sessions_mu);
        auto it = g_sessions.find(handle);
        if (it != g_sessions.end()) {
            session = std::move(it->second);
            g_sessions.erase(it);
        }
    }
    if (!session) return;
    session->cancel_flag.store(true, std::memory_order_relaxed);
    {
        std::lock_guard<std::mutex> lock(session->exec_mutex);
        // ensure any active generation has exited before releasing our ref
    }
    session.reset();
    LOGI("GGUF model unloaded");
}
