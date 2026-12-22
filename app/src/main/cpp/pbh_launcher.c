#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define LOG_TAG "PBH-Launcher"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

typedef int (*JLI_Launch_func)(
    int argc, char **argv,
    int jargc, const char **jargv,
    int appclassc, const char **appclassv,
    const char *fullversion,
    const char *dotversion,
    const char *pname,
    const char *lname,
    jboolean javaargs,
    jboolean cpwildcard,
    jboolean javaw,
    jint ergo
);

typedef struct {
    int read_fd;
    char *log_path;
} log_pump_ctx_t;

static void *log_pump_thread(void *arg) {
    log_pump_ctx_t *ctx = (log_pump_ctx_t *)arg;
    FILE *fp = fopen(ctx->log_path, "a");
    char buf[4096];
    ssize_t n;
    while ((n = read(ctx->read_fd, buf, sizeof(buf) - 1)) > 0) {
        buf[n] = '\0';
        if (fp != NULL) {
            fwrite(buf, 1, (size_t)n, fp);
            fflush(fp);
        }
        __android_log_write(ANDROID_LOG_INFO, "PBH-Core", buf);
    }
    if (fp != NULL) {
        fclose(fp);
    }
    close(ctx->read_fd);
    free(ctx->log_path);
    free(ctx);
    return NULL;
}

static void redirect_stdio_to_log(const char *log_path) {
    int pipefd[2];
    if (pipe(pipefd) != 0) {
        LOGE("Failed to create stdio pipe: %s", strerror(errno));
        return;
    }

    dup2(pipefd[1], STDOUT_FILENO);
    dup2(pipefd[1], STDERR_FILENO);
    close(pipefd[1]);

    setvbuf(stdout, NULL, _IOLBF, 0);
    setvbuf(stderr, NULL, _IONBF, 0);

    log_pump_ctx_t *ctx = (log_pump_ctx_t *)malloc(sizeof(log_pump_ctx_t));
    if (ctx == NULL) {
        close(pipefd[0]);
        return;
    }
    ctx->read_fd = pipefd[0];
    ctx->log_path = strdup(log_path);

    pthread_t tid;
    if (pthread_create(&tid, NULL, log_pump_thread, ctx) == 0) {
        pthread_detach(tid);
    } else {
        close(pipefd[0]);
        free(ctx->log_path);
        free(ctx);
    }
}

static void preload_jre_library(const char *jre_dir, const char *rel_path) {
    char path[PATH_MAX];
    snprintf(path, sizeof(path), "%s/%s", jre_dir, rel_path);
    if (access(path, R_OK) != 0) {
        return;
    }
    void *handle = dlopen(path, RTLD_LAZY | RTLD_GLOBAL);
    if (handle == NULL) {
        LOGE("Optional preload failed for %s: %s", rel_path, dlerror());
    }
}

JNIEXPORT jint JNICALL
Java_com_pbhbtn_peerbanhelper_android_core_JvmNativeLauncher_launchJvm(
    JNIEnv *env,
    jobject thiz,
    jstring jreDirJ,
    jstring workDirJ,
    jstring logFileJ,
    jobjectArray argsJ
) {
    (void)thiz;

    const char *jre_dir_raw = (*env)->GetStringUTFChars(env, jreDirJ, NULL);
    const char *work_dir = (*env)->GetStringUTFChars(env, workDirJ, NULL);
    const char *log_file = (*env)->GetStringUTFChars(env, logFileJ, NULL);

    if (jre_dir_raw == NULL || work_dir == NULL || log_file == NULL) {
        LOGE("Invalid null arguments to launchJvm");
        return -1;
    }

    redirect_stdio_to_log(log_file);

    // Canonicalize jre_dir so argv[0] and LD_LIBRARY_PATH match libjli's exact CreateExecutionEnvironment check
    char resolved_jre[PATH_MAX];
    const char *jre_dir = realpath(jre_dir_raw, resolved_jre) != NULL ? resolved_jre : jre_dir_raw;

    setenv("JAVA_HOME", jre_dir, 1);
    setenv("HOME", work_dir, 1);
    char tmp_dir[PATH_MAX];
    snprintf(tmp_dir, sizeof(tmp_dir), "%s/tmp", work_dir);
    setenv("TMPDIR", tmp_dir, 1);

    // CRITICAL: OpenJDK libjli CreateExecutionEnvironment() checks whether LD_LIBRARY_PATH starts
    // with "<jre>/lib/server:<jre>/lib" (followed by ':' or '\0'). If it doesn't match this exact
    // prefix order, libjli calls execve(argv[0]) which Android 10+ SELinux W^X blocks with EACCES.
    char ld_path[4096];
    const char *existing_ld = getenv("LD_LIBRARY_PATH");
    if (existing_ld != NULL && strlen(existing_ld) > 0) {
        snprintf(ld_path, sizeof(ld_path), "%s/lib/server:%s/lib:%s", jre_dir, jre_dir, existing_ld);
    } else {
        snprintf(ld_path, sizeof(ld_path), "%s/lib/server:%s/lib", jre_dir, jre_dir);
    }
    setenv("LD_LIBRARY_PATH", ld_path, 1);

    if (chdir(work_dir) != 0) {
        LOGE("chdir(%s) failed: %s", work_dir, strerror(errno));
    }

    // Preload core OpenJDK shared libraries into global namespace so Android linker resolves JNI deps
    const char *preload_list[] = {
        "lib/libtinyiconv.so",
        "lib/server/libjvm.so",
        "lib/libjimage.so",
        "lib/libverify.so",
        "lib/libjava.so",
        "lib/libzip.so",
        "lib/libnet.so",
        "lib/libnio.so",
        "lib/libmanagement.so",
        "lib/libmanagement_ext.so",
        "lib/libinstrument.so",
        "lib/libawt.so",
        "lib/libawt_headless.so",
        NULL
    };
    for (int i = 0; preload_list[i] != NULL; i++) {
        preload_jre_library(jre_dir, preload_list[i]);
    }

    char jli_path[PATH_MAX];
    snprintf(jli_path, sizeof(jli_path), "%s/lib/libjli.so", jre_dir);
    void *jli_handle = dlopen(jli_path, RTLD_LAZY | RTLD_GLOBAL);
    if (jli_handle == NULL) {
        LOGE("dlopen(%s) failed: %s", jli_path, dlerror());
        (*env)->ReleaseStringUTFChars(env, jreDirJ, jre_dir_raw);
        (*env)->ReleaseStringUTFChars(env, workDirJ, work_dir);
        (*env)->ReleaseStringUTFChars(env, logFileJ, log_file);
        return -2;
    }

    JLI_Launch_func jli_launch = (JLI_Launch_func)dlsym(jli_handle, "JLI_Launch");
    if (jli_launch == NULL) {
        LOGE("dlsym(JLI_Launch) failed: %s", dlerror());
        (*env)->ReleaseStringUTFChars(env, jreDirJ, jre_dir_raw);
        (*env)->ReleaseStringUTFChars(env, workDirJ, work_dir);
        (*env)->ReleaseStringUTFChars(env, logFileJ, log_file);
        return -3;
    }

    jsize arg_count = (*env)->GetArrayLength(env, argsJ);
    int argc = (int)arg_count + 1;
    char **argv = (char **)calloc((size_t)(argc + 1), sizeof(char *));
    if (argv == NULL) {
        return -4;
    }

    // argv[0] must point to <jre>/bin/java so libjli resolves JRE root accurately
    char java_bin[PATH_MAX];
    snprintf(java_bin, sizeof(java_bin), "%s/bin/java", jre_dir);
    argv[0] = strdup(java_bin);

    for (jsize i = 0; i < arg_count; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, argsJ, i);
        const char *utf = (*env)->GetStringUTFChars(env, s, NULL);
        argv[i + 1] = strdup(utf != NULL ? utf : "");
        if (utf != NULL) {
            (*env)->ReleaseStringUTFChars(env, s, utf);
        }
        (*env)->DeleteLocalRef(env, s);
    }

    LOGI("Invoking JLI_Launch with %d args (JRE=%s, LD_LIBRARY_PATH=%s)", argc, jre_dir, ld_path);

    int rc = jli_launch(
        argc, argv,
        0, NULL,
        0, NULL,
        "25.0.0",
        "25",
        "java",
        "openjdk",
        JNI_FALSE,
        JNI_FALSE,
        JNI_FALSE,
        0
    );

    LOGI("JLI_Launch exited with code %d", rc);

    for (int i = 0; i < argc; i++) {
        free(argv[i]);
    }
    free(argv);

    (*env)->ReleaseStringUTFChars(env, jreDirJ, jre_dir_raw);
    (*env)->ReleaseStringUTFChars(env, workDirJ, work_dir);
    (*env)->ReleaseStringUTFChars(env, logFileJ, log_file);
    return (jint)rc;
}
