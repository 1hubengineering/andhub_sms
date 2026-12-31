package org.andhub.samples.expenses

import org.andhub.sms.core.expenses.ExpenseReceiptParser
import org.andhub.sms.core.expenses.ReceiptDirection
import org.andhub.sms.core.expenses.ReceiptRule

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.util.AtomicFile
import android.view.WindowManager
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.andhub.samples.BuildConfig
import org.andhub.sms.sdk.AndHubClient
import org.andhub.sms.sdk.AndHubConnection
import org.andhub.sms.sdk.ConnectorInstall
import org.andhub.sms.sdk.QueryAccess
import org.andhub.sms.sdk.QueryProposal
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class ExpensesActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client by lazy {
        AndHubClient(this, ConnectorInstall(
            ComponentName(BuildConfig.HOST_PACKAGE, "com.example.andhub_sms.ipc.SyntheticSmsService"),
            BuildConfig.HOST_SIGNER,
        ))
    }
    private val rules by lazy { ExpenseRuleStore(this) }
    private lateinit var view: ExpensesView
    private var connection: AndHubConnection? = null
    private var activeAudit: ActiveAudit? = null
    private var selectedRange: ExpenseDateRange? = null
    private var work: Job? = null
    private var accessWatch: Job? = null
    private var visible = false
    private var showConnectionPrompt = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        view = ExpensesView(this, ::requestPairing, ::refresh, ::addParser)
        setContentView(view.root)
        if (savedInstanceState == null) readLaunchIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readLaunchIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        visible = true
        if (showConnectionPrompt) {
            showConnectionPrompt = false
            view.showMessage("Choose which messages Expenses can read in AndHub.")
        } else {
            startRefresh()
        }
    }

    private fun readLaunchIntent(intent: Intent?) {
        // External launches can show the connection prompt. The owner's button starts the SDK request.
        showConnectionPrompt = try {
            intent?.getBooleanExtra(CONNECT_TO_ANDHUB, false) == true
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun watchAccess() {
        if (!visible || activeAudit == null) return
        accessWatch = scope.launch {
            while (true) {
                delay(ACCESS_CHECK_INTERVAL)
                val audit = activeAudit ?: return@launch
                val bound = connection ?: return@launch
                try {
                    if (ExpensesAuditReader(bound).access() != audit.access) {
                        startRefresh()
                        return@launch
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: ExpensesReadFailure) {
                    fail(failure.displayMessage)
                    return@launch
                } catch (_: RuntimeException) {
                    fail("Expenses could not verify the AndHub grant. Read the approved messages again.")
                    return@launch
                }
            }
        }
    }

    override fun onPause() {
        visible = false
        work?.cancel()
        work = null
        accessWatch?.cancel()
        accessWatch = null
        clearAudit()
        view.showLoading()
        disconnect()
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun requestPairing() = runWork {
        clearAudit()
        view.showLoading()
        disconnect()
        val review = client.requestPairing(QueryProposal(
            senders = emptyList(),
            allSenders = true,
            slots = setOf(1, 2),
            directions = setOf("INBOX"),
            fields = setOf("PEER", "OBSERVED_AT", "BODY"),
            operations = setOf("LIST"),
            verification = false,
        )).valueOrReport()
        startActivity(review)
    }

    private fun refresh(fromInclusive: Long?, untilExclusive: Long?) {
        if (work?.isActive == true) return
        selectedRange = if (fromInclusive != null && untilExclusive != null && fromInclusive < untilExclusive) {
            ExpenseDateRange(fromInclusive, untilExclusive)
        } else null
        startRefresh()
    }

    private fun startRefresh() = runWork { loadAudit() }

    private suspend fun loadAudit() {
        clearAudit()
        view.showLoading()
        val reader = reader()
        val savedRules = withContext(Dispatchers.IO) { rules.read() }
        var access = reader.access()
        for (attempt in 1..2) {
            val range = reader.rangeFor(access, selectedRange)
            val snapshot = try {
                reader.audit(access, range, savedRules)
            } catch (failure: ExpensesReadFailure) {
                if (attempt == 2) throw failure
                val live = reader.access()
                if (live == access) throw failure
                access = live
                continue
            }
            activeAudit = ActiveAudit(access, range, snapshot.review.map { it.id }.toSet())
            view.show(snapshot)
            return
        }
    }

    private fun addParser(id: String) = runWork {
        val audit = activeAudit ?: return@runWork
        if (id !in audit.reviewIds) return@runWork
        val receipt = reader().receipt(audit.access, audit.range, id)
        val body = requireNotNull(receipt.body)
        val sender = requireNotNull(receipt.sender)
        view.showParserDialog(
            sender, body,
            { rule -> ExpenseReceiptParser.preview(rule, sender, body) },
            { rule -> saveParser(audit, rule, sender, body) },
        )
    }

    private fun saveParser(audit: ActiveAudit, rule: ReceiptRule, sender: String, body: String) = runWork {
        if (activeAudit !== audit || ExpenseReceiptParser.preview(rule, sender, body) == null) return@runWork
        reader().verifyAccess(audit.access)
        withContext(Dispatchers.IO) { rules.save(rule) }
        loadAudit()
    }

    private suspend fun reader(): ExpensesAuditReader {
        connection?.takeIf { it.isConnected }?.let { return ExpensesAuditReader(it) }
        disconnect()
        val connected = client.connect(major = 1, minMinor = 1, maxMinor = 1).valueOrReport()
        connection = connected
        return ExpensesAuditReader(connected)
    }

    private fun disconnect() {
        connection?.close()
        connection = null
    }

    private fun clearAudit() {
        view.closeParserDialog()
        activeAudit = null
    }

    private fun runWork(action: suspend () -> Unit) {
        if (!visible || work?.isActive == true) return
        accessWatch?.cancel()
        accessWatch = null
        work = scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ExpensesReadFailure) {
                fail(failure.displayMessage)
            } catch (_: RuntimeException) {
                fail("Expenses could not finish the audit. Read the approved messages again.")
            } finally {
                watchAccess()
            }
        }
    }

    private fun fail(message: String) {
        clearAudit()
        disconnect()
        view.showMessage(message)
    }

    private class ActiveAudit(
        val access: QueryAccess,
        val range: ExpenseDateRange,
        val reviewIds: Set<String>,
    )

    private companion object {
        const val ACCESS_CHECK_INTERVAL = 1_500L
        const val CONNECT_TO_ANDHUB = "org.andhub.samples.expenses.extra.CONNECT_TO_ANDHUB"
    }
}

private class ExpenseRuleStore(activity: Activity) {
    private val storage = AtomicFile(File(activity.noBackupFilesDir, "expense-parser-rules-v1.json"))

    fun read(): List<ReceiptRule> {
        val saved = try {
            storage.openRead().use { stream ->
                if (stream.channel.size() > MAX_RULE_STORAGE) return emptyList()
                stream.bufferedReader(Charsets.UTF_8).readText()
            }
        } catch (_: FileNotFoundException) {
            return emptyList()
        } catch (_: IOException) {
            throw ExpensesReadFailure("Expenses could not read the saved parser rules.")
        }
        return try {
            val items = JSONArray(saved)
            if (items.length() > MAX_RULES) return emptyList()
            (0 until items.length()).mapNotNull { index ->
                val item = items.getJSONObject(index)
                val direction = ReceiptDirection.entries.firstOrNull { it.name == item.getString("direction") }
                    ?: return@mapNotNull null
                ReceiptRule(
                    item.getString("sender"), item.getString("prefix"), item.getString("suffix"),
                    item.getString("currency"), direction,
                ).takeIf(ExpenseReceiptParser::validateRule)
            }
        } catch (_: JSONException) {
            emptyList()
        }
    }

    fun save(rule: ReceiptRule) {
        if (!ExpenseReceiptParser.validateRule(rule)) throw ExpensesReadFailure("This parser rule is invalid.")
        val existing = read()
        if (rule in existing) return
        if (existing.size >= MAX_RULES) throw ExpensesReadFailure("Expenses has reached its saved parser limit.")
        val definitions = JSONArray()
        for (definition in existing + rule) {
            definitions.put(JSONObject().apply {
                put("sender", definition.sender)
                put("prefix", definition.prefix)
                put("suffix", definition.suffix)
                put("currency", definition.currency)
                put("direction", definition.direction.name)
            })
        }
        val bytes = definitions.toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_RULE_STORAGE) throw ExpensesReadFailure("Expenses has reached its saved parser limit.")
        try {
            val output = storage.startWrite()
            try {
                output.write(bytes)
                storage.finishWrite(output)
            } catch (failure: IOException) {
                storage.failWrite(output)
                throw failure
            }
        } catch (_: IOException) {
            throw ExpensesReadFailure("Expenses could not save the parser on this phone.")
        }
    }

    private companion object {
        const val MAX_RULES = 32
        const val MAX_RULE_STORAGE = 32_768
    }
}
