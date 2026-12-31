/* Thin JNI bridge around hev_socks5_tunnel_main / quit / stats. */
#ifdef ANDROID

#include <jni.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>

#include "hev-main.h"

typedef struct {
    char *yaml;
    int fd;
} WorkItem;

static atomic_int g_running = 0;
static atomic_int g_stop = 0;
static pthread_t g_thread;
static int g_thread_started = 0;
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;

static void free_item(WorkItem *w) {
    if (w) {
        free(w->yaml);
        free(w);
    }
}

static void *worker_main(void *arg) {
    WorkItem *w = (WorkItem *)arg;
    if (!atomic_load(&g_stop)) {
        hev_socks5_tunnel_main_from_str((const unsigned char *)w->yaml,
                                        (unsigned int)strlen(w->yaml), w->fd);
    }
    atomic_store(&g_running, 0);
    free_item(w);
    return NULL;
}

static jboolean JNICALL native_start(JNIEnv *env, jclass cls, jstring yaml, jint fd) {
    (void)cls;
    pthread_mutex_lock(&g_lock);
    if (atomic_load(&g_running)) {
        pthread_mutex_unlock(&g_lock);
        return JNI_TRUE;
    }
    if (g_thread_started) {
        pthread_mutex_unlock(&g_lock);
        pthread_join(g_thread, NULL);
        pthread_mutex_lock(&g_lock);
        g_thread_started = 0;
    }
    const char *s = (*env)->GetStringUTFChars(env, yaml, NULL);
    if (!s) {
        pthread_mutex_unlock(&g_lock);
        return JNI_FALSE;
    }
    WorkItem *w = (WorkItem *)calloc(1, sizeof(WorkItem));
    if (w) {
        w->yaml = strdup(s);
        w->fd = fd;
    }
    (*env)->ReleaseStringUTFChars(env, yaml, s);
    if (!w || !w->yaml) {
        free_item(w);
        pthread_mutex_unlock(&g_lock);
        return JNI_FALSE;
    }
    atomic_store(&g_stop, 0);
    atomic_store(&g_running, 1);
    if (pthread_create(&g_thread, NULL, worker_main, w) != 0) {
        atomic_store(&g_running, 0);
        free_item(w);
        pthread_mutex_unlock(&g_lock);
        return JNI_FALSE;
    }
    g_thread_started = 1;
    pthread_mutex_unlock(&g_lock);
    return JNI_TRUE;
}

static jboolean JNICALL native_stop(JNIEnv *env, jclass cls) {
    (void)env;
    (void)cls;
    pthread_mutex_lock(&g_lock);
    if (!g_thread_started) {
        pthread_mutex_unlock(&g_lock);
        return JNI_TRUE;
    }
    atomic_store(&g_stop, 1);
    hev_socks5_tunnel_quit();
    pthread_mutex_unlock(&g_lock);
    pthread_join(g_thread, NULL);
    pthread_mutex_lock(&g_lock);
    g_thread_started = 0;
    atomic_store(&g_running, 0);
    pthread_mutex_unlock(&g_lock);
    return JNI_TRUE;
}

static jboolean JNICALL native_is_running(JNIEnv *env, jclass cls) {
    (void)env;
    (void)cls;
    return atomic_load(&g_running) ? JNI_TRUE : JNI_FALSE;
}

static jlongArray JNICALL native_stats(JNIEnv *env, jclass cls) {
    (void)cls;
    size_t txp = 0, txb = 0, rxp = 0, rxb = 0;
    hev_socks5_tunnel_stats(&txp, &txb, &rxp, &rxb);
    jlong arr[4] = {(jlong)txp, (jlong)txb, (jlong)rxp, (jlong)rxb};
    jlongArray out = (*env)->NewLongArray(env, 4);
    if (out) (*env)->SetLongArrayRegion(env, out, 0, 4, arr);
    return out;
}

static JNINativeMethod methods[] = {
    {"nativeStart", "(Ljava/lang/String;I)Z", (void *)native_start},
    {"nativeStop", "()Z", (void *)native_stop},
    {"nativeIsRunning", "()Z", (void *)native_is_running},
    {"nativeStats", "()[J", (void *)native_stats},
};

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass cls = (*env)->FindClass(env, "com/dtou/nonroot/TProxyBridge");
    if (!cls) return JNI_ERR;
    if ((*env)->RegisterNatives(env, cls, methods,
                                sizeof(methods) / sizeof(methods[0])) != 0) {
        return JNI_ERR;
    }
    (*env)->DeleteLocalRef(env, cls);
    return JNI_VERSION_1_6;
}

#endif
