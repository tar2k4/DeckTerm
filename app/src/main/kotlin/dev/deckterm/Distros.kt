package dev.deckterm

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * [candidates] returns download URLs in order of preference; the installer tries each until one works,
 * so a moved/removed file upstream does not break installation.
 */
data class Distro(
    val id: String,
    val name: String,
    val stripPrefix: String? = null,
    val candidates: () -> List<String>,
)

object Distros {
    private fun fetchText(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 20_000
        c.setRequestProperty("User-Agent", "DeckTerm")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    private const val UBUNTU_INDEX = "https://cdimage.ubuntu.com/ubuntu-base/releases/noble/release/"
    private const val LXC_DEBIAN = "https://images.linuxcontainers.org/images/debian/trixie/arm64/default/"

    val all = listOf(
        Distro("debian", "Debian 13 (trixie)") {
            val l = mutableListOf<String>()
            // newest build listed on the linuxcontainers index
            try {
                val latest = Regex("(\\d{8}_\\d{2}(?::|%3A)\\d{2})/")
                    .findAll(fetchText(LXC_DEBIAN)).map { it.groupValues[1] }.maxOrNull()
                if (latest != null) l += LXC_DEBIAN + latest.replace(":", "%3A") + "/rootfs.tar.xz"
            } catch (_: Exception) {
            }
            l += "https://github.com/debuerreotype/docker-debian-artifacts/raw/dist-arm64v8/trixie/slim/rootfs.tar.xz"
            l += "https://github.com/debuerreotype/docker-debian-artifacts/raw/dist-arm64v8/trixie/rootfs.tar.xz"
            l
        },
        Distro("ubuntu", "Ubuntu 24.04 (noble)") {
            val l = mutableListOf<String>()
            try {
                // point releases replace each other: pick the newest arm64 base tarball
                val best = Regex("ubuntu-base-(\\d+)\\.(\\d+)\\.?(\\d*)-base-arm64\\.tar\\.gz")
                    .findAll(fetchText(UBUNTU_INDEX))
                    .maxByOrNull {
                        it.groupValues[1].toInt() * 1_000_000 + it.groupValues[2].toInt() * 1_000 +
                            (it.groupValues[3].toIntOrNull() ?: 0)
                    }
                if (best != null) l += UBUNTU_INDEX + best.value
            } catch (_: Exception) {
            }
            l += UBUNTU_INDEX + "ubuntu-base-24.04.5-base-arm64.tar.gz"
            l
        },
        Distro("kali", "Kali Linux (minimal)", stripPrefix = "kali-arm64") {
            listOf("https://kali.download/nethunter-images/current/rootfs/kali-nethunter-rootfs-minimal-arm64.tar.xz")
        },
    )

    fun byId(id: String) = all.first { it.id == id }
}

object Env {
    fun base(ctx: Context) = File(ctx.filesDir, "distros")
    fun rootfs(ctx: Context, id: String) = File(base(ctx), "$id/rootfs")
    fun marker(ctx: Context, id: String) = File(base(ctx), "$id/.installed")
    fun installed(ctx: Context, id: String) = marker(ctx, id).exists()
    fun tmp(ctx: Context) = File(ctx.filesDir, "tmp").apply { mkdirs() }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("deckterm", Context.MODE_PRIVATE)
    /** Compatibility mode: disables proot's seccomp fast path (slower, but works on odd kernels). */
    fun compat(ctx: Context) = prefs(ctx).getBoolean("compat", false)
    fun setCompat(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("compat", v).apply()
}
