package com.example.picoterm

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.*
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import kotlin.concurrent.thread

class MainActivity : Activity() {
    @Volatile private var socket: Socket? = null
    private val sender = Executors.newSingleThreadExecutor()
    private lateinit var output: Vt100View
    private lateinit var scroll: ScrollView
    private lateinit var connect: Button

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val prefs = getPreferences(MODE_PRIVATE)
        val host = EditText(this).apply {
            hint = "Pico IP address"
            setSingleLine()
            setText(prefs.getString("host", ""))
        }
        connect = Button(this).apply { text = "Connect" }
        output = Vt100View(this) { transmit(it) }
        scroll = ScrollView(this).apply { addView(output) }
        val input = EditText(this).apply {
            hint = "Command"
            setSingleLine()
        }
        val send = Button(this).apply { text = "Send" }

        fun row(field: EditText, button: Button) = LinearLayout(this).apply {
            addView(field, LinearLayout.LayoutParams(0, -2, 1f))
            addView(button)
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            addView(row(host, connect))
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(fKeys(1..6))
            addView(fKeys(7..12))
            addView(row(input, send))
        })

        connect.setOnClickListener {
            if (socket != null) {
                disconnect()
            } else {
                val ip = host.text.toString().trim()
                prefs.edit().putString("host", ip).apply()
                open(ip)
            }
        }
        send.setOnClickListener {
            transmit(input.text.toString() + "\r")
            input.text.clear()
        }
    }

    private fun transmit(data: String) {
        val s = socket
        if (s == null) {
            print("\r\n[not connected]\r\n")
            return
        }
        sender.execute {
            try {
                s.getOutputStream().write(data.toByteArray())
            } catch (e: Exception) {
                runOnUiThread { print("\r\n[send failed: ${e.message}]\r\n") }
            }
        }
    }

    // VT100/xterm codes for F1..F12, used when no macro is saved
    private val codes = listOf("OP", "OQ", "OR", "OS", "[15~", "[17~", "[18~",
        "[19~", "[20~", "[21~", "[23~", "[24~")

    private fun fKeys(range: IntRange) = LinearLayout(this).apply {
        for (n in range) {
            val key = Button(context).apply {
                text = "F$n"
                minWidth = 0
                minimumWidth = 0
                setOnClickListener {
                    val macro = getPreferences(MODE_PRIVATE).getString("f$n", "")!!
                    transmit(if (macro.isEmpty()) "\u001b" + codes[n - 1] else macro + "\r")
                }
                setOnLongClickListener { editMacro(n); true }
            }
            addView(key, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    private fun editMacro(n: Int) {
        val prefs = getPreferences(MODE_PRIVATE)
        val field = EditText(this).apply {
            setSingleLine()
            setText(prefs.getString("f$n", ""))
        }
        AlertDialog.Builder(this)
            .setTitle("F$n macro (empty = F$n key)")
            .setView(field)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit().putString("f$n", field.text.toString()).apply()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun open(ip: String) {
        val s = Socket()
        socket = s
        connect.text = "Disconnect"
        print("[connecting to $ip:23]\r\n")
        thread {
            try {
                s.connect(InetSocketAddress(ip, 23), 5000)
                val buffer = ByteArray(1024)
                while (true) {
                    val n = s.getInputStream().read(buffer)
                    if (n < 0) break
                    val text = String(buffer, 0, n)
                    runOnUiThread { print(text) }
                }
            } catch (e: Exception) {
                if (!s.isClosed) runOnUiThread { print("\r\n[error: ${e.message}]\r\n") }
            }
            s.close()
            runOnUiThread {
                if (socket === s) disconnect()
            }
        }
    }

    private fun disconnect() {
        socket?.close()
        socket = null
        connect.text = "Connect"
        print("\r\n[disconnected]\r\n")
    }

    private fun print(text: String) = output.feed(text)

    override fun onDestroy() {
        socket?.close()
        sender.shutdown()
        super.onDestroy()
    }
}
