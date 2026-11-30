#include <android/log.h>
#include <jni.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "ggml-backend.h"
#include "stable-diffusion.h"

#define LOG_TAG "WarpedSdJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::once_flag g_sd_backend_once;
std::mutex g_sd_active_mu;
sd_ctx_t * g_active_ctx = nullptr;
std::atomic<bool> g_cancel_requested{false};

std::string jstring_to_std(JNIEnv * env, jstring jstr) {
    if (!jstr) return "";
    const char * utf = env->GetStringUTFChars(jstr, nullptr);
    if (!utf) return "";
    std::string out(utf);
    env->ReleaseStringUTFChars(jstr, utf);
    return out;
}

void sd_android_log(enum sd_log_level_t level, const char * text, void * /*data*/) {
    if (!text) return;
    if (level == SD_LOG_ERROR) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "%s", text);
    } else if (level == SD_LOG_WARN) {
        __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "%s", text);
    } else if (level == SD_LOG_INFO) {
        __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "%s", text);
    }
}

struct ProgressCallbackState {
    JavaVM * vm = nullptr;
    jobject callback = nullptr;
    jmethodID onProgress = nullptr;
};

void sd_jni_progress(int step, int steps, float /*time*/, void * data) {
    auto * st = static_cast<ProgressCallbackState *>(data);
    if (!st || !st->vm || !st->callback || !st->onProgress) return;
    JNIEnv * env = nullptr;
    bool attached = false;
    jint res = st->vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
    if (res == JNI_EDETACHED) {
        if (st->vm->AttachCurrentThread(&env, nullptr) == JNI_OK) {
            attached = true;
        } else {
            return;
        }
    } else if (res != JNI_OK || !env) {
        return;
    }
    env->CallVoidMethod(st->callback, st->onProgress, static_cast<jint>(step), static_cast<jint>(steps));
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }
    if (attached) {
        st->vm->DetachCurrentThread();
    }
}

void ensure_ggml_backend_loaded() {
    std::call_once(g_sd_backend_once, []() {
        sd_set_log_callback(sd_android_log, nullptr);
        // Only load CPU backend if llama.cpp hasn't registered one yet.
        if (ggml_backend_reg_count() == 0) {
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
                    LOGI("SD loaded ARM64 CPU backend: %s", soname);
                    break;
                }
            }
#else
            ggml_backend_load("libggml-cpu.so");
#endif
        }
        LOGI("stable-diffusion.cpp backend ready (version=%s, commit=%s)", sd_version(), sd_commit());
    });
}

}  // namespace

extern "C" JNIEXPORT void JNICALL
Java_com_warped_data_local_imagegen_StableDiffusionNative_nativeInit(
    JNIEnv * /*env*/,
    jobject /*thiz*/
) {
    ensure_ggml_backend_loaded();
}

extern "C" JNIEXPORT void JNICALL
Java_com_warped_data_local_imagegen_StableDiffusionNative_nativeCancel(
    JNIEnv * /*env*/,
    jobject /*thiz*/
) {
    g_cancel_requested.store(true);
    std::lock_guard<std::mutex> lock(g_sd_active_mu);
    if (g_active_ctx) {
        sd_cancel_generation(g_active_ctx, SD_CANCEL_ALL);
    }
}

/**
 * Generates a single RGB image (interleaved uint8 [W * H * 3]) from a GGUF Stable Diffusion checkpoint.
 * Returns null if cancelled or failed; throws RuntimeException on fatal native error.
 */
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_warped_data_local_imagegen_StableDiffusionNative_nativeGenerateImage(
    JNIEnv * env,
    jobject /*thiz*/,
    jstring jModelPath,
    jstring jPrompt,
    jstring jNegativePrompt,
    jint width,
    jint height,
    jint steps,
    jfloat cfgScale,
    jstring jSampleMethod,
    jstring jSampleScheduler,
    jint clipSkip,
    jlong seed,
    jint nThreads,
    jbyteArray jInitRgb,
    jfloat strength,
    jobject jProgressCallback
) {
    ensure_ggml_backend_loaded();
    g_cancel_requested.store(false);

    const std::string model_path = jstring_to_std(env, jModelPath);
    const std::string prompt = jstring_to_std(env, jPrompt);
    const std::string neg_prompt = jstring_to_std(env, jNegativePrompt);
    const std::string sample_method = jstring_to_std(env, jSampleMethod);
    const std::string sample_scheduler = jstring_to_std(env, jSampleScheduler);

    LOGI("SD generate start: model=%s %dx%d steps=%d cfg=%.2f sampler=%s sched=%s clipSkip=%d threads=%d img2img=%d",
         model_path.c_str(), width, height, steps, cfgScale,
         sample_method.empty() ? "auto" : sample_method.c_str(),
         sample_scheduler.empty() ? "auto" : sample_scheduler.c_str(),
         clipSkip,
         nThreads, jInitRgb != nullptr ? 1 : 0);

    sd_ctx_opt_t * ctx_opt = sd_ctx_opt_create();
    sd_img_gen_opt_t * img_opt = nullptr;
    sd_ctx_t * ctx = nullptr;
    sd_result_t * result = nullptr;
    sd_tensor_t * init_tensor = nullptr;

    ProgressCallbackState progress_state{};
    if (jProgressCallback != nullptr) {
        env->GetJavaVM(&progress_state.vm);
        jclass cls = env->GetObjectClass(jProgressCallback);
        if (cls) {
            progress_state.onProgress = env->GetMethodID(cls, "onProgress", "(II)V");
            env->DeleteLocalRef(cls);
        }
        if (progress_state.onProgress) {
            progress_state.callback = env->NewGlobalRef(jProgressCallback);
        }
    }

    auto cleanup = [&]() {
        sd_set_progress_callback(nullptr, nullptr);
        {
            std::lock_guard<std::mutex> lock(g_sd_active_mu);
            g_active_ctx = nullptr;
        }
        if (result) sd_result_free(result);
        if (ctx) sd_ctx_free(ctx);
        if (init_tensor) sd_tensor_free(init_tensor);
        if (img_opt) sd_opt_free(img_opt);
        if (ctx_opt) sd_opt_free(ctx_opt);
        if (progress_state.callback) {
            env->DeleteGlobalRef(progress_state.callback);
            progress_state.callback = nullptr;
        }
    };

    if (!ctx_opt) {
        cleanup();
        return nullptr;
    }

    sd_status_t st = sd_opt_set_string(ctx_opt, "model_path", model_path.c_str());
    if (st == SD_STATUS_OK) st = sd_opt_set_int(ctx_opt, "n_threads", std::max(1, static_cast<int>(nThreads)));
    if (st == SD_STATUS_OK) st = sd_opt_set_bool(ctx_opt, "enable_mmap", true);
    if (st == SD_STATUS_OK) st = sd_ctx_create(ctx_opt, &ctx);

    if (st != SD_STATUS_OK || !ctx) {
        const char * err = sd_get_last_error();
        LOGE("SD ctx_create failed (%d): %s", static_cast<int>(st), err ? err : "unknown");
        cleanup();
        return nullptr;
    }

    {
        std::lock_guard<std::mutex> lock(g_sd_active_mu);
        g_active_ctx = ctx;
        if (g_cancel_requested.load()) {
            sd_cancel_generation(ctx, SD_CANCEL_ALL);
        }
    }

    if (progress_state.callback) {
        sd_set_progress_callback(sd_jni_progress, &progress_state);
    }

    img_opt = sd_img_gen_opt_create();
    if (!img_opt) {
        cleanup();
        return nullptr;
    }

    st = sd_opt_set_string(img_opt, "prompt", prompt.c_str());
    if (st == SD_STATUS_OK && !neg_prompt.empty()) {
        st = sd_opt_set_string(img_opt, "negative_prompt", neg_prompt.c_str());
    }
    if (st == SD_STATUS_OK) st = sd_opt_set_int(img_opt, "width", width);
    if (st == SD_STATUS_OK) st = sd_opt_set_int(img_opt, "height", height);
    if (st == SD_STATUS_OK) st = sd_opt_set_int(img_opt, "seed", static_cast<int64_t>(seed));
    if (st == SD_STATUS_OK) st = sd_opt_set_int(img_opt, "sample.steps", std::max(1, static_cast<int>(steps)));
    if (st == SD_STATUS_OK) st = sd_opt_set_float(img_opt, "sample.guidance.txt_cfg", static_cast<double>(cfgScale));
    if (st == SD_STATUS_OK) st = sd_opt_set_bool(img_opt, "vae_tiling.enabled", true);
    if (st == SD_STATUS_OK && !sample_method.empty()) {
        st = sd_opt_set_string(img_opt, "sample.method", sample_method.c_str());
    }
    if (st == SD_STATUS_OK && !sample_scheduler.empty()) {
        st = sd_opt_set_string(img_opt, "sample.scheduler", sample_scheduler.c_str());
    }
    if (st == SD_STATUS_OK && clipSkip > 0) {
        st = sd_opt_set_int(img_opt, "clip_skip", static_cast<int64_t>(clipSkip));
    }

    if (st == SD_STATUS_OK && jInitRgb != nullptr) {
        const jsize rgb_len = env->GetArrayLength(jInitRgb);
        const size_t expected_len = static_cast<size_t>(width) * static_cast<size_t>(height) * 3u;
        if (static_cast<size_t>(rgb_len) == expected_len) {
            std::vector<uint8_t> rgb_buf(expected_len);
            env->GetByteArrayRegion(jInitRgb, 0, rgb_len, reinterpret_cast<jbyte *>(rgb_buf.data()));
            int64_t shape[3] = {3, static_cast<int64_t>(width), static_cast<int64_t>(height)};
            init_tensor = sd_tensor_create(SD_TENSOR_U8, 3, shape, rgb_buf.data(), expected_len);
            if (init_tensor) {
                st = sd_opt_set_tensor(img_opt, "init_image", init_tensor);
                if (st == SD_STATUS_OK) {
                    st = sd_opt_set_float(img_opt, "strength", static_cast<double>(std::clamp(strength, 0.05f, 1.0f)));
                }
            }
        }
    }

    if (st != SD_STATUS_OK) {
        const char * err = sd_get_last_error();
        LOGE("SD option setup failed (%d): %s", static_cast<int>(st), err ? err : "unknown");
        cleanup();
        return nullptr;
    }

    st = sd_generate_image(ctx, img_opt, &result);
    if (st == SD_STATUS_CANCELLED || g_cancel_requested.load()) {
        LOGI("SD generation cancelled");
        cleanup();
        return nullptr;
    }
    if (st != SD_STATUS_OK || !result || sd_result_get_image_count(result) == 0) {
        const char * err = sd_get_last_error();
        LOGE("SD generate_image failed (%d): %s", static_cast<int>(st), err ? err : "unknown");
        cleanup();
        return nullptr;
    }

    const sd_tensor_t * image = sd_result_get_image(result, 0);
    if (!image || sd_tensor_type(image) != SD_TENSOR_U8 || sd_tensor_rank(image) != 3) {
        LOGE("SD unexpected output tensor");
        cleanup();
        return nullptr;
    }

    const size_t nbytes = sd_tensor_byte_size(image);
    const void * data = sd_tensor_data(image);
    jbyteArray out = nullptr;
    if (data && nbytes > 0) {
        out = env->NewByteArray(static_cast<jsize>(nbytes));
        if (out) {
            env->SetByteArrayRegion(out, 0, static_cast<jsize>(nbytes), reinterpret_cast<const jbyte *>(data));
        }
    }

    LOGI("SD generate complete: %zu bytes", nbytes);
    cleanup();
    return out;
}
