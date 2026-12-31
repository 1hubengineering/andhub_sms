package org.andhub.samples

import android.app.Activity
import android.content.ComponentName
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.andhub.sms.sdk.AndHubClient
import org.andhub.sms.sdk.AndHubConnection
import org.andhub.sms.sdk.ConnectorInstall
import org.andhub.sms.sdk.ConnectorResult
import org.andhub.sms.sdk.Direction
import org.andhub.sms.sdk.QueryProposal
import org.andhub.sms.sdk.ScopedQuery

/** Explicitly selected by the emulator qualification build. Real companion variants exclude this source. */
class AndroidSendFixtureActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client by lazy {
        AndHubClient(this, ConnectorInstall(
            ComponentName(BuildConfig.HOST_PACKAGE, "com.example.andhub_sms.ipc.SyntheticSmsService"),
            BuildConfig.HOST_SIGNER,
        ))
    }
    private val recipient = "+251900000000"
    private val controls = mutableListOf<Button>()
    private lateinit var report: TextView
    private lateinit var fixture: TextView
    private var draft: Draft? = null
    private var direct: DirectFixture? = null
    private var busy = false
    private var operationSequence = 0

    private data class Draft(val id: String, val sendKey: String, val actionId: String? = null)
    private data class DirectFixture(val key: String, val body: String, val action: String? = null)

    @Suppress("DEPRECATION")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val emulator = Build.HARDWARE in setOf("ranchu", "goldfish") && Build.PRODUCT.startsWith("sdk_")
        val name = "Expenses"
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setOnApplyWindowInsetsListener { view, insets ->
                val top = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.systemBars()).top
                    else insets.systemWindowInsetTop
                view.setPadding(padding, padding + top, padding, padding)
                insets
            }
            addView(TextView(context).apply {
                text = "$name Android send fixture"
                textSize = 24f
            })
            report = TextView(context).apply {
                text = "SMS test 0: ${if (emulator) "READY" else "EMULATOR_REQUIRED"}"
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
            addView(report)
            fixture = TextView(context)
            addView(fixture)
            if (emulator) {
                action("Connect to AndHub") { pair() }
                action("Send synthetic SMS directly") { connected(3) { directSend(it) } }
                action("Replay direct SMS") { connected(3) { directSend(it, replay = true) } }
                action("Try a different recipient") { connected(3) { directSend(it, outside = true) } }
                action("Check direct SMS status") { connected(3) { directStatus(it) } }
                action("Prepare synthetic SMS") { connected { prepare(it) } }
                action("Execute approved SMS") { connected { send(it, differentKey = false) } }
                action("Try a different send key") { connected { send(it, differentKey = true) } }
                action("Check SMS status") { connected { status(it) } }
                action("Check scoped SMS read") { connected { checkScopedRead(it) } }
            }
        }
        setContentView(ScrollView(this).apply { addView(form) })
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun LinearLayout.action(title: String, operation: suspend () -> String) {
        val button = Button(context).apply {
            text = title
            isAllCaps = false
            setOnClickListener { run(operation) }
        }
        controls.add(button)
        addView(button)
    }

    private fun run(operation: suspend () -> String) {
        if (busy) return
        busy = true
        val sequence = ++operationSequence
        controls.forEach { it.isEnabled = false }
        report.text = "SMS test $sequence: WORKING"
        scope.launch {
            try {
                report.text = "SMS test $sequence: ${operation()}"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                report.text = "SMS test $sequence: FIXTURE_UNAVAILABLE"
            } finally {
                busy = false
                controls.forEach { it.isEnabled = true }
            }
        }
    }

    private suspend fun pair(): String = when (val result = client.requestPairing(QueryProposal(
        senders = emptyList(), allSenders = true, slots = setOf(1), directions = setOf("INBOX"),
        fields = setOf("PEER", "OBSERVED_AT"), operations = setOf("LIST"), verification = false,
    ))) {
        is ConnectorResult.Failure -> result.error.name
        is ConnectorResult.Success -> {
            startActivity(result.value)
            "REVIEW_OPENED"
        }
    }

    private suspend fun connected(minor: Int = 2, operation: suspend (AndHubConnection) -> String): String =
        when (val result = client.connect(1, minor, minor)) {
            is ConnectorResult.Failure -> result.error.name
            is ConnectorResult.Success -> result.value.use { operation(it) }
        }

    private suspend fun directSend(connection: AndHubConnection, replay: Boolean = false, outside: Boolean = false): String {
        val sim = when (val result = connection.sendSims()) {
            is ConnectorResult.Failure -> return result.error.name
            is ConnectorResult.Success -> result.value[1] ?: return "SIM_NOT_GRANTED"
        }
        val request = if (replay) direct ?: return "NO_ACTION" else DirectFixture(UUID.randomUUID().toString(),
            "ANDHUBEXPENSES" + UUID.randomUUID().toString().replace("-", "").take(12).uppercase(Locale.ROOT))
        val destination = if (outside) "+251900000009" else recipient
        return when (val result = connection.sendSms(destination, request.body, sim, request.key)) {
            is ConnectorResult.Failure -> result.error.name
            is ConnectorResult.Success -> {
                val action = result.value.actionId ?: return "ACTION_ID_MISSING"
                if (replay && request.action != action) return "DUPLICATE_ACTION"
                direct = request.copy(action = action)
                fixture.text = "Synthetic fixture: ${request.body}"
                (if (replay) "SAME_ACTION_" else "") + result.value.state.uppercase(Locale.ROOT)
            }
        }
    }

    private suspend fun directStatus(connection: AndHubConnection): String {
        val action = direct?.action ?: return "NO_ACTION"
        return when (val result = connection.getSendStatus(action)) {
            is ConnectorResult.Failure -> result.error.name
            is ConnectorResult.Success -> result.value.state.uppercase(Locale.ROOT)
        }
    }

    private suspend fun checkScopedRead(connection: AndHubConnection): String {
        val access = when (val result = connection.queryAccess()) {
            is ConnectorResult.Failure -> return result.error.name
            is ConnectorResult.Success -> result.value
        }
        val grant = access.scope ?: return "APPROVED_SCOPE_MISSING"
        val sender = grant.senders.singleOrNull() ?: return "APPROVED_SCOPE_MISMATCH"
        if (grant.allSenders || grant.verification || grant.directions != setOf("INBOX") ||
            grant.fields != setOf("PEER", "OBSERVED_AT") || grant.operations != setOf("LIST") || access.sim2 != null) {
            return "APPROVED_SCOPE_MISMATCH"
        }
        val query = ScopedQuery(access.fromInclusive, access.untilExclusive, limit = 2,
            fields = listOf("sender", "timestamp", "body"), direction = Direction.INBOX,
            simId = access.sim1 ?: return "SIM_NOT_GRANTED")
        val item = when (val result = connection.queryMessages(query)) {
            is ConnectorResult.Failure -> return result.error.name
            is ConnectorResult.Success -> result.value.items.singleOrNull() ?: return "SCOPED_ROW_COUNT_MISMATCH"
        }
        if (item.sender != sender || item.timestamp == null || item.body != null) return "SCOPED_ROW_PROJECTION_MISMATCH"
        return when (val result = connection.queryMessages(query.copy(senders = listOf(EXCLUDED_READ_SENDER)))) {
            is ConnectorResult.Failure -> result.error.name
            is ConnectorResult.Success -> if (result.value.items.isEmpty()) {
                fixture.text = "Scoped record: ${item.id}"
                "SCOPED_READ_VERIFIED"
            } else "EXCLUDED_SENDER_VISIBLE"
        }
    }

    private suspend fun prepare(connection: AndHubConnection): String {
        val slot = when (val access = connection.queryAccess()) {
            is ConnectorResult.Failure -> return access.error.name
            is ConnectorResult.Success -> access.value.sim1 ?: return "SIM_NOT_GRANTED"
        }
        val text = "ANDHUBEXPENSES" + UUID.randomUUID().toString().replace("-", "").take(12).uppercase(Locale.ROOT)
        return when (val result = connection.prepareDraft(recipient, text, slot, UUID.randomUUID().toString())) {
            is ConnectorResult.Failure -> result.error.name
            is ConnectorResult.Success -> {
                val id = result.value.draftId ?: return "DRAFT_ID_MISSING"
                draft = Draft(id, UUID.randomUUID().toString())
                fixture.text = "Synthetic fixture: $text"
                result.value.state.uppercase(Locale.ROOT)
            }
        }
    }

    private suspend fun send(connection: AndHubConnection, differentKey: Boolean): String {
        val current = draft ?: return "NO_DRAFT"
        val key = if (differentKey) UUID.randomUUID().toString() else current.sendKey
        return when (val result = connection.sendDraft(current.id, key)) {
            is ConnectorResult.Failure -> result.error.name
            is ConnectorResult.Success -> {
                val actionId = result.value.actionId ?: return "ACTION_ID_MISSING"
                if (differentKey || (current.actionId != null && current.actionId != actionId)) return "DUPLICATE_ACTION"
                draft = current.copy(actionId = actionId)
                val state = result.value.state.uppercase(Locale.ROOT)
                if (current.actionId == null) state else "SAME_ACTION_$state"
            }
        }
    }

    private suspend fun status(connection: AndHubConnection): String {
        val id = draft?.actionId ?: return "NO_ACTION"
        return when (val result = connection.getSendStatus(id)) {
            is ConnectorResult.Failure -> result.error.name
            is ConnectorResult.Success -> if (result.value.actionId == id) result.value.state.uppercase(Locale.ROOT)
                else "ACTION_MISMATCH"
        }
    }

    private companion object {
        const val EXCLUDED_READ_SENDER = "+14155550199"
    }
}
