package com.example.andhub_sms

import org.andhub.sms.core.access.DemoClient
import org.andhub.sms.core.access.InstalledAndroidClient

internal fun InstalledAndroidClient.allowedInboxClient(): Boolean = !BuildConfig.INBOX_BETA ||
    (identity.packageName == DemoClient.EXPENSES.androidPackage &&
        identity.signer.equals(BuildConfig.INBOX_BETA_CLIENT_SIGNER, ignoreCase = true))
