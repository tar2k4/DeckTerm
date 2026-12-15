package dev.deckterm

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var list: LinearLayout
    private val status = HashMap<String, String>() // distro id -> progress text while installing
    private val busy = HashSet<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#0b0f14")) }
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(32), dp(16), dp(16))
        }
        scroll.addView(list, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setContentView(scroll)
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(text: String, size: Float, color: String, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(Color.parseColor(color))
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.MONOSPACE
        }

    private fun button(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun render() {
        list.removeAllViews()
        list.addView(label("DeckTerm", 28f, "#58a6ff", true))
        list.addView(label("user@localhost / root — Debian · Ubuntu · Kali", 13f, "#8b949e"))

        if (!Proot.available(this)) {
            list.addView(
                label("\nlibproot.so is not bundled in this build — see README (proot step).", 13f, "#f85149"),
            )
        }

        list.addView(
            button(
                if (Env.compat(this)) "Compatibility mode: ON (slower)" else "Compatibility mode: off (fast)",
            ) {
                Env.setCompat(this, !Env.compat(this))
                render()
            },
        )
        list.addView(
            label("Turn on only if shells crash on start. Applies to newly opened sessions.", 11f, "#8b949e"),
        )

        for (d in Distros.all) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor("#161b22"))
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(16)
            list.addView(card, lp)

            card.addView(label(d.name, 17f, "#c9d1d9", true))
            val installed = Env.installed(this, d.id)
            val st = status[d.id]
            card.addView(
                label(
                    when {
                        st != null -> st
                        installed -> "installed"
                        else -> "not installed"
                    },
                    12f, if (installed) "#3fb950" else "#8b949e",
                ),
            )

            val row = LinearLayout(this).apply { gravity = Gravity.START }
            card.addView(row)
            if (d.id in busy) {
                // installing: no buttons
            } else if (!installed) {
                row.addView(button("Install") { install(d) })
            } else {
                row.addView(button("User") { open(d, false) })
                row.addView(button("Root") { open(d, true) })
                row.addView(button("Delete") { confirmDelete(d) })
            }
        }
    }

    private fun open(d: Distro, root: Boolean) {
        startActivity(
            Intent(this, TerminalActivity::class.java)
                .putExtra("distro", d.id)
                .putExtra("root", root),
        )
    }

    private fun install(d: Distro) {
        busy += d.id
        status[d.id] = "starting…"
        render()
        thread(name = "install-${d.id}") {
            try {
                Installer.install(this, d) { msg ->
                    runOnUiThread { status[d.id] = msg; render() }
                }
                runOnUiThread { status.remove(d.id); busy -= d.id; render() }
            } catch (e: Exception) {
                runOnUiThread {
                    status[d.id] = "failed: ${e.message}"
                    busy -= d.id
                    render()
                }
            }
        }
    }

    private fun confirmDelete(d: Distro) {
        AlertDialog.Builder(this)
            .setTitle("Delete ${d.name}?")
            .setMessage("This removes the whole root filesystem, including /root and /home/user.")
            .setPositiveButton("Delete") { _, _ ->
                Sessions.map.filterKeys { it.startsWith("${d.id}:") }.values.forEach { it.kill() }
                busy += d.id
                status[d.id] = "deleting…"
                render()
                thread {
                    Installer.uninstall(this, d.id)
                    runOnUiThread { status.remove(d.id); busy -= d.id; render() }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
