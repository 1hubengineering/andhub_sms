package com.example.andhub_sms.owner

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.andhub.sms.core.access.AccessOverview
import org.andhub.sms.core.access.DemoClient
import org.andhub.sms.core.access.ReadPreset
import org.andhub.sms.core.access.SyntheticAccess
import org.andhub.sms.platform.AndroidClientVerifier

internal class SyntheticOwnerAccessApi(
    private val access: SyntheticAccess,
    private val verifier: AndroidClientVerifier?,
    private val androidSendAccessGate: Mutex?,
) : OwnerAccessApi {
    override suspend fun inspectAccess() = local { access.inspect().toWire() }

    override suspend fun setAccessPaused(paused: Boolean) = local {
        access.setPaused(paused).toWire()
    }

    override suspend fun pairSample(client: SampleClient, preset: SamplePreset) = local {
        access.pair(client.toCore(), ReadPreset.valueOf(preset.name)).toWire()
    }

    override suspend fun reviewSampleApp(client: SampleClient): SampleInstallation? = withContext(Dispatchers.IO) {
        verifier?.inspect(client.toCore().androidPackage)?.let {
            SampleInstallation(it.identity.packageName, it.identity.signer, it.identity.user.toLong(), it.uid.toLong(), it.installedAt)
        }
    }

    override suspend fun pairInstalledSample(client: SampleClient, preset: SamplePreset, reviewed: SampleInstallation): SampleAccess = local {
        val installed = withContext(Dispatchers.IO) { verifier?.inspect(client.toCore().androidPackage) }
        if (installed == null || installed.identity.packageName != reviewed.packageName || installed.identity.signer != reviewed.signer ||
            installed.identity.user.toLong() != reviewed.user || installed.uid.toLong() != reviewed.uid || installed.installedAt != reviewed.installedAt) {
            throw FlutterError("installation-changed", "Review the current Android app installation again")
        }
        access.pair(client.toCore(), ReadPreset.valueOf(preset.name), installed).toWire()
    }

    override suspend fun rotateSample(client: SampleClient) = local { access.rotate(client.toCore()).toWire() }

    override suspend fun revokeSample(client: SampleClient) = local { access.revoke(client.toCore()).toWire() }

    override suspend fun revokeAll() = local {
        access.revokeAll().toWire()
    }

    override suspend fun probeSample(client: SampleClient): SampleProbe = local {
        val result = access.probe(client.toCore())
        SampleProbe(result.count?.toLong(), result.denial?.let { SampleDenial.valueOf(it.name) })
    }

    private suspend fun <T> local(operation: suspend () -> T): T = try {
        val gate = androidSendAccessGate
        if (gate == null) operation() else gate.withLock { operation() }
    } catch (_: IOException) {
        throw FlutterError("access-unavailable", "Local access settings are unavailable")
    }

    private fun SampleClient.toCore() = DemoClient.EXPENSES.takeIf { name == it.name }
        ?: throw FlutterError("unsupported", "This connection is unavailable.")

    private fun AccessOverview.toWire() = SampleAccess(
        paused,
        clients.filter { it.client == DemoClient.EXPENSES }.map { client ->
            SamplePairing(
                SampleClient.valueOf(client.client.name), client.sender,
                client.preset?.let { SamplePreset.valueOf(it.name) }, client.expiresAt, client.androidPaired,
            )
        },
        audit.mapNotNull { event ->
            val client = when (event.client) {
                DemoClient.EXPENSES -> SampleClient.EXPENSES
                null -> null
                else -> return@mapNotNull null
            }
            SampleAudit(SampleAuditKind.valueOf(event.kind.name), client, event.at)
        },
        verifier != null,
        SampleAvailability.valueOf(availability.name),
    )
}
