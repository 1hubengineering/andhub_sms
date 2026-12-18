package com.example.andhub_sms

import android.app.Application
import android.app.KeyguardManager
import android.os.PowerManager
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

    internal val syntheticAccess by lazy {
        val accessStore = DataStoreSyntheticAccess(File(noBackupFilesDir, "access.preferences_pb"), storage)
        SyntheticAccess(accessStore, PeerNormalizer(EthiopianPhoneNumbers), ::accessAvailability, scopedInbox = inboxBackend)
    }

    private suspend fun accessAvailability(): AccessAvailability {
        val keyguard = getSystemService(KeyguardManager::class.java) ?: return AccessAvailability.UNAVAILABLE
        val power = getSystemService(PowerManager::class.java) ?: return AccessAvailability.UNAVAILABLE
        if (!power.isInteractive || keyguard.isKeyguardLocked || keyguard.isDeviceLocked) return AccessAvailability.LOCKED
        queryInbox?.let {
            if (inboxBackend == null || !it.readAvailable()) {
                return AccessAvailability.UNAVAILABLE
            }
        }
        return if (AndroidKeyStoreAvailability.isAvailable()) AccessAvailability.AVAILABLE else AccessAvailability.UNAVAILABLE
    }
}
