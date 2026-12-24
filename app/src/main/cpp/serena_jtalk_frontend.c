/*
 * Serena: Open JTalk text analysis for Style-Bert-VITS2.
 *
 * Style-Bert-VITS2 needs, for each sentence, Open JTalk's word list (surface and reading) and
 * its full-context labels (phonemes with accent positions). Serena already ships Open JTalk in
 * libopenjtalk_jni.so (with the MeCab dictionary in assets/jtalk/dic); this small library looks
 * up that library's own public Open JTalk functions with dlsym and runs the text front end
 * only (no HTS voice). The Mecab, NJD and JPCommon structs are kept opaque, in zeroed buffers
 * larger than the real structs.
 */
#include <jni.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <android/log.h>

#define TAG "SerenaJTalkFrontend"
#define STRUCT_BYTES 4096

typedef int (*fn_i_p)(void *);
typedef void (*fn_v_p)(void *);
typedef int (*fn_load)(void *, const char *);
typedef void (*fn_text2mecab)(char *, const char *);
typedef int (*fn_analysis)(void *, const char *);
typedef char **(*fn_get_feature)(void *);
typedef int (*fn_get_size)(void *);
typedef void (*fn_mecab2njd)(void *, char **, int);
typedef void (*fn_njd2jpcommon)(void *, void *);
typedef void (*fn_node_sprint)(void *, char *, const char *);

/* NJD { NJDNode *head, *tail; }; NJDNode's "next" pointer (njd.h, checked in the shipped arm64 library). */
#define NJD_HEAD(njd) (*(void **) (njd))
#define NJD_NODE_NEXT(node) (*(void **) ((char *) (node) + 0x70))

static pthread_mutex_t g_mutex = PTHREAD_MUTEX_INITIALIZER;
static int g_ready = 0;
static char g_mecab[STRUCT_BYTES], g_njd[STRUCT_BYTES], g_jpc[STRUCT_BYTES];

static fn_i_p Mecab_initialize, Mecab_refresh, NJD_initialize, NJD_refresh, JPCommon_initialize, JPCommon_refresh;
static fn_v_p njd_set_pronunciation, njd_set_digit, njd_set_accent_phrase, njd_set_accent_type,
        njd_set_unvoiced_vowel, njd_set_long_vowel, JPCommon_make_label;
static fn_load Mecab_load;
static fn_text2mecab text2mecab;
static fn_analysis Mecab_analysis;
static fn_get_feature Mecab_get_feature, JPCommon_get_label_feature;
static fn_get_size Mecab_get_size, JPCommon_get_label_size;
static fn_mecab2njd mecab2njd;
static fn_njd2jpcommon njd2jpcommon;
static fn_node_sprint NJDNode_sprint;

#define SYM(h, name) do { *(void **)(&name) = dlsym(h, #name); if (!(name)) { \
    __android_log_print(ANDROID_LOG_ERROR, TAG, "missing %s", #name); return 0; } } while (0)

static int resolve(void) {
    void *h = dlopen("libopenjtalk_jni.so", RTLD_NOW);
    if (!h) { __android_log_print(ANDROID_LOG_ERROR, TAG, "dlopen: %s", dlerror()); return 0; }
    SYM(h, Mecab_initialize); SYM(h, Mecab_refresh); SYM(h, Mecab_load); SYM(h, Mecab_analysis);
    SYM(h, Mecab_get_feature); SYM(h, Mecab_get_size); SYM(h, text2mecab); SYM(h, mecab2njd);
    SYM(h, NJD_initialize); SYM(h, NJD_refresh); SYM(h, NJDNode_sprint);
    SYM(h, njd_set_pronunciation); SYM(h, njd_set_digit); SYM(h, njd_set_accent_phrase);
    SYM(h, njd_set_accent_type); SYM(h, njd_set_unvoiced_vowel); SYM(h, njd_set_long_vowel);
    SYM(h, njd2jpcommon); SYM(h, JPCommon_initialize); SYM(h, JPCommon_refresh);
    SYM(h, JPCommon_make_label); SYM(h, JPCommon_get_label_size); SYM(h, JPCommon_get_label_feature);
    return 1;
}

/*
 * Returns the NJD words (one per line, comma separated, Open JTalk's NJD_sprint format),
 * then a line "\x1e", then the full-context labels (one per line). Null on failure.
 */
JNIEXPORT jstring JNICALL
Java_com_kapamilya_serena_speech_SbvJTalkFrontend_nativeAnalyze(JNIEnv *env, jclass cls, jstring jtext, jstring jdic) {
    if (jtext == NULL || jdic == NULL) return NULL;
    const char *text = (*env)->GetStringUTFChars(env, jtext, NULL);
    const char *dic = (*env)->GetStringUTFChars(env, jdic, NULL);
    jstring result = NULL;
    pthread_mutex_lock(&g_mutex);
    if (!g_ready) {
        if (resolve()) {
            memset(g_mecab, 0, sizeof g_mecab); memset(g_njd, 0, sizeof g_njd); memset(g_jpc, 0, sizeof g_jpc);
            Mecab_initialize(g_mecab); NJD_initialize(g_njd); JPCommon_initialize(g_jpc);
            if (Mecab_load(g_mecab, dic) == 1) g_ready = 1;
            else __android_log_print(ANDROID_LOG_ERROR, TAG, "Mecab_load failed: %s", dic);
        }
    }
    if (g_ready && text[0] != '\0') {
        size_t len = strlen(text);
        char *mecab_in = (char *) calloc(len * 4 + 1024, 1);
        size_t njd_cap = len * 512 + 65536;
        char *njd_out = (char *) calloc(njd_cap, 1);
        if (mecab_in && njd_out) {
            text2mecab(mecab_in, text);
            Mecab_analysis(g_mecab, mecab_in);
            mecab2njd(g_njd, Mecab_get_feature(g_mecab), Mecab_get_size(g_mecab));
            njd_set_pronunciation(g_njd);
            njd_set_digit(g_njd);
            njd_set_accent_phrase(g_njd);
            njd_set_accent_type(g_njd);
            njd_set_unvoiced_vowel(g_njd);
            njd_set_long_vowel(g_njd);
            /*
             * Write each word at the end of the buffer. The library's own NJD_sprint does
             * sprintf(buff, "%s...", buff, ...), which reads and writes the same buffer: undefined
             * in C, and with some C libraries only the last word is left.
             */
            size_t used = 0;
            for (void *node = NJD_HEAD(g_njd); node != NULL && used + 4096 < njd_cap; node = NJD_NODE_NEXT(node)) {
                NJDNode_sprint(node, njd_out + used, "\n");
                used += strlen(njd_out + used);
            }
            njd2jpcommon(g_jpc, g_njd);
            JPCommon_make_label(g_jpc);
            int n = JPCommon_get_label_size(g_jpc);
            char **labels = JPCommon_get_label_feature(g_jpc);
            size_t total = strlen(njd_out) + 8;
            for (int i = 0; i < n; i++) total += strlen(labels[i]) + 1;
            char *out = (char *) malloc(total);
            if (out) {
                strcpy(out, njd_out);
                strcat(out, "\x1e\n");
                for (int i = 0; i < n; i++) { strcat(out, labels[i]); strcat(out, "\n"); }
                result = (*env)->NewStringUTF(env, out);
                free(out);
            }
            JPCommon_refresh(g_jpc);
            NJD_refresh(g_njd);
            Mecab_refresh(g_mecab);
        }
        free(mecab_in);
        free(njd_out);
    }
    pthread_mutex_unlock(&g_mutex);
    (*env)->ReleaseStringUTFChars(env, jtext, text);
    (*env)->ReleaseStringUTFChars(env, jdic, dic);
    return result;
}
