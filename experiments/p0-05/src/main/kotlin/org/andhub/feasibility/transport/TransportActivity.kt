package org.andhub.feasibility.transport

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.security.SecureRandom

class TransportActivity : Activity() {
    private lateinit var status: TextView

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this)
        val start = Button(this).apply {
            text = "Start fixture session"
            setOnClickListener { startLab() }
        }
        val stop = Button(this).apply {
            text = "Stop fixture session"
            setOnClickListener {
                stopService(Intent(this@TransportActivity, TransportService::class.java))
                status.text = "Stopped"
            }
        }
        val close = Button(this).apply {
            text = "Close owner screen"
            setOnClickListener { finish() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setOnApplyWindowInsetsListener { view, insets ->
                val top = if (Build.VERSION.SDK_INT >= 30)
                    insets.getInsets(WindowInsets.Type.systemBars()).top else insets.systemWindowInsetTop
                view.setPadding(0, top, 0, 0)
                insets
            }
            addView(status)
            addView(start)
            addView(stop)
            addView(close)
        })
    }

    override fun onResume() {
        super.onResume()
        status.text = LabState.session?.let { "Fixture key ${it.token}" } ?: "Stopped"
    }

    private fun startLab() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            return
        }
        val current = LabState.session
        if (current != null) {
            status.text = "Fixture key ${current.token}"
            return
        }
        val token = ByteArray(24).apply(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        startForegroundService(Intent(this, TransportService::class.java)
            .setAction(ACTION_START).putExtra(EXTRA_TOKEN, token))
        status.text = "Fixture key $token"
    }
}
