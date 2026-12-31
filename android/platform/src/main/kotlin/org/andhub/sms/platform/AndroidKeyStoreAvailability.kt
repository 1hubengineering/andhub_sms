package org.andhub.sms.platform

import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.andhub.sms.core.KeyStoreAvailability

object AndroidKeyStoreAvailability : KeyStoreAvailability {
    override suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) {
        try {
            KeyStore.getInstance("AndroidKeyStore").load(null)
            true
        } catch (_: GeneralSecurityException) {
            false
        } catch (_: IOException) {
            false
        } catch (_: ProviderException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
