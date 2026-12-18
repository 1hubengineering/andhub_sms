package org.andhub.feasibility.interop.client

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.andhub.feasibility.interop.ILabRead

class ClientActivity : Activity() {
    private lateinit var result: TextView
    private var connection: ServiceConnection? = null
    private var remote: IBinder? = null
    private val death = IBinder.DeathRecipient {
        runOnUiThread { report("BINDER_DIED") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        result = TextView(this)
        val retry = Button(this).apply {
            text = "Bind again"
            setOnClickListener { connect() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(result)
            addView(retry)
        })
        connect()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        connect()
    }

    private fun connect() {
        disconnect()
        val next = object : ServiceConnection {
            override fun onServiceConnected(component: ComponentName, binder: IBinder) {
                if (connection !== this) return
                remote = binder
                try {
                    binder.linkToDeath(death, 0)
                } catch (_: RemoteException) {
                    report("BINDER_DIED")
                    return
                }
                Thread {
                    val response = try {
                        "BINDER_OK " + ILabRead.Stub.asInterface(binder).inspect()
                    } catch (_: SecurityException) {
                        "BINDER_DENIED"
                    } catch (_: RemoteException) {
                        "BINDER_DIED"
                    }
                    runOnUiThread { if (connection === this) report(response) }
                }.start()
            }

            override fun onServiceDisconnected(component: ComponentName) = report("BINDER_DISCONNECTED")
            override fun onBindingDied(component: ComponentName) = report("BINDER_DIED")
            override fun onNullBinding(component: ComponentName) = report("BINDER_UNAVAILABLE")
        }
        connection = next
        val target = Intent().setComponent(ComponentName(
            "org.andhub.feasibility.interop",
            "org.andhub.feasibility.interop.LabReadService",
        ))
        if (!bindService(target, next, Context.BIND_AUTO_CREATE)) {
            connection = null
            report("BINDER_UNAVAILABLE")
        }
    }

    private fun disconnect() {
        remote?.unlinkToDeath(death, 0)
        remote = null
        connection?.let { unbindService(it) }
        connection = null
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun report(message: String) {
        result.text = message
        Log.i("AndHubClient", message)
    }
}
