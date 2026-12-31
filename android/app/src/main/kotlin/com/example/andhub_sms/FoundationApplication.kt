package com.example.andhub_sms

import android.app.Application
import android.app.KeyguardManager
import android.os.PowerManager
import java.io.File
import com.example.andhub_sms.owner.NativeSendLab
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.andhub.sms.core.OwnerCore
import org.andhub.sms.core.access.AccessAvailability
import org.andhub.sms.core.access.SyntheticAccess
import org.andhub.sms.core.sms.PeerNormalizer
import org.andhub.sms.core.sms.SyntheticInbox
import org.andhub.sms.platform.AndroidKeyStoreAvailability
import org.andhub.sms.platform.AndroidQueryInbox
import org.andhub.sms.platform.DataStoreOwnerPreferences
import org.andhub.sms.platform.DataStoreSyntheticAccess
import org.andhub.sms.platform.EthiopianPhoneNumbers

class FoundationApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ScopedQueryCheckpoint.register(this)
        storage.launch {
            runCatching { retireLegacyTlsIdentity() }
            try {
                accessStore.read()
            } catch (_: IOException) {
                // Failed reads stay unavailable and DataStore can retry its migration later.
            }
            smsComposer?.retireLegacyIntegrations()
        }
    }

    @Volatile internal var ownerEngineAttached = false
    private val storage by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    internal val queryInbox by lazy { if (BuildConfig.INBOX_QUERY) AndroidQueryInbox(this, BuildConfig.INBOX_BETA) else null }
    private val inboxBackend by lazy {
        try {
            queryInbox?.asScopedInbox()
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: ProviderException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    internal val ownerCore by lazy {
        val preferences = DataStoreOwnerPreferences(
            File(noBackupFilesDir, "owner.preferences_pb"),
            storage,
        )
        val inbox = SyntheticInbox(PeerNormalizer(EthiopianPhoneNumbers))
        OwnerCore(preferences, inbox::countVisible, AndroidKeyStoreAvailability)
    }

    private val accessStore by lazy {
        DataStoreSyntheticAccess(File(noBackupFilesDir, "access.preferences_pb"), storage, retireLegacyIntegrations = true)
    }
    internal val syntheticAccess by lazy {
        SyntheticAccess(accessStore, PeerNormalizer(EthiopianPhoneNumbers), ::accessAvailability,
            scopedInbox = inboxBackend)
    }

    internal val sendLab by lazy {
        if (BuildConfig.SEND_LAB) NativeSendLab(this, syntheticAccess, BuildConfig.CARRIER_LAB) else null
    }

    internal val smsComposer by lazy {
        if (BuildConfig.OWNER_SMS) {
            NativeSendLab(this, syntheticAccess, composerEnabled = true,
                roleHistoryEnabled = BuildConfig.DEFAULT_SMS_QUALIFICATION,
                androidClientSendEnabled = BuildConfig.ANDROID_CLIENT_SEND,
                directClientSend = BuildConfig.BETA_CLIENT_SEND)
        } else null
    }

    internal val androidClientSend get() = if (BuildConfig.ANDROID_CLIENT_SEND) smsComposer else null
    internal val androidSendAccessGate = if (BuildConfig.ANDROID_CLIENT_SEND) Mutex() else null

    internal suspend fun <T> withAndroidSendAccess(operation: suspend () -> T): T {
        val gate = androidSendAccessGate
        return if (gate == null) operation() else gate.withLock { operation() }
    }

    private suspend fun accessAvailability(): AccessAvailability {
        val availability = deviceAccessAvailability()
        if (availability != AccessAvailability.AVAILABLE) return availability
        queryInbox?.let {
            if (inboxBackend == null || !it.readAvailable()) {
                return AccessAvailability.UNAVAILABLE
            }
        }
        return AccessAvailability.AVAILABLE
    }

    private suspend fun deviceAccessAvailability(): AccessAvailability {
        val keyguard = getSystemService(KeyguardManager::class.java) ?: return AccessAvailability.UNAVAILABLE
        val power = getSystemService(PowerManager::class.java) ?: return AccessAvailability.UNAVAILABLE
        if (!power.isInteractive || keyguard.isKeyguardLocked || keyguard.isDeviceLocked) return AccessAvailability.LOCKED
        return if (AndroidKeyStoreAvailability.isAvailable()) AccessAvailability.AVAILABLE else AccessAvailability.UNAVAILABLE
    }

    private fun retireLegacyTlsIdentity() {
        val prefix = "andhub-local-mcp-read-"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.aliases().toList().filter { it.startsWith(prefix) }.forEach(store::deleteEntry)
    }
}
