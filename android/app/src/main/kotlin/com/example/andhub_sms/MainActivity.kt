package com.example.andhub_sms

import android.content.Intent

import com.example.andhub_sms.owner.FoundationMode
import com.example.andhub_sms.owner.FoundationStatus
import com.example.andhub_sms.owner.OwnerAccessApi
import com.example.andhub_sms.owner.OwnerFoundationApi
import com.example.andhub_sms.owner.OwnerLoopbackApi
import com.example.andhub_sms.owner.OwnerReadTrialApi
import com.example.andhub_sms.owner.OwnerQueryApi
import com.example.andhub_sms.owner.OwnerSenderPicker
import com.example.andhub_sms.owner.OwnerSenderPickerApi
import com.example.andhub_sms.owner.QueryOwner
import com.example.andhub_sms.owner.SyntheticOwnerAccessApi
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import org.andhub.sms.core.OwnerMode
import org.andhub.sms.core.OwnerSnapshot
import org.andhub.sms.core.access.DemoClient
import com.example.andhub_sms.owner.LoopbackLease
import org.andhub.sms.platform.AndroidClientVerifier

class MainActivity : FlutterActivity() {
    @Volatile internal var ownerResumed = false
        private set
    private var loopback: OwnerLoopbackApi? = null
    private var readTrial: ReadTrialHost? = null
    private var pendingQueryReview: String? = null
    private var senderPicker: OwnerSenderPicker? = null

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pendingQueryReview = intent.getStringExtra(QUERY_REVIEW)
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val foundation = application as FoundationApplication
        foundation.ownerEngineAttached = true
        val core = foundation.ownerCore
        val messenger = flutterEngine.dartExecutor.binaryMessenger
        readTrial = createOwnerReadTrial(this)
        OwnerReadTrialApi.setUp(messenger, readTrial)
        OwnerFoundationApi.setUp(
            messenger,
            object : OwnerFoundationApi {
                override suspend fun inspect() = core.inspect().toWire(readTrial != null)

                override suspend fun setSyntheticEnabled(enabled: Boolean) =
                    core.setSyntheticEnabled(enabled).toWire(readTrial != null)
            },
        )
        val verifier = if (BuildConfig.DEBUG || BuildConfig.INBOX_QUERY) AndroidClientVerifier(foundation) else null
        loopback = createOwnerLoopback(this, foundation.syntheticAccess)
        pendingQueryReview = intent.getStringExtra(QUERY_REVIEW)
        val queryLoopback = loopback as? QueryLoopbackHost
        OwnerQueryApi.setUp(messenger, if (verifier != null && (queryLoopback != null || BuildConfig.INBOX_QUERY)) {
            QueryOwner(foundation.syntheticAccess, verifier, queryLoopback, this, foundation.queryInbox) {
                pendingQueryReview.also { pendingQueryReview = null }
            }
        } else null)
        senderPicker = if (BuildConfig.INBOX_QUERY) OwnerSenderPicker(this, foundation.syntheticAccess) else null
        OwnerSenderPickerApi.setUp(messenger, senderPicker)
        OwnerAccessApi.setUp(messenger, SyntheticOwnerAccessApi(foundation.syntheticAccess, verifier) { loopback?.stop() })
        OwnerLoopbackApi.setUp(messenger, loopback)
    }

    override fun onResume() {
        super.onResume()
        ownerResumed = true
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        senderPicker?.permissionFinished(requestCode)
    }

    @Deprecated("Platform activity result callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        senderPicker?.pickerFinished(requestCode, resultCode, data)
    }

    override fun onPause() {
        ownerResumed = false
        loopback?.stop()
        readTrial?.stop()
        super.onPause()
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        (application as FoundationApplication).ownerEngineAttached = false
        OwnerFoundationApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        OwnerAccessApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        loopback?.stop()
        loopback = null
        OwnerLoopbackApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        OwnerQueryApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        senderPicker?.close()
        senderPicker = null
        OwnerSenderPickerApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        readTrial?.stop()
        readTrial = null
        OwnerReadTrialApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        super.cleanUpFlutterEngine(flutterEngine)
    }
}

internal const val QUERY_REVIEW = "org.andhub.sms.QUERY_REVIEW"

internal interface QueryLoopbackHost : OwnerLoopbackApi {
    suspend fun issue(client: DemoClient): LoopbackLease
}

internal interface ReadTrialHost : OwnerReadTrialApi {
    fun stop()
}

private fun OwnerSnapshot.toWire(hasReadTrial: Boolean) = FoundationStatus(
    mode = when (mode) {
        OwnerMode.PAUSED -> FoundationMode.PAUSED
        OwnerMode.SYNTHETIC -> FoundationMode.SYNTHETIC
        OwnerMode.STORAGE_UNAVAILABLE -> FoundationMode.STORAGE_UNAVAILABLE
        OwnerMode.KEYSTORE_UNAVAILABLE -> FoundationMode.KEYSTORE_UNAVAILABLE
    },
    fixtureCount = fixtureCount.toLong(),
    appVersion = "${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}",
    hasReadTrial = hasReadTrial,
)
