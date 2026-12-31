package com.example.andhub_sms

import org.andhub.sms.core.access.DemoClient
import org.andhub.sms.core.access.InstalledAndroidClient

internal fun configuredInboxClient(client: DemoClient): Boolean = client == DemoClient.EXPENSES

internal fun InstalledAndroidClient.allowedInboxClient(): Boolean {
    if (identity.packageName != DemoClient.EXPENSES.androidPackage) return false
    if (!BuildConfig.INBOX_BETA) return true
    val expected = BuildConfig.INBOX_BETA_CLIENT_SIGNER
    return expected.isNotEmpty() && identity.signer.equals(expected, ignoreCase = true)
}
