// TinyASR for text (2.16): Polish and English models, Silero VAD and tinylid (which language) from third_party/tinyasr-c2e03f2 (Apache 2.0).
// One Asr.open handle holds both models and tinylid; run writes one stretch of 16 kHz sound as "pl\t" or "en\t" followed by the JSON
// arrays of words tinyasr gives ([{"text":..,"start":..,"end":..}, ...]), which Asr.java joins.
#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "tinyasr.h"
#include "tinylid.h"

typedef struct { tinyasr_models *pl, *en; TinylidModel *lid; int threads; char en_path[1024], vad_path[1024]; } H; // English loads when first heard (about 120 MB of memory each)

// The phone's big cores (cpu_capacity within 10 % of the largest), as tinyasr.h recommends: the calling thread is pinned there, and
// tinyasr's extra threads follow it. Returns how many (0: unknown, nothing pinned).
static int pin_big(void) {
    int cap[CPU_SETSIZE], n = 0, max = 0, big = 0;
    for (; n < CPU_SETSIZE; n++) {
        char p[64]; snprintf(p, sizeof p, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(p, "r"); if (!f) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0; fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    cpu_set_t set; CPU_ZERO(&set);
    for (int i = 0; i < n; i++) if (max > 0 && cap[i] * 10 >= max * 9) { CPU_SET(i, &set); big++; }
    if (big > 0) sched_setaffinity(0, sizeof set, &set);
    return big;
}

static unsigned char *slurp(const char *p, size_t *n) {
    FILE *f = fopen(p, "rb"); if (!f) return NULL;
    fseek(f, 0, SEEK_END); long b = ftell(f); fseek(f, 0, SEEK_SET);
    unsigned char *d = malloc(b > 0 ? b : 1); *n = fread(d, 1, b, f); fclose(f); return d;
}

JNIEXPORT jlong JNICALL Java_pl_dyktafon_Asr_open(JNIEnv *e, jclass c, jstring jpl, jstring jen, jstring jvad, jstring jlid) {
    const char *pl = (*e)->GetStringUTFChars(e, jpl, 0), *en = (*e)->GetStringUTFChars(e, jen, 0), *vad = (*e)->GetStringUTFChars(e, jvad, 0), *lid = (*e)->GetStringUTFChars(e, jlid, 0);
    char err[512]; H *h = calloc(1, sizeof *h); size_t ln = 0, vn = 0; unsigned char *lb = slurp(lid, &ln), *vb = slurp(vad, &vn);
    h->pl = tinyasr_load_file(pl, vad, err, sizeof err);
    snprintf(h->en_path, sizeof h->en_path, "%s", en); snprintf(h->vad_path, sizeof h->vad_path, "%s", vad);
    if (lb) { h->lid = tinylid_load(lb, ln); if (h->lid && vb) tinylid_set_vad(h->lid, vb, vn); }
    free(lb); free(vb);
    int big = pin_big(); h->threads = big > 0 ? (big < 4 ? big : 4) : 2;
    tinyasr_set_threads(h->pl, h->threads); if (h->lid) tinylid_set_threads(h->lid, h->threads);
    (*e)->ReleaseStringUTFChars(e, jpl, pl); (*e)->ReleaseStringUTFChars(e, jen, en); (*e)->ReleaseStringUTFChars(e, jvad, vad); (*e)->ReleaseStringUTFChars(e, jlid, lid);
    if (!h->pl) { tinylid_free(h->lid); free(h); return 0; }
    return (jlong)(intptr_t) h;
}

// lang: 0 either (tinylid chooses, Polish when unsure or no speech), 1 Polish, 2 English.
JNIEXPORT jbyteArray JNICALL Java_pl_dyktafon_Asr_run(JNIEnv *e, jclass c, jlong jh, jfloatArray jpcm, jint n, jint lang) {
    H *h = (H *)(intptr_t) jh; if (!h) return NULL;
    pin_big();
    float *x = (*e)->GetFloatArrayElements(e, jpcm, 0);
    const char *use = lang == 2 ? "en" : "pl";
    if (lang == 0 && h->lid) { char l[32] = ""; float p = 0; if (tinylid_detect(h->lid, x, n, "pl,en", l, sizeof l, &p) == 1 && !strcmp(l, "en") && p > 0.7f) use = "en"; }
    char err[256];
    if (use[0] == 'e' && !h->en) { h->en = tinyasr_load_file(h->en_path, h->vad_path, err, sizeof err); tinyasr_set_threads(h->en, h->threads); if (!h->en) use = "pl"; }
    tinyasr_file *f = tinyasr_file_new(use[0] == 'e' ? h->en : h->pl, use, 4, err, sizeof err);
    size_t cap = 4096, len = 3; char *out = malloc(cap); memcpy(out, use, 2); out[2] = '\t';
    if (f) {
        for (int i = 0; i < n + 16000; i += 16000) { // a second at a time, then finish
            if (i < n) tinyasr_file_push(f, x + i, n - i < 16000 ? n - i : 16000); else tinyasr_file_finish(f);
            const char *j;
            while ((j = tinyasr_file_next(f))) { size_t k = strlen(j); if (len + k + 1 > cap) { while (len + k + 1 > cap) cap *= 2; out = realloc(out, cap); } memcpy(out + len, j, k); len += k; }
        }
        tinyasr_file_free(f);
    }
    (*e)->ReleaseFloatArrayElements(e, jpcm, x, JNI_ABORT);
    jbyteArray r = (*e)->NewByteArray(e, len); (*e)->SetByteArrayRegion(e, r, 0, len, (const jbyte *) out); free(out);
    return r;
}

JNIEXPORT void JNICALL Java_pl_dyktafon_Asr_close(JNIEnv *e, jclass c, jlong jh) {
    H *h = (H *)(intptr_t) jh; if (!h) return;
    tinyasr_free(h->pl); tinyasr_free(h->en); tinylid_free(h->lid); free(h);
}
