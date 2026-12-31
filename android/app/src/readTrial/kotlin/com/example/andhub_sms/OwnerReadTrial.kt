package com.example.andhub_sms

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.CancellationSignal
import com.example.andhub_sms.owner.ReadTrialState
import com.example.andhub_sms.owner.ReadTrialStatus
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.andhub.sms.platform.AndroidTrialInbox
import org.andhub.sms.platform.TrialMatch

internal fun createOwnerReadTrial(activity: MainActivity): ReadTrialHost = OwnerReadTrial(activity)

private class OwnerReadTrial(private val activity: MainActivity) : ReadTrialHost {
    private data class Window(val marker: String, val start: Long) {
        val end get() = start + WINDOW_MILLIS
    }

    private val preferences = activity.getSharedPreferences("read_trial", Context.MODE_PRIVATE)
    private val inbox = AndroidTrialInbox(activity.contentResolver)
    private var running: CancellationSignal? = null
    private var arming = false

    override fun inspect(): ReadTrialStatus {
        if (!permitted()) return ReadTrialStatus(ReadTrialState.PERMISSION_REQUIRED)
        return window()?.let { ReadTrialStatus(ReadTrialState.ARMED, it.marker) }
            ?: ReadTrialStatus(ReadTrialState.UNARMED)
    }

    override fun requestReadPermission() {
        if (ownerActive() && !permitted()) {
            activity.requestPermissions(arrayOf(Manifest.permission.READ_SMS), REQUEST_READ)
        }
    }

    override suspend fun arm(): ReadTrialStatus {
        if (!ownerActive() || arming) return ReadTrialStatus(ReadTrialState.UNAVAILABLE)
        if (!permitted() || window() != null) return inspect()
        val start = System.currentTimeMillis()
        val marker = "ANDHUB-READ-" + UUID.randomUUID().toString().replace("-", "").take(16).uppercase()
        arming = true
        try {
            val saved = withContext(Dispatchers.IO) {
                preferences.edit().putString("marker", marker).putLong("start", start).commit()
            }
            return if (saved && ownerActive()) inspect() else ReadTrialStatus(ReadTrialState.UNAVAILABLE)
        } finally {
            arming = false
        }
    }

    override suspend fun verify(): ReadTrialStatus {
        if (!ownerActive() || running != null) return ReadTrialStatus(ReadTrialState.UNAVAILABLE)
        if (!permitted()) return ReadTrialStatus(ReadTrialState.PERMISSION_REQUIRED)
        val window = window() ?: return ReadTrialStatus(ReadTrialState.UNARMED)
        val signal = CancellationSignal()
        running = signal
        try {
            val match = withContext(Dispatchers.IO) { inbox.verify(window.marker, window.start, window.end, signal) }
            if (!permitted()) return ReadTrialStatus(ReadTrialState.PERMISSION_REQUIRED)
            if (!ownerActive() || signal.isCanceled || window.end <= System.currentTimeMillis()) {
                return ReadTrialStatus(ReadTrialState.UNAVAILABLE)
            }
            val state = when (match) {
                TrialMatch.MATCHED -> ReadTrialState.MATCHED
                TrialMatch.ABSENT -> ReadTrialState.ABSENT
                TrialMatch.DUPLICATE -> ReadTrialState.DUPLICATE
                TrialMatch.DENIED -> ReadTrialState.PERMISSION_REQUIRED
                TrialMatch.UNAVAILABLE -> ReadTrialState.UNAVAILABLE
            }
            return ReadTrialStatus(state, window.marker.takeUnless { state == ReadTrialState.PERMISSION_REQUIRED })
        } finally {
            running = null
        }
    }

    override fun stop() {
        running?.cancel()
    }

    private fun window(): Window? {
        val marker = preferences.getString("marker", null)?.takeIf(AndroidTrialInbox::isTrialMarker) ?: return null
        val now = System.currentTimeMillis()
        val start = preferences.getLong("start", 0)
        return Window(marker, start).takeIf { start > 0 && start in (now - WINDOW_MILLIS + 1)..now }
    }

    private fun ownerActive(): Boolean = activity.ownerResumed &&
        activity.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false

    private fun permitted(): Boolean =
        activity.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val WINDOW_MILLIS = 45 * 60 * 1_000L
        const val REQUEST_READ = 112
    }
}
