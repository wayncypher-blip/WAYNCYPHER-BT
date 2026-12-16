#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>

#define TAG "WayncyperLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

#if WAYNCYPER_HAS_LLAMA
#include "llama.h"

namespace {
    std::mutex g_mutex;
    llama_model * g_model = nullptr;
    llama_context * g_ctx = nullptr;
    std::atomic<bool> g_stop{false};
    bool g_backend_ready = false;

    void free_locked() {
        if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
        if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    }
}
#endif

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_wayncyper_chat_NativeLlm_nativeEngineCompiled(JNIEnv *, jobject) {
#if WAYNCYPER_HAS_LLAMA
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jboolean JNICALL
Java_com_wayncyper_chat_NativeLlm_nativeLoad(JNIEnv * env, jobject, jstring jpath, jint threads) {
#if WAYNCYPER_HAS_LLAMA
    std::lock_guard<std::mutex> lock(g_mutex);
    const char * path = env->GetStringUTFChars(jpath, nullptr);
    if (!path) return JNI_FALSE;
    std::string model_path(path);
    env->ReleaseStringUTFChars(jpath, path);

    if (!g_backend_ready) {
        llama_backend_init();
        g_backend_ready = true;
    }
    free_locked();

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;
    g_model = llama_model_load_from_file(model_path.c_str(), mparams);
    if (!g_model) {
        LOGE("Failed to load GGUF: %s", model_path.c_str());
        return JNI_FALSE;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = 1024;
    cparams.n_batch = 256;
    cparams.n_threads = threads > 0 ? threads : 4;
    cparams.n_threads_batch = cparams.n_threads;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        LOGE("Failed to init llama_context");
        free_locked();
        return JNI_FALSE;
    }
    LOGI("SmolLM2 loaded cleanly (%s)", model_path.c_str());
    return JNI_TRUE;
#else
    (void) env; (void) jpath; (void) threads;
    return JNI_FALSE;
#endif
}

JNIEXPORT void JNICALL
Java_com_wayncyper_chat_NativeLlm_nativeStop(JNIEnv *, jobject) {
#if WAYNCYPER_HAS_LLAMA
    g_stop.store(true);
#endif
}

JNIEXPORT void JNICALL
Java_com_wayncyper_chat_NativeLlm_nativeFree(JNIEnv *, jobject) {
#if WAYNCYPER_HAS_LLAMA
    std::lock_guard<std::mutex> lock(g_mutex);
    g_stop.store(true);
    free_locked();
#endif
}

JNIEXPORT jstring JNICALL
Java_com_wayncyper_chat_NativeLlm_nativeGenerate(
    JNIEnv * env, jobject, jstring jprompt, jint max_tokens, jobject callback
) {
#if WAYNCYPER_HAS_LLAMA
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx) return env->NewStringUTF("");

    g_stop.store(false);
    llama_memory_clear(llama_get_memory(g_ctx), true);

    const char * raw_prompt = env->GetStringUTFChars(jprompt, nullptr);
    std::string prompt = raw_prompt ? raw_prompt : "";
    if (raw_prompt) env->ReleaseStringUTFChars(jprompt, raw_prompt);

    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    const int n_prompt = -llama_tokenize(vocab, prompt.c_str(), (int32_t)prompt.size(), nullptr, 0, true, true);
    if (n_prompt <= 0) return env->NewStringUTF("");

    std::vector<llama_token> tokens(n_prompt);
    if (llama_tokenize(vocab, prompt.c_str(), (int32_t)prompt.size(), tokens.data(), (int32_t)tokens.size(), true, true) < 0) {
        return env->NewStringUTF("");
    }

    jclass cbClass = callback ? env->GetObjectClass(callback) : nullptr;
    jmethodID onToken = cbClass ? env->GetMethodID(cbClass, "onToken", "(Ljava/lang/String;)V") : nullptr;

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(
        llama_vocab_n_tokens(llama_model_get_vocab(g_model)),
        64, 1.12f, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.92f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.72f));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    llama_batch batch = llama_batch_get_one(tokens.data(), (int32_t)tokens.size());
    if (llama_decode(g_ctx, batch) != 0) {
        llama_sampler_free(smpl);
        return env->NewStringUTF("");
    }

    std::string out;
    const int limit = max_tokens > 0 ? max_tokens : 256;
    for (int i = 0; i < limit && !g_stop.load(); ++i) {
        llama_token tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;

        char buf[256];
        int n = llama_token_to_piece(vocab, tok, buf, sizeof(buf), 0, true);
        if (n < 0) break;

        std::string piece(buf, n);
        // Stop cleanly if model emits ChatML end marker text
        if (piece.find("<|im_end|>") != std::string::npos) break;
        out += piece;
        if (out.size() >= 10 && out.compare(out.size() - 10, 10, "<|im_end|>") == 0) {
            out.erase(out.size() - 10);
            break;
        }

        if (callback && onToken && !piece.empty()) {
            jstring jp = env->NewStringUTF(piece.c_str());
            if (jp) {
                env->CallVoidMethod(callback, onToken, jp);
                env->DeleteLocalRef(jp);
            }
        }

        batch = llama_batch_get_one(&tok, 1);
        if (llama_decode(g_ctx, batch) != 0) break;
    }

    llama_sampler_free(smpl);
    return env->NewStringUTF(out.c_str());
#else
    (void) jprompt; (void) max_tokens; (void) callback;
    return env->NewStringUTF("");
#endif
}

} // extern "C"
