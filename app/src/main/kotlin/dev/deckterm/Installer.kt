package dev.deckterm

import android.content.Context
import android.system.ErrnoException
import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

object Installer {

    private const val MIN_FREE = 1_500_000_000L

    fun install(ctx: Context, d: Distro, progress: (String) -> Unit) {
        val free = ctx.filesDir.usableSpace
        if (free < MIN_FREE) throw IOException("need about 1.5 GB free, only ${free / 1_048_576} MB available")

        val root = Env.rootfs(ctx, d.id)
        val tarball = File(ctx.cacheDir, "${d.id}.rootfs.tar")

        progress("looking for download…")
        val urls = d.candidates()
        if (urls.isEmpty()) throw IOException("no download URL for ${d.name}")

        var lastError: Exception? = null
        var ok = false
        for (u in urls) {
            try {
                download(u, tarball, progress)
                ok = true
                break
            } catch (e: Exception) {
                lastError = e
                tarball.delete()
            }
        }
        if (!ok) throw IOException("download failed: ${lastError?.message}")

        progress("extracting…")
        root.deleteRecursively()
        root.mkdirs()
        try {
            extract(tarball, root, d.stripPrefix, progress)
            if (!File(root, "usr/bin").isDirectory) throw IOException("rootfs looks empty or corrupt")
        } catch (e: Exception) {
            root.deleteRecursively()
            throw e
        } finally {
            tarball.delete()
        }

        progress("configuring…")
        postSetup(ctx, d.id, root)
        Env.marker(ctx, d.id).writeText("ok")
        progress("done")
    }

    fun uninstall(ctx: Context, id: String) {
        File(Env.base(ctx), id).deleteRecursively()
    }

    // ---------------------------------------------------------------- download

    private fun download(url: String, dest: File, progress: (String) -> Unit) {
        var u = URL(url)
        var conn: HttpURLConnection
        var hops = 0
        while (true) {
            conn = u.openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "DeckTerm")
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location") ?: throw IOException("redirect without Location")
                u = URL(u, loc)
                conn.disconnect()
                if (++hops > 8) throw IOException("too many redirects")
                continue
            }
            if (code != 200) throw IOException("HTTP $code for $u")
            break
        }
        val total = conn.contentLengthLong
        var done = 0L
        var last = 0L
        val part = File(dest.path + ".part")
        conn.inputStream.use { input ->
            FileOutputStream(part).use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    val now = System.nanoTime()
                    if (now - last > TimeUnit.MILLISECONDS.toNanos(300)) {
                        last = now
                        val mb = done / 1_048_576
                        progress(if (total > 0) "downloading… $mb / ${total / 1_048_576} MB" else "downloading… $mb MB")
                    }
                }
            }
        }
        conn.disconnect()
        if (total > 0 && done != total) {
            part.delete()
            throw IOException("incomplete download ($done of $total bytes)")
        }
        if (!part.renameTo(dest)) throw IOException("cannot move downloaded file")
    }

    // ----------------------------------------------------------------- extract

    private fun openCompressed(f: File): InputStream {
        val bin = BufferedInputStream(FileInputStream(f), 1 shl 16)
        bin.mark(8)
        val head = ByteArray(6)
        val n = bin.read(head)
        bin.reset()
        return when {
            n >= 2 && head[0] == 0x1F.toByte() && head[1] == 0x8B.toByte() -> GzipCompressorInputStream(bin)
            n >= 6 && head[0] == 0xFD.toByte() && head[1] == '7'.code.toByte() -> XZCompressorInputStream(bin)
            else -> bin // plain tar
        }
    }

    private fun extract(file: File, root: File, strip: String?, progress: (String) -> Unit) {
        fun norm(raw: String): String? {
            var n = raw.removePrefix("./").trimEnd('/')
            if (strip != null) {
                if (n == strip) return null
                n = n.removePrefix("$strip/")
            }
            if (n.isEmpty() || n == "." || n.split('/').any { it == ".." }) return null
            return n
        }

        var count = 0
        TarArchiveInputStream(openCompressed(file)).use { tar ->
            while (true) {
                val e = tar.nextEntry ?: break
                val name = norm(e.name) ?: continue
                val out = File(root, name)
                val mode = e.mode and 0xFFF
                try {
                    when {
                        e.isDirectory -> {
                            out.mkdirs()
                            Os.chmod(out.path, mode or 0x1C0) // u+rwx
                        }
                        e.isSymbolicLink -> {
                            out.parentFile?.mkdirs()
                            try { Os.remove(out.path) } catch (_: ErrnoException) {}
                            Os.symlink(e.linkName, out.path)
                        }
                        e.isLink -> {
                            val target = norm(e.linkName)?.let { File(root, it) }
                            if (target != null && target.isFile) {
                                out.parentFile?.mkdirs()
                                target.copyTo(out, overwrite = true)
                                Os.chmod(out.path, mode or 0x180) // u+rw
                            }
                        }
                        e.isFile -> {
                            out.parentFile?.mkdirs()
                            if (out.exists()) out.delete()
                            FileOutputStream(out).use { tar.copyTo(it) }
                            Os.chmod(out.path, mode or 0x180) // u+rw
                        }
                        else -> { /* devices, fifos: skipped, /dev is bind-mounted */ }
                    }
                } catch (ex: Exception) {
                    // a few odd entries must not kill the whole install
                }
                if (++count % 500 == 0) progress("extracting… $count files")
            }
        }
    }

    // -------------------------------------------------------------- post setup

    private fun postSetup(ctx: Context, id: String, root: File) {
        fun write(rel: String, text: String, mode: Int = 420 /* 0644 */) {
            val f = File(root, rel)
            f.parentFile?.mkdirs()
            try { Os.remove(f.path) } catch (_: ErrnoException) {} // may be a dangling symlink
            f.writeText(text)
            Os.chmod(f.path, mode)
        }

        write("etc/hostname", "localhost\n")
        write("etc/hosts", "127.0.0.1 localhost\n::1 localhost ip6-localhost ip6-loopback\n")
        write("etc/resolv.conf", "nameserver 1.1.1.1\nnameserver 8.8.8.8\n")

        // normal user (uid/gid 1000)
        val passwd = File(root, "etc/passwd")
        if (passwd.exists() && passwd.readLines().none { it.startsWith("${Proot.USER_NAME}:") }) {
            passwd.appendText("${Proot.USER_NAME}:x:${Proot.USER_UID}:${Proot.USER_UID}:${Proot.USER_NAME}:/home/${Proot.USER_NAME}:/bin/bash\n")
        }
        val group = File(root, "etc/group")
        if (group.exists() && group.readLines().none { it.startsWith("${Proot.USER_NAME}:") }) {
            group.appendText("${Proot.USER_NAME}:x:${Proot.USER_UID}:\n")
        }
        // shadow entry with no password so `su` as (fake) root never asks for one
        val shadow = File(root, "etc/shadow")
        if (shadow.exists() && shadow.readLines().none { it.startsWith("${Proot.USER_NAME}:") }) {
            try {
                Os.chmod(shadow.path, 420)
                shadow.appendText("${Proot.USER_NAME}:*:19000:0:99999:7:::\n")
                Os.chmod(shadow.path, 416) // 0640
            } catch (_: Exception) {}
        }
        File(root, "home/${Proot.USER_NAME}").mkdirs()
        File(root, "root").mkdirs()
        File(root, "tmp").mkdirs()
        Os.chmod(File(root, "tmp").path, 511 or 512) // 1777

        // apt drops to the _apt user, which fails under proot ("setgroups 65534 failed")
        write("etc/apt/apt.conf.d/01-deckterm", "APT::Sandbox::User \"root\";\nAcquire::Retries \"3\";\n")
        // much faster package installs: skip fsync on every file
        write("etc/dpkg/dpkg.cfg.d/01-deckterm", "force-unsafe-io\n")
        // passwordless sudo for the normal user (active once `apt install sudo` is run as root)
        write("etc/sudoers.d/90-deckterm", "${Proot.USER_NAME} ALL=(ALL) NOPASSWD:ALL\n", 288 /* 0440 */)

        // prompt: user@localhost / root@localhost
        write(
            "etc/deckterm.bashrc",
            """
            export LANG=C.UTF-8 COLORTERM=truecolor
            export TERM="${'$'}{TERM:-xterm-256color}"
            [ -f /etc/profile ] && . /etc/profile
            [ -f "${'$'}HOME/.bashrc" ] && . "${'$'}HOME/.bashrc"
            if [ "${'$'}(id -u)" = 0 ]; then
              PS1='\[\e[1;31m\]\u@localhost\[\e[0m\]:\[\e[1;34m\]\w\[\e[0m\]# '
            else
              PS1='\[\e[1;32m\]\u@localhost\[\e[0m\]:\[\e[1;34m\]\w\[\e[0m\]${'$'} '
            fi
            alias ls='ls --color=auto'
            alias grep='grep --color=auto'
            """.trimIndent() + "\n",
        )

        // give the normal user its home (needs fake-root chown via proot)
        if (Proot.available(ctx)) {
            try {
                val pb = ProcessBuilder(
                    Proot.rootCommand(ctx, id, "chown", "-R", "${Proot.USER_UID}:${Proot.USER_UID}", "/home/${Proot.USER_NAME}"),
                )
                pb.environment().clear()
                Proot.hostEnv(ctx).forEach { kv -> kv.split("=", limit = 2).let { pb.environment()[it[0]] = it[1] } }
                pb.redirectErrorStream(true)
                val p = pb.start()
                p.inputStream.readBytes()
                p.waitFor(60, TimeUnit.SECONDS)
            } catch (_: Exception) {
            }
        }
    }
}
