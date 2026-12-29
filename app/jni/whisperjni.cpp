// Whisper for text (2.11): whisper.cpp 1.9.6, on the phone's processor only. One model, opened once; each call writes the text of one
// stretch of 16 kHz sound. Language: Polish, English, or either (chosen per stretch from Whisper's own language guess, between those two only).
#include <jni.h>
#include <string>
#include <vector>
#include "whisper.h"
#ifdef __ANDROID__
#include <android/log.h>
#endif

static void quiet(enum ggml_log_level level, const char * text, void *) {
#ifdef __ANDROID__
    if (level >= GGML_LOG_LEVEL_ERROR) __android_log_write(ANDROID_LOG_ERROR, "whisper", text);
#else
    (void) level; (void) text;
#endif
}

extern "C" {

JNIEXPORT jlong JNICALL Java_pl_dyktafon_WhisperLib_open(JNIEnv * e, jclass, jstring path) {
    whisper_log_set(quiet, nullptr);
    const char * p = e->GetStringUTFChars(path, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    whisper_context * ctx = whisper_init_from_file_with_params(p, cp);
    e->ReleaseStringUTFChars(path, p);
    return (jlong) ctx;
}

// lang: 0 Polish or English, 1 Polish, 2 English. Returns UTF-8 "pl\ttext" or "en\ttext", or null on failure.
JNIEXPORT jbyteArray JNICALL Java_pl_dyktafon_WhisperLib_run(JNIEnv * e, jclass, jlong h, jfloatArray pcm, jint n, jint lang, jint threads, jstring prompt) {
    whisper_context * ctx = (whisper_context *) h;
    if (!ctx || n <= 0) return nullptr;
    std::vector<float> a(n);
    e->GetFloatArrayRegion(pcm, 0, n, a.data());
    const char * use = lang == 1 ? "pl" : lang == 2 ? "en" : nullptr;
    if (!use) {
        std::vector<float> probs(whisper_lang_max_id() + 1, 0.0f);
        if (whisper_pcm_to_mel(ctx, a.data(), n, threads) != 0 || whisper_lang_auto_detect(ctx, 0, threads, probs.data()) < 0) use = "pl";
        else { const float en = probs[whisper_lang_id("en")], pl = probs[whisper_lang_id("pl")]; use = en > 0.7f && en > 2 * pl ? "en" : "pl"; } // English only when clear (2.15)
    }
    std::string pr;
    if (prompt) { const char * c = e->GetStringUTFChars(prompt, nullptr); pr = c; e->ReleaseStringUTFChars(prompt, c); }
    whisper_full_params fp = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    fp.n_threads = threads;
    fp.language = use;
    fp.translate = false;
    fp.no_context = true;
    fp.no_timestamps = true;
    fp.print_progress = false; fp.print_realtime = false; fp.print_special = false; fp.print_timestamps = false;
    fp.suppress_blank = true;
    fp.suppress_nst = true;
    fp.initial_prompt = pr.empty() ? nullptr : pr.c_str();
    if (whisper_full(ctx, fp, a.data(), n) != 0) return nullptr;
    std::string out = use;
    out += '\t';
    for (int i = 0; i < whisper_full_n_segments(ctx); i++) out += whisper_full_get_segment_text(ctx, i);
    jbyteArray r = e->NewByteArray((jsize) out.size());
    e->SetByteArrayRegion(r, 0, (jsize) out.size(), (const jbyte *) out.data());
    return r;
}

JNIEXPORT void JNICALL Java_pl_dyktafon_WhisperLib_close(JNIEnv *, jclass, jlong h) { if (h) whisper_free((whisper_context *) h); }

JNIEXPORT jstring JNICALL Java_pl_dyktafon_WhisperLib_system(JNIEnv * e, jclass) { return e->NewStringUTF(whisper_print_system_info()); }

}
