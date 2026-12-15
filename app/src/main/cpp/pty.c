// Minimal PTY helper for DeckTerm: open /dev/ptmx, fork, exec a program on the slave side.
#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

static char **to_c_array(JNIEnv *env, jobjectArray arr) {
    jsize n = (*env)->GetArrayLength(env, arr);
    char **out = calloc((size_t)n + 1, sizeof(char *));
    if (!out) return NULL;
    for (jsize i = 0; i < n; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, arr, i);
        const char *u = (*env)->GetStringUTFChars(env, s, NULL);
        out[i] = strdup(u ? u : "");
        if (u) (*env)->ReleaseStringUTFChars(env, s, u);
        (*env)->DeleteLocalRef(env, s);
    }
    return out;
}

static void free_c_array(char **v) {
    if (!v) return;
    for (char **p = v; *p; p++) free(*p);
    free(v);
}

JNIEXPORT jint JNICALL
Java_dev_deckterm_Pty_nativeOpen(JNIEnv *env, jclass cls, jstring jcmd, jobjectArray jargs,
                                 jobjectArray jenv, jstring jcwd, jint rows, jint cols,
                                 jintArray jpid) {
    (void)cls;
    int ptm = open("/dev/ptmx", O_RDWR | O_CLOEXEC);
    if (ptm < 0) return -1;

    char slave[64];
    if (grantpt(ptm) != 0 || unlockpt(ptm) != 0 || ptsname_r(ptm, slave, sizeof(slave)) != 0) {
        close(ptm);
        return -1;
    }

    struct termios t;
    if (tcgetattr(ptm, &t) == 0) {
        t.c_iflag |= IUTF8;
        t.c_iflag &= ~(IXON | IXOFF);
        tcsetattr(ptm, TCSANOW, &t);
    }
    struct winsize ws = {(unsigned short)rows, (unsigned short)cols, 0, 0};
    ioctl(ptm, TIOCSWINSZ, &ws);

    // Prepare everything before fork(): only async-signal-safe calls are allowed afterwards.
    const char *c = (*env)->GetStringUTFChars(env, jcmd, NULL);
    char *cmd = strdup(c ? c : "");
    if (c) (*env)->ReleaseStringUTFChars(env, jcmd, c);
    const char *w = (*env)->GetStringUTFChars(env, jcwd, NULL);
    char *cwd = strdup(w ? w : "/");
    if (w) (*env)->ReleaseStringUTFChars(env, jcwd, w);
    char **argv = to_c_array(env, jargs);
    char **envp = to_c_array(env, jenv);

    pid_t pid = fork();
    if (pid < 0) {
        close(ptm);
        free(cmd); free(cwd); free_c_array(argv); free_c_array(envp);
        return -1;
    }

    if (pid == 0) {
        sigset_t none;
        sigemptyset(&none);
        sigprocmask(SIG_SETMASK, &none, NULL);
        signal(SIGHUP, SIG_DFL);
        signal(SIGINT, SIG_DFL);
        signal(SIGQUIT, SIG_DFL);
        signal(SIGPIPE, SIG_DFL);
        signal(SIGCHLD, SIG_DFL);

        setsid();
        int pts = open(slave, O_RDWR);
        if (pts < 0) _exit(1);
        ioctl(pts, TIOCSCTTY, 0);
        dup2(pts, 0);
        dup2(pts, 1);
        dup2(pts, 2);
        for (int fd = 3; fd < 1024; fd++) close(fd);
        if (chdir(cwd) != 0) chdir("/");
        execve(cmd, argv, envp);
        _exit(127);
    }

    jint p = (jint)pid;
    (*env)->SetIntArrayRegion(env, jpid, 0, 1, &p);
    free(cmd); free(cwd); free_c_array(argv); free_c_array(envp);
    return ptm;
}

JNIEXPORT void JNICALL
Java_dev_deckterm_Pty_nativeResize(JNIEnv *env, jclass cls, jint fd, jint rows, jint cols) {
    (void)env; (void)cls;
    struct winsize ws = {(unsigned short)rows, (unsigned short)cols, 0, 0};
    ioctl(fd, TIOCSWINSZ, &ws);
}

JNIEXPORT jint JNICALL
Java_dev_deckterm_Pty_nativeWait(JNIEnv *env, jclass cls, jint pid) {
    (void)env; (void)cls;
    int status = 0;
    while (waitpid((pid_t)pid, &status, 0) < 0) {
        if (errno != EINTR) return -1;
    }
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return -1;
}

JNIEXPORT void JNICALL
Java_dev_deckterm_Pty_nativeKill(JNIEnv *env, jclass cls, jint pid, jint sig) {
    (void)env; (void)cls;
    if (pid > 0) kill((pid_t)pid, sig);
}
