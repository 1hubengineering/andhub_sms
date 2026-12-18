package com.example.andhub_sms

import com.example.andhub_sms.owner.FlutterError
import com.example.andhub_sms.owner.LoopbackLease
import com.example.andhub_sms.owner.OwnerLoopbackApi
import com.example.andhub_sms.owner.PreviewOperation
import com.example.andhub_sms.owner.SampleClient
import org.andhub.sms.core.access.SyntheticAccess

@Suppress("UNUSED_PARAMETER")
internal fun createOwnerLoopback(activity: MainActivity, access: SyntheticAccess): OwnerLoopbackApi =
    object : OwnerLoopbackApi {
        override fun operations() = emptyList<PreviewOperation>()

        override suspend fun start(client: SampleClient): LoopbackLease = throw FlutterError(
            "preview-disabled", "Local HTTP is available in the Android debug preview.",
        )

        override suspend fun checkAccess(bearer: String) = false

        override fun stop() = Unit
    }
