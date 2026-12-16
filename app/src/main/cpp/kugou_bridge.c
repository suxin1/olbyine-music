/*
 * kugou_bridge.c —— 酷狗本地 API 服务（libkugou_server.so）的 JNI 桥接层。
 *
 * md3Music 的 Rust 产物只导出纯 C 符号（start_server / stop_server /
 * is_server_running / get_server_port），它自带的 JNI 符号绑定了
 * Java_com_md3music_md3music_KugouApiService_*，本项目无法直接使用。
 *
 * 这里用 dlopen + dlsym 调用纯 C 符号，再以本项目包名导出 JNI，
 * 好处是 **不需要修改任何 Rust 源码**：上游升级时直接替换 .so 即可。
 *
 * 加载路径由 Kotlin 侧传入绝对路径（applicationInfo.nativeLibraryDir），
 * 避免 Android linker namespace 下按库名找不到。
 */

#include <jni.h>
#include <dlfcn.h>
#include <pthread.h>
#include <android/log.h>

#define TAG "KugouBridge"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

typedef int (*kugou_start_fn)(int port, const char *data_dir);
typedef void (*kugou_stop_fn)(void);
typedef int (*kugou_running_fn)(void);

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static void *g_handle = NULL;
static kugou_start_fn g_start = NULL;
static kugou_stop_fn g_stop = NULL;
static kugou_running_fn g_running = NULL;

/* 调用方需持有 g_lock。 */
static int load_locked(const char *path) {
    if (g_handle != NULL) {
        return 1;
    }
    if (path == NULL || path[0] == '\0') {
        LOGE("load failed: empty library path");
        return 0;
    }
    void *handle = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (handle == NULL) {
        LOGE("dlopen failed: %s", dlerror());
        return 0;
    }
    /* 清掉上一次失败留下的错误信息，避免误读。 */
    dlerror();
    kugou_start_fn start = (kugou_start_fn) dlsym(handle, "start_server");
    kugou_stop_fn stop = (kugou_stop_fn) dlsym(handle, "stop_server");
    kugou_running_fn running = (kugou_running_fn) dlsym(handle, "is_server_running");
    if (start == NULL || stop == NULL || running == NULL) {
        LOGE("dlsym failed: start=%p stop=%p running=%p", (void *) start, (void *) stop, (void *) running);
        dlclose(handle);
        return 0;
    }
    g_handle = handle;
    g_start = start;
    g_stop = stop;
    g_running = running;
    LOGI("library loaded: %s", path);
    return 1;
}

JNIEXPORT jint JNICALL
Java_com_olbyine_music_data_KugouNative_nativeStart(JNIEnv *env, jclass clazz, jstring library_path,
                                                    jint port, jstring data_dir) {
    (void) clazz;
    if (library_path == NULL || data_dir == NULL) {
        LOGE("nativeStart: null argument");
        return 0;
    }
    const char *path = (*env)->GetStringUTFChars(env, library_path, NULL);
    const char *dir = (*env)->GetStringUTFChars(env, data_dir, NULL);
    if (path == NULL || dir == NULL) {
        if (path != NULL) (*env)->ReleaseStringUTFChars(env, library_path, path);
        if (dir != NULL) (*env)->ReleaseStringUTFChars(env, data_dir, dir);
        LOGE("nativeStart: GetStringUTFChars failed");
        return 0;
    }

    int result = 0;
    pthread_mutex_lock(&g_lock);
    if (load_locked(path)) {
        /* start_server 内部会 bind 端口并拉起监听线程后返回；失败返回 0。 */
        result = g_start((int) port, dir);
        if (result <= 0) {
            LOGE("start_server returned %d", result);
        } else {
            LOGI("server listening on port %d", result);
        }
    }
    pthread_mutex_unlock(&g_lock);

    (*env)->ReleaseStringUTFChars(env, library_path, path);
    (*env)->ReleaseStringUTFChars(env, data_dir, dir);
    return (jint) result;
}

JNIEXPORT jboolean JNICALL
Java_com_olbyine_music_data_KugouNative_nativeIsRunning(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    int running = 0;
    pthread_mutex_lock(&g_lock);
    /* 没加载过就按「未运行」处理，不为了查询而 dlopen。 */
    if (g_handle != NULL && g_running != NULL) {
        running = g_running();
    }
    pthread_mutex_unlock(&g_lock);
    return running ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_olbyine_music_data_KugouNative_nativeStop(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    pthread_mutex_lock(&g_lock);
    if (g_handle != NULL && g_stop != NULL) {
        /* Rust 侧会 join 监听线程，可能阻塞：调用方必须在工作线程上调用。 */
        g_stop();
        LOGI("server stopped");
    }
    pthread_mutex_unlock(&g_lock);
}
