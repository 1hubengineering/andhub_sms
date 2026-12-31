package org.andhub.samples

import android.app.Activity
import android.Manifest
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.util.Log
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.andhub.sms.sdk.AndHubClient
import org.andhub.sms.sdk.AndHubConnection
import org.andhub.sms.sdk.ConnectorError
import org.andhub.sms.sdk.ConnectorInstall
import org.andhub.sms.sdk.ConnectorResult
import org.andhub.sms.sdk.MessageQuery
import org.andhub.sms.sdk.ScopedQuery
import org.andhub.sms.sdk.QueryProposal

class SampleActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var task: Job? = null
    private var connection: AndHubConnection? = null
    private var testCursor: String? = null
    private var scopedContinuation: ScopedQuery? = null
    private var scopedId: String? = null
    private var returningFromReview = false
    private lateinit var output: TextView
    private val labReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            intent.getStringExtra("ipc_check")?.takeIf { it in BACKGROUND_CHECKS }?.let(::run)
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        output = TextView(this).apply { text = "Pair this sample app in AndHub SMS." }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setOnApplyWindowInsetsListener { view, insets ->
                val top = if (android.os.Build.VERSION.SDK_INT >= 30)
                    insets.getInsets(WindowInsets.Type.systemBars()).top else insets.systemWindowInsetTop
                view.setPadding(padding, padding + top, padding, padding)
                insets
            }
            addView(TextView(context).apply {
                text = "Expenses sample"
                textSize = 24f
            })
            addView(output)
            if (BuildConfig.DEBUG || INBOX_TRIAL) {
                addView(Button(context).apply {
                    text = "Connect to AndHub"
                    setOnClickListener { run("scoped-pair") }
                })
                addView(Button(context).apply {
                    text = "Read approved messages"
                    setOnClickListener { run("scoped-connect") }
                })
            }
            if (!INBOX_TRIAL) {
                addView(Button(context).apply {
                    text = "Connect and read"
                    setOnClickListener { run("connect") }
                })
                addView(Button(context).apply {
                    text = "Read again"
                    setOnClickListener { run("read") }
                })
                addView(Button(context).apply {
                    text = "Resync sample messages"
                    setOnClickListener { run("resync") }
                })
            }
        }
        setContentView(layout)
        if (BuildConfig.DEBUG) {
            val filter = IntentFilter("$packageName.SCOPED_LAB_CHECK")
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                registerReceiver(labReceiver, filter, Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(labReceiver, filter, Manifest.permission.DUMP, null)
            }
            intent.getStringExtra("ipc_check")?.let(::run)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (BuildConfig.DEBUG) intent.getStringExtra("ipc_check")?.let(::run)
    }

    override fun onResume() {
        super.onResume()
        if (returningFromReview) {
            returningFromReview = false
            run("scoped-connect")
        }
    }

    override fun onDestroy() {
        if (BuildConfig.DEBUG) unregisterReceiver(labReceiver)
        scope.cancel()
        connection?.close()
        super.onDestroy()
    }

    private fun run(command: String) {
        if (task?.isActive == true) return
        task = scope.launch {
            val report = when (command) {
                "connect" -> connect()
                "read" -> read()
                "resync" -> connect { pages() }
                "outside" -> read(sender = "DEMO-OUTSIDE")
                "oversize" -> read(sender = "A".repeat(9_000))
                "version" -> connect(major = 2)
                "pin" -> connect(pin = "0".repeat(64))
                "pages" -> pages()
                "hold_cursor" -> if (BuildConfig.DEBUG) holdCursor() else return@launch
                "check_cursor" -> if (BuildConfig.DEBUG) checkCursor() else return@launch
                "parallel" -> parallelPages()
                "state" -> if (connection?.isConnected == true) "BINDING_ACTIVE" else "BINDING_LOST"
                "scoped-pair" -> if (BuildConfig.DEBUG || INBOX_TRIAL) requestPairing() else return@launch
                "scoped-connect" -> if (BuildConfig.DEBUG || INBOX_TRIAL) connect(minor = 1) { scopedRead("scoped-list") } else return@launch
                "send-lab-prepare", "send-lab-execute", "send-lab-status", "send-lab-conflict" ->
                    if (BuildConfig.DEBUG) connect(minor = 2) { sendLab(command) } else return@launch
                in BACKGROUND_CHECKS -> if (BuildConfig.DEBUG) scopedRead(command) else return@launch
                else -> return@launch
            }
            output.text = when {
                report.startsWith("COUNT_") -> "${report.substringAfter('_')} sample messages"
                report.startsWith("PAGES_") -> "${report.substringAfter('_')} sample messages after paging"
                report.startsWith("SCOPED_") -> if (INBOX_BETA) {
                    "${report.split('_')[1]} approved SMS messages"
                } else "${report.split('_')[1]} approved sample messages"
                report == "ACCESS_DENIED" -> "Access denied. Check this app’s pairing in AndHub SMS."
                report == "UNTRUSTED_INSTALL" -> "The installed AndHub SMS signing certificate did not match."
                else -> report.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
            }
            if (BuildConfig.DEBUG) Log.i("AndHubIpcSample", "IPC_SAMPLE $command $report")
        }
    }

    private suspend fun connect(
        major: Int = 1, pin: String = BuildConfig.HOST_SIGNER, minor: Int = 0,
        afterConnect: suspend () -> String = { read() },
    ): String {
        connection?.close()
        connection = null
        return when (val result = client(pin).connect(major, minor, minor)) {
            is ConnectorResult.Failure -> result.error.name
            is ConnectorResult.Success -> {
                connection = result.value
                afterConnect()
            }
        }
    }

    private fun client(pin: String = BuildConfig.HOST_SIGNER) = AndHubClient(
        this, ConnectorInstall(ComponentName(BuildConfig.HOST_PACKAGE, "$HOST.ipc.SyntheticSmsService"), pin), bindTimeoutMillis = 15_000,
    )

    private suspend fun sendLab(command: String): String {
        val remote = connection ?: return "BINDING_MISSING"
        val state = getSharedPreferences("send-lab-fixture", MODE_PRIVATE)
        val draft = state.getString("draft", null)
        val sendKey = state.getString("key", null)
        val result = when (command) {
            "send-lab-prepare" -> remote.prepareDraft("+14155550123", "AndHub synthetic SMS fixture",
                if (packageName.endsWith("expenses")) "8c21d625-0dda-414c-aa36-65e9be0fc151"
                else "8c21d625-0dda-414c-aa36-65e9be0fc152", UUID.randomUUID().toString())
            "send-lab-status" -> remote.getSendStatus(state.getString("action", null) ?: return "NO_ACTION")
            "send-lab-conflict" -> remote.sendDraft(draft ?: return "NO_DRAFT", UUID.randomUUID().toString())
            else -> remote.sendDraft(draft ?: return "NO_DRAFT", sendKey ?: return "NO_SEND_KEY")
        }
        return when (result) {
            is ConnectorResult.Failure -> result.error.name
            is ConnectorResult.Success -> {
                val value = result.value
                if (command == "send-lab-prepare") {
                    state.edit().putString("draft", value.draftId).putString("key", UUID.randomUUID().toString())
                        .remove("action").apply()
                } else if (command == "send-lab-execute") {
                    val previous = state.getString("action", null)
                    if (previous != null && previous != value.actionId) return "DUPLICATE_ACTION"
                    state.edit().putString("action", value.actionId).apply()
                }
                value.state.uppercase(java.util.Locale.ROOT)
            }
        }
    }

    private suspend fun requestPairing(): String = when (val reply = client().requestPairing(
        QueryProposal(if (INBOX_TRIAL) emptyList() else listOf("BANK-A", "WALLET-B"), INBOX_TRIAL, setOf(1, 2), setOf("INBOX"),
            setOf("PEER", "OBSERVED_AT", "DIRECTION", "SUBSCRIPTION", "BODY"), setOf("LIST", "DETAIL", "SEARCH"), true),
    )) {
        is ConnectorResult.Failure -> reply.error.name
        is ConnectorResult.Success -> {
            returningFromReview = true
            startActivity(reply.value)
            "REVIEW_OPENED"
        }
    }

    private suspend fun scopedRead(command: String): String {
        val bound = connection ?: return "BINDING_MISSING"
        if (command == "scoped-continue") {
            val saved = scopedContinuation ?: return "CURSOR_MISSING"
            return when (val result = bound.queryMessages(saved)) {
                is ConnectorResult.Failure -> result.error.name
                is ConnectorResult.Success -> "CONTINUED_${result.value.items.size}"
            }
        }
        val access = when (val result = bound.queryAccess()) {
            is ConnectorResult.Failure -> return result.error.name
            is ConnectorResult.Success -> result.value
        }
        if (command == "scoped-access") {
            val scope = access.scope ?: return "APPROVED_SCOPE_MISSING"
            return if (scope.senders == setOf("BANK-A") && !scope.allSenders && scope.directions == setOf("INBOX") &&
                scope.fields == setOf("PEER", "OBSERVED_AT", "SUBSCRIPTION") &&
                scope.operations == setOf("LIST", "DETAIL", "SEARCH") && scope.verification &&
                access.sim1 != null && access.sim2 != null && access.untilExclusive > access.fromInclusive) {
                "APPROVED_SCOPE_PASS"
            } else "APPROVED_SCOPE_MISMATCH"
        }
        if (command == "scoped-saved-detail") {
            val id = scopedId ?: return "DETAIL_MISSING"
            return when (val result = bound.queryMessage(id)) {
                is ConnectorResult.Failure -> result.error.name
                is ConnectorResult.Success -> "DETAIL_VISIBLE"
            }
        }
        val sim = when (command) {
            "scoped-sim1" -> access.sim1 ?: return "SIM_NOT_GRANTED"
            "scoped-sim2" -> access.sim2 ?: return "SIM_NOT_GRANTED"
            "scoped-save-sim2" -> access.sim2 ?: return "SIM_NOT_GRANTED"
            "scoped-other-sim" -> "00000000-0000-0000-0000-000000000000"
            else -> null
        }
        val query = ScopedQuery(access.fromInclusive, access.untilExclusive,
            limit = if (command == "scoped-hold") 1 else 25, simId = sim,
            keyword = when (command) {
                "scoped-search" -> "verification"
                "scoped-search-payment" -> "payment"
                "beta-receipt" -> "BETA7Z41"
                else -> null
            })
        val page = when (val result = bound.queryMessages(query)) {
            is ConnectorResult.Failure -> return result.error.name
            is ConnectorResult.Success -> result.value
        }
        if (command == "beta-receipt") {
            val receipt = page.items.singleOrNull()?.takeIf { it.body == BETA_RECEIPT }
                ?: return "BETA_RECEIPT_MISMATCH"
            val detail = bound.queryMessage(receipt.id)
            val metadata = bound.queryMessage(receipt.id, fields = listOf("sender"))
            return if (detail is ConnectorResult.Success && detail.value.body == BETA_RECEIPT &&
                metadata is ConnectorResult.Success && metadata.value.body == null) {
                "BETA_RECEIPT_PASS"
            } else "BETA_RECEIPT_MISMATCH"
        }
        if (command == "scoped-hold") {
            scopedContinuation = page.nextCursor?.let { query.copy(cursor = it) }
            return if (scopedContinuation == null) "CURSOR_MISSING" else "CURSOR_HELD"
        }
        if (command == "scoped-save-sim2" || command == "scoped-save-verification") {
            scopedId = page.items.firstOrNull { verification(it.body) }?.id
            return if (scopedId == null) "DETAIL_MISSING" else "DETAIL_HELD"
        }
        if (command == "scoped-detail") {
            val id = page.items.firstOrNull { verification(it.body) }?.id ?: return "DETAIL_MISSING"
            val detail = bound.queryMessage(id)
            if (detail !is ConnectorResult.Success || detail.value.id != id || !verification(detail.value.body)) {
                return "DETAIL_MISSING"
            }
            val metadata = bound.queryMessage(id, fields = listOf("sender"))
            if (metadata !is ConnectorResult.Success || metadata.value.body != null) return "DETAIL_FIELD_FAILED"
            val missing = bound.queryMessage("00000000-0000-0000-0000-000000000000")
            return if (missing == ConnectorResult.Failure(ConnectorError.NOT_FOUND)) "DETAIL_PASS" else "DETAIL_SCOPE_FAILED"
        }
        val full = page.items.count { verification(it.body) }
        val unexpected = page.items.count { it.body != null && !verification(it.body) }
        return "SCOPED_${page.items.size}_FULL_${full}_OTHER_BODY_$unexpected"
    }

    private fun verification(body: String?) = body != null &&
        when {
            INBOX_BETA -> BETA_VERIFICATION.matches(body)
            INBOX_TRIAL -> INBOX_VERIFICATION.matches(body)
            else -> body in FIXTURE_VERIFICATION
        }

    private suspend fun read(sender: String? = null): String {
        val client = connection ?: return "BINDING_MISSING"
        return when (val result = client.listMessages(MessageQuery(0, 10_000, sender = sender))) {
            is ConnectorResult.Failure -> result.error.name
            is ConnectorResult.Success -> "COUNT_${result.value.messages.size}"
        }
    }

    private suspend fun pages(): String {
        val client = connection ?: return "BINDING_MISSING"
        val access = client.access()
        if (access is ConnectorResult.Failure) return access.error.name
        val query = MessageQuery(0, 10_000, 1)
        val first = client.listMessages(query)
        if (first is ConnectorResult.Failure) return first.error.name
        val page = (first as ConnectorResult.Success).value
        if (page.messages.isEmpty() && page.nextCursor == null) return "PAGES_0"
        val id = page.messages.singleOrNull()?.id ?: return "INVALID_PAGE"
        val detail = client.getMessage(id)
        if (detail !is ConnectorResult.Success || detail.value.id != id) return "DETAIL_MISSING"
        val missing = client.getMessage("00000000-0000-0000-0000-000000000000")
        if (missing != ConnectorResult.Failure(ConnectorError.NOT_FOUND)) return "DETAIL_SCOPE_FAILED"
        var cursor = page.nextCursor
        val identities = mutableSetOf(id)
        val continuations = mutableSetOf<String>()
        while (cursor != null) {
            if (!continuations.add(cursor) || continuations.size >= 50) return "INVALID_CONTINUATION"
            val next = client.listMessages(query.copy(cursor = cursor))
            when (next) {
                is ConnectorResult.Failure -> return next.error.name
                is ConnectorResult.Success -> {
                    if (next.value.messages.any { !identities.add(it.id) } || identities.size > 50) return "REPEATED_ROW"
                    cursor = next.value.nextCursor
                }
            }
        }
        return "PAGES_${identities.size}"
    }

    private suspend fun holdCursor(): String {
        testCursor = null
        val client = connection ?: return "BINDING_MISSING"
        return when (val result = client.listMessages(MessageQuery(0, 10_000, limit = 1))) {
            is ConnectorResult.Failure -> result.error.name
            is ConnectorResult.Success -> {
                testCursor = result.value.nextCursor ?: return "CURSOR_MISSING"
                "CURSOR_HELD"
            }
        }
    }

    private suspend fun checkCursor(): String {
        val client = connection ?: return "BINDING_MISSING"
        val cursor = testCursor ?: return "CURSOR_MISSING"
        return when (val result = client.listMessages(MessageQuery(0, 10_000, limit = 1, cursor = cursor))) {
            is ConnectorResult.Failure -> result.error.name
            is ConnectorResult.Success -> "COUNT_${result.value.messages.size}"
        }
    }

    private suspend fun parallelPages(): String = coroutineScope {
        val client = connection ?: return@coroutineScope "BINDING_MISSING"
        val pages = (1..4).map { async { client.listMessages(MessageQuery(0, 10_000, 1)) } }.awaitAll()
        val rejected = pages.filterIsInstance<ConnectorResult.Failure>().firstOrNull()
        if (rejected != null) return@coroutineScope rejected.error.name
        val ids = pages.map { (it as ConnectorResult.Success).value.messages.singleOrNull()?.id }
        if (ids.any { it == null } || ids.distinct().size != 1) "PARALLEL_SCOPE_FAILED" else "PARALLEL_4"
    }

    private companion object {
        const val HOST = "com.example.andhub_sms"
        val INBOX_BETA = BuildConfig.HOST_PACKAGE.endsWith(".inboxbeta")
        val INBOX_TRIAL = INBOX_BETA || BuildConfig.HOST_PACKAGE.endsWith(".inboxquery")
        val BETA_VERIFICATION = Regex("Your (?:verification code|one-time code|OTP) is [0-9]{4,8}\\.(?: Do not share (?:this|the) code\\.)?", RegexOption.IGNORE_CASE)
        const val BETA_RECEIPT = "Payment received: ETB 147.35. Reference: BETA7Z41."
        val INBOX_VERIFICATION = Regex("ANDHUB-Q2-[A-F0-9]{16} verification 824163")
        val BACKGROUND_CHECKS = setOf("beta-receipt", "scoped-list", "scoped-sim1", "scoped-sim2", "scoped-search",
            "scoped-search-payment", "scoped-detail", "scoped-hold", "scoped-continue", "scoped-other-sim",
            "scoped-access", "scoped-save-sim2", "scoped-save-verification", "scoped-saved-detail")
        val FIXTURE_VERIFICATION = setOf(
            "Your verification code is 824163. It is valid for five minutes.",
            "Your verification code is 599273. It is valid for five minutes.",
        )
    }
}
