package dev.deckterm

import android.content.Context
import java.io.File

/** Builds proot command lines. libproot.so is shipped in jniLibs so Android lets us exec it. */
object Proot {
    private const val PATH =
        "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/usr/games"

    const val USER_NAME = "user"
    const val USER_UID = 1000

    // Normal user = fake-root proot + `su -l user`. proot emulates setuid, so `sudo` works too.
    // If su fails we say so and fall back to a shell instead of leaving a dead terminal.
    private const val USER_SCRIPT =
        "su -l $USER_NAME -s /bin/bash -c 'exec /bin/bash --rcfile /etc/deckterm.bashrc -i' || " +
            "{ echo '[deckterm] su failed - using a root shell, report this'; " +
            "exec /bin/bash --rcfile /etc/deckterm.bashrc -i; }"

    fun binary(ctx: Context) = File(ctx.applicationInfo.nativeLibraryDir, "libproot.so")
    fun available(ctx: Context) = binary(ctx).exists()

    /** Environment of the proot process itself (not of the guest). */
    fun hostEnv(ctx: Context): Array<String> {
        val e = mutableListOf(
            "PROOT_TMP_DIR=${Env.tmp(ctx).path}",
            "TMPDIR=${Env.tmp(ctx).path}",
            "PATH=/system/bin:/system/xbin",
        )
        if (Env.compat(ctx)) e += "PROOT_NO_SECCOMP=1"
        return e.toTypedArray()
    }

    private fun base(ctx: Context, id: String, home: String): MutableList<String> = mutableListOf(
        binary(ctx).path,
        "--kill-on-exit",
        "--link2symlink",
        "-0",
        "-k", "6.2.0",
        "-r", Env.rootfs(ctx, id).path,
        "-b", "/dev",
        "-b", "/proc",
        "-b", "/sys",
        "-b", "/proc/self/fd:/dev/fd",
        "-w", home,
    )

    private val common = listOf(
        "/usr/bin/env", "-i",
        "TERM=xterm-256color", "COLORTERM=truecolor", "LANG=C.UTF-8",
        "HOSTNAME=localhost", "PATH=$PATH",
    )

    /** Interactive shell as root or as the normal user; prompt shows "<user>@localhost". */
    fun shell(ctx: Context, id: String, root: Boolean): List<String> =
        if (root) {
            base(ctx, id, "/root") + common + listOf(
                "HOME=/root", "USER=root", "LOGNAME=root", "SHELL=/bin/bash",
                "/bin/bash", "--rcfile", "/etc/deckterm.bashrc", "-i",
            )
        } else {
            base(ctx, id, "/") + common + listOf("/bin/sh", "-c", USER_SCRIPT)
        }

    /** One-off command as fake root (used by the installer). */
    fun rootCommand(ctx: Context, id: String, vararg cmd: String): List<String> =
        base(ctx, id, "/") + listOf("/usr/bin/env", "-i", "PATH=$PATH") + cmd
}
