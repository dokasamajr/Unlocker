#include <jni.h>
#include <android/log.h>
#include <arpa/inet.h>
#include <getopt.h>
#include <pthread.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

#include "params.h"
#include "proxy.h"
#include "packets.h"
#include "error.h"

extern struct params params;
extern struct packet fake_tls;
extern struct packet fake_http;
extern struct packet fake_udp;

int parse_args(int argc, char **argv);
int init(void);
void clear_params(char *line, char **argv);
int start_event_loop(int srvfd);

static struct params saved_default_params;
static struct packet saved_fake_tls;
static struct packet saved_fake_http;
static struct packet saved_fake_udp;

static pthread_mutex_t state_mutex = PTHREAD_MUTEX_INITIALIZER;
static char **active_argv = NULL;
static int active_argc = 0;

static void free_active_argv(void) {
    if (active_argv != NULL) {
        for (int i = 0; i < active_argc; i++) {
            free(active_argv[i]);
        }
        free(active_argv);
        active_argv = NULL;
        active_argc = 0;
    }
}

static void reset_byedpi_state(void) {
    clear_params(NULL, NULL);
    free_active_argv();
    params = saved_default_params;
    fake_tls = saved_fake_tls;
    fake_http = saved_fake_http;
    fake_udp = saved_fake_udp;
    optind = 1;
#if defined(__BIONIC__) || defined(__APPLE__)
    optreset = 1;
#endif
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)vm;
    (void)reserved;
    saved_default_params = params;
    saved_fake_tls = fake_tls;
    saved_fake_http = fake_http;
    saved_fake_udp = fake_udp;
#ifdef SIGPIPE
    signal(SIGPIPE, SIG_IGN);
#endif
    return JNI_VERSION_1_6;
}

JNIEXPORT jint JNICALL
Java_com_unlocker_app_nativebridge_ByeDpiBridge_nativeCreateSocket(
        JNIEnv *env,
        jobject thiz,
        jobjectArray args,
        jint port) {
    (void)thiz;
    pthread_mutex_lock(&state_mutex);

    reset_byedpi_state();

    int count = (*env)->GetArrayLength(env, args);
    active_argc = count;
    active_argv = (char **)calloc((size_t)(count + 1), sizeof(char *));
    if (!active_argv) {
        active_argc = 0;
        pthread_mutex_unlock(&state_mutex);
        return -1;
    }

    for (int i = 0; i < count; i++) {
        jstring jarg = (jstring)(*env)->GetObjectArrayElement(env, args, i);
        const char *utf = (*env)->GetStringUTFChars(env, jarg, NULL);
        active_argv[i] = utf ? strdup(utf) : strdup("");
        if (utf) {
            (*env)->ReleaseStringUTFChars(env, jarg, utf);
        }
        (*env)->DeleteLocalRef(env, jarg);
    }

    int parse_rc = parse_args(active_argc, active_argv);
    if (parse_rc != 0) {
        __android_log_print(ANDROID_LOG_ERROR, "UnlockerByeDPI",
                            "parse_args failed with status=%d", parse_rc);
        reset_byedpi_state();
        pthread_mutex_unlock(&state_mutex);
        return -1;
    }

    if (port < 1024 || port > 65535 ||
            params.laddr.sa.sa_family != AF_INET ||
            params.laddr.in.sin_addr.s_addr != htonl(INADDR_LOOPBACK) ||
            params.laddr.in.sin_port != htons((uint16_t)port)) {
        __android_log_print(ANDROID_LOG_ERROR, "UnlockerByeDPI",
                            "Listener must use IPv4 loopback and the configured port");
        reset_byedpi_state();
        pthread_mutex_unlock(&state_mutex);
        return -2;
    }

    if (init() < 0) {
        __android_log_print(ANDROID_LOG_ERROR, "UnlockerByeDPI", "init() failed");
        reset_byedpi_state();
        pthread_mutex_unlock(&state_mutex);
        return -1;
    }

    int fd = listen_socket(&params.laddr);
    if (fd < 0) {
        __android_log_print(ANDROID_LOG_ERROR, "UnlockerByeDPI", "listen_socket() failed");
        reset_byedpi_state();
        pthread_mutex_unlock(&state_mutex);
        return -1;
    }

    __android_log_print(ANDROID_LOG_INFO, "UnlockerByeDPI",
                        "Listening SOCKS5 on port %d (fd=%d)",
                        ntohs(params.laddr.in.sin_port), fd);
    pthread_mutex_unlock(&state_mutex);
    return fd;
}

JNIEXPORT jint JNICALL
Java_com_unlocker_app_nativebridge_ByeDpiBridge_nativeStartLoop(
        JNIEnv *env,
        jobject thiz,
        jint serverFd) {
    (void)env;
    (void)thiz;
    __android_log_print(ANDROID_LOG_INFO, "UnlockerByeDPI",
                        "Starting event loop (fd=%d)", serverFd);
    int rc = start_event_loop((int)serverFd);

    pthread_mutex_lock(&state_mutex);
    reset_byedpi_state();
    pthread_mutex_unlock(&state_mutex);

    __android_log_print(ANDROID_LOG_INFO, "UnlockerByeDPI",
                        "Event loop exited (rc=%d)", rc);
    return rc;
}

JNIEXPORT jint JNICALL
Java_com_unlocker_app_nativebridge_ByeDpiBridge_nativeStopLoop(
        JNIEnv *env,
        jobject thiz,
        jint serverFd) {
    (void)env;
    (void)thiz;
    if (serverFd < 0) {
        return 0;
    }
    /* Never call close(serverFd) here while start_event_loop holds epoll_wait; shutdown wakes it cleanly. */
    return shutdown((int)serverFd, SHUT_RDWR);
}
