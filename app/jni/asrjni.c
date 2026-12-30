// TinyASR for text (2.16; live text, paragraphs, word times and word hints in 2.17): Polish and English models, Silero VAD, tinylid
// (which language) and tinypar (paragraphs) from third_party/tinyasr-c2e03f2 (Apache 2.0). Asr.java drives it:
//   open        both model paths, VAD, tinylid, tinypar (English loads when first needed: about 120 MB of memory each)
//   detect      which language a stretch of sound is: 0 no speech yet, 1 Polish, 2 English (only when tinylid is sure, p > 0.7)
//   live*       a live session: 40 ms pieces in, JSON events out (commit, partial, eou), as tinyasr.h describes
//   file*       a whole recording in pieces: JSON arrays of words out, bounded memory however long
// Strings come back as UTF-8 bytes (Java's modified UTF-8 would break some characters).
#define _GNU_SOURCE
#include <jni.h>
#include <pthread.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "tinyasr.h"
#include "tinylid.h"

typedef struct { tinyasr_models *pl, *en; TinylidModel *lid; int threads; char en_path[1024], vad_path[1024], para_path[1024]; } H;

// The phone's big cores (cpu_capacity within 10 % of the largest), as tinyasr.h recommends: each thread that calls tinyasr is pinned
// there once, and tinyasr's extra threads follow it.
static cpu_set_t big_set; static int big_n = -1;
static __thread int pinned;
static void find_big(void) {
    int cap[CPU_SETSIZE], n = 0, max = 0; big_n = 0; CPU_ZERO(&big_set);
    for (; n < CPU_SETSIZE; n++) {
        char p[64]; snprintf(p, sizeof p, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(p, "r"); if (!f) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0; fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    for (int i = 0; i < n; i++) if (max > 0 && cap[i] * 10 >= max * 9) { CPU_SET(i, &big_set); big_n++; }
}
static void pin(void) { if (!pinned) { pinned = 1; if (big_n > 0) sched_setaffinity(0, sizeof big_set, &big_set); } }
static double mono(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec + t.tv_nsec / 1e9; }

static unsigned char *slurp(const char *p, size_t *n) {
    FILE *f = fopen(p, "rb"); if (!f) return NULL;
    fseek(f, 0, SEEK_END); long b = ftell(f); fseek(f, 0, SEEK_SET);
    unsigned char *d = malloc(b > 0 ? b : 1); *n = fread(d, 1, b, f); fclose(f); return d;
}
static jbyteArray bytes(JNIEnv *e, const char *s, size_t n) { jbyteArray r = (*e)->NewByteArray(e, n); (*e)->SetByteArrayRegion(e, r, 0, n, (const jbyte *) s); return r; }
static char *str(JNIEnv *e, jstring j) { if (!j) return NULL; const char *s = (*e)->GetStringUTFChars(e, j, 0); char *c = strdup(s); (*e)->ReleaseStringUTFChars(e, j, s); return c; }
static pthread_mutex_t en_lock = PTHREAD_MUTEX_INITIALIZER; // the live thread and the writer may both ask for English first
static tinyasr_models *model(H *h, int lang) {
    if (lang != 2) return h->pl;
    pthread_mutex_lock(&en_lock);
    if (!h->en) { char err[256]; h->en = tinyasr_load_file(h->en_path, h->vad_path, err, sizeof err); if (h->en) { tinyasr_set_threads(h->en, h->threads); if (h->para_path[0]) tinyasr_set_para_file(h->en, h->para_path, err, sizeof err); } }
    pthread_mutex_unlock(&en_lock);
    return h->en ? h->en : h->pl;
}

JNIEXPORT jlong JNICALL Java_pl_dyktafon_Asr_open(JNIEnv *e, jclass c, jstring jpl, jstring jen, jstring jvad, jstring jlid, jstring jpara) {
    if (big_n < 0) find_big();
    pin();
    char *pl = str(e, jpl), *en = str(e, jen), *vad = str(e, jvad), *lid = str(e, jlid), *para = str(e, jpara);
    char err[512]; H *h = calloc(1, sizeof *h); size_t ln = 0, vn = 0; unsigned char *lb = slurp(lid, &ln), *vb = slurp(vad, &vn);
    h->pl = tinyasr_load_file(pl, vad, err, sizeof err);
    snprintf(h->en_path, sizeof h->en_path, "%s", en); snprintf(h->vad_path, sizeof h->vad_path, "%s", vad);
    if (para) snprintf(h->para_path, sizeof h->para_path, "%s", para);
    if (lb) { h->lid = tinylid_load(lb, ln); if (h->lid && vb) tinylid_set_vad(h->lid, vb, vn); }
    free(lb); free(vb);
    h->threads = big_n > 0 ? (big_n < 4 ? big_n : 4) : 2;
    if (h->pl) { tinyasr_set_threads(h->pl, h->threads); if (para) tinyasr_set_para_file(h->pl, para, err, sizeof err); }
    if (h->lid) tinylid_set_threads(h->lid, h->threads);
    free(pl); free(en); free(vad); free(lid); free(para);
    if (!h->pl) { tinylid_free(h->lid); free(h); return 0; }
    return (jlong)(intptr_t) h;
}

JNIEXPORT jint JNICALL Java_pl_dyktafon_Asr_detect(JNIEnv *e, jclass c, jlong jh, jfloatArray jx, jint n) {
    H *h = (H *)(intptr_t) jh; if (!h || !h->lid) return 1;
    pin();
    float *x = (*e)->GetFloatArrayElements(e, jx, 0); char l[32] = ""; float p = 0;
    int r = tinylid_detect(h->lid, x, n, "pl,en", l, sizeof l, &p);
    (*e)->ReleaseFloatArrayElements(e, jx, x, JNI_ABORT);
    return r != 1 ? 0 : !strcmp(l, "en") && p > 0.7f ? 2 : 1;
}

// Word hints: the recording's name (title) and the owner's list of names and words (description).
JNIEXPORT jlong JNICALL Java_pl_dyktafon_Asr_liveNew(JNIEnv *e, jclass c, jlong jh, jint lang, jstring jt, jstring jw) {
    H *h = (H *)(intptr_t) jh; if (!h) return 0;
    pin();
    char err[256]; tinyasr_session *s = tinyasr_session_new(model(h, lang), lang == 2 ? "en" : "pl", mono, 0, 1, err, sizeof err);
    char *t = str(e, jt), *w = str(e, jw);
    if (s && ((t && *t) || (w && *w))) tinyasr_session_set_context(s, t, w, NULL, 0);
    free(t); free(w);
    return (jlong)(intptr_t) s;
}
JNIEXPORT jbyteArray JNICALL Java_pl_dyktafon_Asr_livePush(JNIEnv *e, jclass c, jlong js, jshortArray jp, jint n) {
    tinyasr_session *s = (tinyasr_session *)(intptr_t) js; if (!s) return NULL;
    pin();
    float x[4096]; jshort *p = (*e)->GetShortArrayElements(e, jp, 0); if (n > 4096) n = 4096;
    for (int i = 0; i < n; i++) x[i] = p[i] / 32768.f;
    (*e)->ReleaseShortArrayElements(e, jp, p, JNI_ABORT);
    const char *j = tinyasr_session_push(s, x, n);
    return j && strcmp(j, "[]") ? bytes(e, j, strlen(j)) : NULL;
}
JNIEXPORT jbyteArray JNICALL Java_pl_dyktafon_Asr_liveFinish(JNIEnv *e, jclass c, jlong js) {
    tinyasr_session *s = (tinyasr_session *)(intptr_t) js; if (!s) return NULL;
    pin();
    const char *j = tinyasr_session_finish(s); return j ? bytes(e, j, strlen(j)) : NULL;
}
JNIEXPORT void JNICALL Java_pl_dyktafon_Asr_liveFree(JNIEnv *e, jclass c, jlong js) { tinyasr_session_free((tinyasr_session *)(intptr_t) js); }

JNIEXPORT jlong JNICALL Java_pl_dyktafon_Asr_fileNew(JNIEnv *e, jclass c, jlong jh, jint lang, jstring jt, jstring jw) {
    H *h = (H *)(intptr_t) jh; if (!h) return 0;
    pin();
    char err[256]; tinyasr_file *f = tinyasr_file_new(model(h, lang), lang == 2 ? "en" : "pl", 4, err, sizeof err);
    char *t = str(e, jt), *w = str(e, jw);
    if (f && ((t && *t) || (w && *w))) tinyasr_file_set_context(f, t, w, NULL, 0);
    free(t); free(w);
    return (jlong)(intptr_t) f;
}
static jbyteArray drain(JNIEnv *e, tinyasr_file *f) {
    size_t cap = 1024, len = 0; char *out = malloc(cap); const char *j;
    while ((j = tinyasr_file_next(f))) { size_t k = strlen(j); while (len + k + 1 > cap) { cap *= 2; out = realloc(out, cap); } memcpy(out + len, j, k); len += k; }
    jbyteArray r = len ? bytes(e, out, len) : NULL; free(out); return r;
}
JNIEXPORT jbyteArray JNICALL Java_pl_dyktafon_Asr_filePush(JNIEnv *e, jclass c, jlong jf, jfloatArray jx, jint n) {
    tinyasr_file *f = (tinyasr_file *)(intptr_t) jf; if (!f) return NULL;
    pin();
    float *x = (*e)->GetFloatArrayElements(e, jx, 0); tinyasr_file_push(f, x, n); (*e)->ReleaseFloatArrayElements(e, jx, x, JNI_ABORT);
    return drain(e, f);
}
JNIEXPORT jbyteArray JNICALL Java_pl_dyktafon_Asr_fileFinish(JNIEnv *e, jclass c, jlong jf) {
    tinyasr_file *f = (tinyasr_file *)(intptr_t) jf; if (!f) return NULL;
    pin();
    tinyasr_file_finish(f); return drain(e, f);
}
JNIEXPORT void JNICALL Java_pl_dyktafon_Asr_fileFree(JNIEnv *e, jclass c, jlong jf) { tinyasr_file_free((tinyasr_file *)(intptr_t) jf); }

JNIEXPORT void JNICALL Java_pl_dyktafon_Asr_close(JNIEnv *e, jclass c, jlong jh) {
    H *h = (H *)(intptr_t) jh; if (!h) return;
    tinyasr_free(h->pl); tinyasr_free(h->en); tinylid_free(h->lid); free(h);
}
