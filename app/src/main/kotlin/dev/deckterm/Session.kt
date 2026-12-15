package dev.deckterm

import android.content.Context
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** One running shell. Survives Activity recreation; output is buffered while no UI is attached. */
class Session(private val ctx: Context, val distroId: String, val root: Boolean) {

    @Volatile var exited = false
    @Volatile var onExit: ((Int) -> Unit)? = null

    private var pfd: ParcelFileDescriptor? = null
    private var out: FileOutputStream? = null
    private var fd = -1
    private var pid = -1

    private val lock = Any()
    private val backlog = ByteArrayOutputStream()
    private var listener: ((ByteArray) -> Unit)? = null

    fun start(rows: Int, cols: Int) {
        if (!Proot.available(ctx)) throw IOException("libproot.so missing from the APK (see README)")
        val argv = Proot.shell(ctx, distroId, root)
        val pidOut = IntArray(1)
        val mfd = Pty.nativeOpen(argv[0], argv.toTypedArray(), Proot.hostEnv(ctx), "/", rows, cols, pidOut)
        if (mfd < 0) throw IOException("could not open a pty")
        fd = mfd
        pid = pidOut[0]
        val p = ParcelFileDescriptor.adoptFd(mfd)
        pfd = p
        val input = FileInputStream(p.fileDescriptor)
        out = FileOutputStream(p.fileDescriptor)

        thread(name = "pty-reader-$distroId", isDaemon = true) {
            val buf = ByteArray(16 * 1024)
            try {
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    deliver(buf.copyOf(n))
                }
            } catch (_: IOException) {
                // EIO on the master means the child closed the slave
            }
            val code = Pty.nativeWait(pid)
            exited = true
            try { p.close() } catch (_: IOException) {}
            onExit?.invoke(code)
        }
    }

    private fun deliver(data: ByteArray) {
        synchronized(lock) {
            val l = listener
            if (l != null) {
                l(data)
            } else {
                backlog.write(data)
                if (backlog.size() > 256 * 1024) {
                    val keep = backlog.toByteArray().takeLast(128 * 1024).toByteArray()
                    backlog.reset()
                    backlog.write(keep)
                }
            }
        }
    }

    fun attach(l: (ByteArray) -> Unit) {
        synchronized(lock) {
            if (backlog.size() > 0) {
                l(backlog.toByteArray())
                backlog.reset()
            }
            listener = l
        }
    }

    fun detach() {
        synchronized(lock) { listener = null }
    }

    fun write(data: ByteArray) {
        if (exited) return
        try {
            synchronized(this) {
                out?.write(data)
                out?.flush()
            }
        } catch (_: IOException) {
        }
    }

    fun resize(rows: Int, cols: Int) {
        if (!exited && fd >= 0) Pty.nativeResize(fd, rows, cols)
    }

    fun kill() {
        if (!exited) Pty.nativeKill(pid, 9)
    }
}

object Sessions {
    val map = ConcurrentHashMap<String, Session>()
    fun key(distroId: String, root: Boolean) = "$distroId:${if (root) "root" else "user"}"

    fun add(ctx: Context, key: String, s: Session) {
        map[key] = s
        KeepAliveService.refresh(ctx)
    }

    fun remove(ctx: Context, key: String) {
        map.remove(key)
        KeepAliveService.refresh(ctx)
    }
}
