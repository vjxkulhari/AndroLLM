#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <mutex>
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
    std::mutex mtx;
    std::vector<llama_token> cached_tokens;
    int32_t last_input_tokens = 0;
    int32_t last_cached_prefix_tokens = 0;
    int32_t last_evaluated_tokens = 0;
    int32_t last_output_tokens = 0;
    int32_t context_size = 2048;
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

    std::lock_guard<std::mutex> lock(handle->mtx);
    const llama_vocab * vocab = llama_model_get_vocab(handle->model);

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

    // Incremental KV cache prefix matching
    size_t common_prefix = 0;
    while (common_prefix < handle->cached_tokens.size() &&
           common_prefix < prompt_tokens.size() &&
           handle->cached_tokens[common_prefix] == prompt_tokens[common_prefix]) {
        common_prefix++;
    }
    if (common_prefix == prompt_tokens.size() && common_prefix > 0) {
        // Ensure at least 1 token is evaluated so logits at index -1 are valid
        common_prefix--;
    }

    if (common_prefix > 0) {
        if (!llama_memory_seq_rm(llama_get_memory(handle->ctx), 0, static_cast<llama_pos>(common_prefix), -1)) {
            llama_memory_clear(llama_get_memory(handle->ctx), true);
            common_prefix = 0;
        }
    } else {
        llama_memory_clear(llama_get_memory(handle->ctx), true);
    }

    handle->last_input_tokens = static_cast<int32_t>(prompt_tokens.size());
    handle->last_cached_prefix_tokens = static_cast<int32_t>(common_prefix);
    handle->last_evaluated_tokens = static_cast<int32_t>(prompt_tokens.size() - common_prefix);
    handle->last_output_tokens = 0;

    auto sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(top_k > 0 ? top_k : 40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(top_p > 0.0f ? top_p : 0.9f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature >= 0.0f ? temperature : 0.7f));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    const int32_t n_batch = std::max<int32_t>(1, static_cast<int32_t>(llama_n_batch(handle->ctx)));
    for (size_t offset = common_prefix; offset < prompt_tokens.size(); offset += static_cast<size_t>(n_batch)) {
        const int32_t chunk = static_cast<int32_t>(std::min<size_t>(static_cast<size_t>(n_batch), prompt_tokens.size() - offset));
        llama_batch batch = llama_batch_get_one(prompt_tokens.data() + offset, chunk);
        if (llama_decode(handle->ctx, batch) != 0) {
            LOGE("llama_decode failed on prompt chunk at offset %zu", offset);
            handle->cached_tokens.clear();
            llama_memory_clear(llama_get_memory(handle->ctx), true);
            llama_sampler_free(smpl);
            return;
        }
    }
    handle->cached_tokens = prompt_tokens;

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

        llama_batch batch = llama_batch_get_one(&new_token_id, 1);
        if (llama_decode(handle->ctx, batch) != 0) {
            LOGE("llama_decode failed during generation");
            break;
        }
        handle->cached_tokens.push_back(new_token_id);
        handle->last_output_tokens++;
        n_decoded++;
    }

    llama_sampler_free(smpl);
}

JNIEXPORT jint JNICALL
Java_com_modelflow_core_locallm_LocalLlmEngine_nativeCountTokens(
        JNIEnv * env, jobject /* thiz */, jlong handle_ptr, jstring text_jstr) {
    auto * handle = reinterpret_cast<LlamaHandle *>(handle_ptr);
    if (!handle || !handle->model || !text_jstr) return -1;

    const char * text_cstr = env->GetStringUTFChars(text_jstr, nullptr);
    if (!text_cstr) return -1;
    std::string text(text_cstr);
    env->ReleaseStringUTFChars(text_jstr, text_cstr);

    const llama_vocab * vocab = llama_model_get_vocab(handle->model);
    const int n_tokens = -llama_tokenize(
            vocab,
            text.c_str(),
            static_cast<int32_t>(text.size()),
            nullptr,
            0,
            true,
            true
    );
    return n_tokens > 0 ? static_cast<jint>(n_tokens) : 0;
}

JNIEXPORT void JNICALL
Java_com_modelflow_core_locallm_LocalLlmEngine_nativeClearKvCache(
        JNIEnv * /* env */, jobject /* thiz */, jlong handle_ptr) {
    auto * handle = reinterpret_cast<LlamaHandle *>(handle_ptr);
    if (!handle || !handle->ctx) return;
    std::lock_guard<std::mutex> lock(handle->mtx);
    handle->cached_tokens.clear();
    llama_memory_clear(llama_get_memory(handle->ctx), true);
}

JNIEXPORT jintArray JNICALL
Java_com_modelflow_core_locallm_LocalLlmEngine_nativeGetLastEvalStats(
        JNIEnv * env, jobject /* thiz */, jlong handle_ptr) {
    jintArray result = env->NewIntArray(5);
    if (!result) return nullptr;
    jint vals[5] = {0, 0, 0, 0, 2048};
    auto * handle = reinterpret_cast<LlamaHandle *>(handle_ptr);
    if (handle) {
        vals[0] = handle->last_input_tokens;
        vals[1] = handle->last_cached_prefix_tokens;
        vals[2] = handle->last_evaluated_tokens;
        vals[3] = handle->last_output_tokens;
        vals[4] = handle->ctx ? static_cast<jint>(llama_n_ctx(handle->ctx)) : handle->context_size;
    }
    env->SetIntArrayRegion(result, 0, 5, vals);
    return result;
}

} // extern "C"
