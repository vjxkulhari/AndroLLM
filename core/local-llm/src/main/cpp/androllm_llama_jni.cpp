#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <string>
#include <vector>
#include "llama.h"

#define TAG "AndroLLM_Llama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

static void android_llama_log_callback(ggml_log_level level, const char * text, void * /* user_data */) {
    if (!text) return;
    if (level == GGML_LOG_LEVEL_ERROR) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "%s", text);
    } else if (level == GGML_LOG_LEVEL_WARN) {
        __android_log_print(ANDROID_LOG_WARN, TAG, "%s", text);
    } else {
        __android_log_print(ANDROID_LOG_INFO, TAG, "%s", text);
    }
}

struct LlamaHandle {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    std::atomic<bool> stop_requested{false};
};

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_modelflow_core_locallm_LocalLlmEngine_nativeLoadModel(
        JNIEnv * env,
        jobject /* thiz */,
        jstring model_path,
        jint context_length,
        jint threads) {
    const char * path = env->GetStringUTFChars(model_path, nullptr);
    if (!path) return 0L;

    llama_log_set(android_llama_log_callback, nullptr);
    llama_backend_init();
    LOGI("Loading GGUF model from path: %s", path);

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;

    llama_model * model = llama_model_load_from_file(path, model_params);
    env->ReleaseStringUTFChars(model_path, path);

    if (!model) {
        LOGE("llama_model_load_from_file failed for GGUF model");
        return 0L;
    }

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = static_cast<uint32_t>(context_length > 0 ? context_length : 2048);
    ctx_params.n_threads = threads > 0 ? threads : 4;
    ctx_params.n_threads_batch = ctx_params.n_threads;

    llama_context * ctx = llama_init_from_model(model, ctx_params);
    if (!ctx) {
        LOGE("Failed to create llama_context");
        llama_model_free(model);
        return 0L;
    }

    auto * handle = new LlamaHandle();
    handle->model = model;
    handle->ctx = ctx;
    LOGI("Loaded GGUF model successfully (ctx=%u, threads=%d)", ctx_params.n_ctx, ctx_params.n_threads);
    return reinterpret_cast<jlong>(handle);
}

JNIEXPORT void JNICALL
Java_com_modelflow_core_locallm_LocalLlmEngine_nativeUnloadModel(
        JNIEnv * /* env */,
        jobject /* thiz */,
        jlong handle_ptr) {
    if (handle_ptr == 0L) return;
    auto * handle = reinterpret_cast<LlamaHandle *>(handle_ptr);
    if (handle->ctx) llama_free(handle->ctx);
    if (handle->model) llama_model_free(handle->model);
    delete handle;
    LOGI("Unloaded GGUF model");
}

JNIEXPORT void JNICALL
Java_com_modelflow_core_locallm_LocalLlmEngine_nativeStopGeneration(
        JNIEnv * /* env */,
        jobject /* thiz */,
        jlong handle_ptr) {
    if (handle_ptr == 0L) return;
    auto * handle = reinterpret_cast<LlamaHandle *>(handle_ptr);
    handle->stop_requested.store(true);
}

JNIEXPORT void JNICALL
Java_com_modelflow_core_locallm_LocalLlmEngine_nativeGenerate(
        JNIEnv * env,
        jobject /* thiz */,
        jlong handle_ptr,
        jstring prompt_jstr,
        jfloat temperature,
        jint top_k,
        jfloat top_p,
        jint max_tokens,
        jobject on_token_cb) {
    if (handle_ptr == 0L) return;
    auto * handle = reinterpret_cast<LlamaHandle *>(handle_ptr);
    handle->stop_requested.store(false);

    const char * prompt_cstr = env->GetStringUTFChars(prompt_jstr, nullptr);
    if (!prompt_cstr) return;
    std::string prompt(prompt_cstr);
    env->ReleaseStringUTFChars(prompt_jstr, prompt_cstr);

    jclass cb_class = env->GetObjectClass(on_token_cb);
    jmethodID invoke_method = env->GetMethodID(cb_class, "invoke", "(Ljava/lang/Object;)Ljava/lang/Object;");
    if (!invoke_method) {
        LOGE("Failed to find Function1.invoke");
        return;
    }

    const llama_vocab * vocab = llama_model_get_vocab(handle->model);

    // Clear KV cache / memory for fresh prompt evaluation
    llama_memory_clear(llama_get_memory(handle->ctx), true);

    const int n_prompt = -llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), nullptr, 0, true, true);
    if (n_prompt <= 0) {
        LOGE("Tokenization failed");
        return;
    }
    std::vector<llama_token> prompt_tokens(n_prompt);
    if (llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), prompt_tokens.data(), n_prompt, true, true) < 0) {
        LOGE("Tokenization failed on second pass");
        return;
    }

    auto sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(top_k > 0 ? top_k : 40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(top_p > 0.0f ? top_p : 0.9f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature >= 0.0f ? temperature : 0.7f));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    llama_batch batch = llama_batch_get_one(prompt_tokens.data(), static_cast<int32_t>(prompt_tokens.size()));
    if (llama_decode(handle->ctx, batch) != 0) {
        LOGE("llama_decode failed on prompt");
        llama_sampler_free(smpl);
        return;
    }

    int n_decoded = 0;
    const int max_gen = max_tokens > 0 ? max_tokens : 512;

    while (n_decoded < max_gen && !handle->stop_requested.load()) {
        llama_token new_token_id = llama_sampler_sample(smpl, handle->ctx, -1);
        if (llama_vocab_is_eog(vocab, new_token_id)) {
            break;
        }

        char buf[256];
        int n = llama_token_to_piece(vocab, new_token_id, buf, sizeof(buf), 0, true);
        if (n > 0) {
            std::string piece(buf, n);
            jstring jpiece = env->NewStringUTF(piece.c_str());
            jobject res = env->CallObjectMethod(on_token_cb, invoke_method, jpiece);
            if (res) env->DeleteLocalRef(res);
            env->DeleteLocalRef(jpiece);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                break;
            }
        }

        batch = llama_batch_get_one(&new_token_id, 1);
        if (llama_decode(handle->ctx, batch) != 0) {
            LOGE("llama_decode failed during generation");
            break;
        }
        n_decoded++;
    }

    llama_sampler_free(smpl);
}

} // extern "C"
