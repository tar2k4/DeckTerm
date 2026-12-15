package dev.deckterm

/** Thin JNI wrapper around pty.c */
object Pty {
    init {
        System.loadLibrary("deckpty")
    }

    /** Returns the master fd (or -1). pidOut[0] receives the child pid. */
    @JvmStatic
    external fun nativeOpen(
        cmd: String, args: Array<String>, env: Array<String>, cwd: String,
        rows: Int, cols: Int, pidOut: IntArray,
    ): Int

    @JvmStatic external fun nativeResize(fd: Int, rows: Int, cols: Int)
    @JvmStatic external fun nativeWait(pid: Int): Int
    @JvmStatic external fun nativeKill(pid: Int, sig: Int)
}
