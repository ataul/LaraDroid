// JNI helpers that start a shell on a real pseudo-terminal.
#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <termios.h>
#include <unistd.h>

static int open_pty(int *slave_out) {
    int master = open("/dev/ptmx", O_RDWR);
    if (master < 0) return -1;
    if (grantpt(master) < 0 || unlockpt(master) < 0) {
        close(master);
        return -1;
    }
    char name[128];
    if (ptsname_r(master, name, sizeof(name)) != 0) {
        close(master);
        return -1;
    }
    int slave = open(name, O_RDWR | O_NOCTTY);
    if (slave < 0) {
        close(master);
        return -1;
    }
    *slave_out = slave;
    return master;
}

static void free_env(char **envp, jsize count) {
    if (envp == NULL) return;
    for (jsize i = 0; i < count; i++) free(envp[i]);
    free(envp);
}

JNIEXPORT jintArray JNICALL
Java_com_laradroid_app_runtime_Pty_nativeOpen(
        JNIEnv *env, jclass clazz, jstring jshell, jstring jcwd,
        jobjectArray jenv, jint cols, jint rows) {
    const char *shell = (*env)->GetStringUTFChars(env, jshell, NULL);
    const char *cwd = (*env)->GetStringUTFChars(env, jcwd, NULL);
    jsize envc = (*env)->GetArrayLength(env, jenv);
    char **envp = calloc((size_t) envc + 1, sizeof(char *));
    if (envp == NULL) {
        (*env)->ReleaseStringUTFChars(env, jshell, shell);
        (*env)->ReleaseStringUTFChars(env, jcwd, cwd);
        return NULL;
    }
    for (jsize i = 0; i < envc; i++) {
        jstring item = (jstring) (*env)->GetObjectArrayElement(env, jenv, i);
        const char *utf = (*env)->GetStringUTFChars(env, item, NULL);
        envp[i] = strdup(utf == NULL ? "" : utf);
        if (utf != NULL) (*env)->ReleaseStringUTFChars(env, item, utf);
        (*env)->DeleteLocalRef(env, item);
    }

    int slave = -1;
    int master = open_pty(&slave);
    if (master < 0) {
        free_env(envp, envc);
        (*env)->ReleaseStringUTFChars(env, jshell, shell);
        (*env)->ReleaseStringUTFChars(env, jcwd, cwd);
        return NULL;
    }

    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_col = (unsigned short) cols;
    ws.ws_row = (unsigned short) rows;
    ioctl(master, TIOCSWINSZ, &ws);

    pid_t pid = fork();
    if (pid == 0) {
        close(master);
        setsid();
        ioctl(slave, TIOCSCTTY, 0);
        dup2(slave, STDIN_FILENO);
        dup2(slave, STDOUT_FILENO);
        dup2(slave, STDERR_FILENO);
        if (slave > STDERR_FILENO) close(slave);
        if (chdir(cwd) != 0) {
            // Keep the inherited folder when chdir fails.
        }
        signal(SIGCHLD, SIG_DFL);
        signal(SIGPIPE, SIG_DFL);
        char *argv[] = {"sh", "-i", NULL};
        execve(shell, argv, envp);
        _exit(127);
    }

    close(slave);
    free_env(envp, envc);
    (*env)->ReleaseStringUTFChars(env, jshell, shell);
    (*env)->ReleaseStringUTFChars(env, jcwd, cwd);

    if (pid < 0) {
        close(master);
        return NULL;
    }

    jint result[2];
    result[0] = master;
    result[1] = (jint) pid;
    jintArray out = (*env)->NewIntArray(env, 2);
    if (out == NULL) {
        close(master);
        kill(pid, SIGHUP);
        return NULL;
    }
    (*env)->SetIntArrayRegion(env, out, 0, 2, result);
    return out;
}

JNIEXPORT void JNICALL
Java_com_laradroid_app_runtime_Pty_nativeResize(
        JNIEnv *env, jclass clazz, jint fd, jint cols, jint rows) {
    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_col = (unsigned short) cols;
    ws.ws_row = (unsigned short) rows;
    ioctl(fd, TIOCSWINSZ, &ws);
}

JNIEXPORT void JNICALL
Java_com_laradroid_app_runtime_Pty_nativeKill(
        JNIEnv *env, jclass clazz, jint pid, jint signal_number) {
    if (pid > 0) kill((pid_t) pid, signal_number);
}
