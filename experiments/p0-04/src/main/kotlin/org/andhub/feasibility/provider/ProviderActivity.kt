package org.andhub.feasibility.provider

import android.Manifest
import android.app.Activity
import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Telephony.Sms
import android.util.Log
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

private const val TAG = "AndHubProviderLab"
private const val MARKER = "ANDHUB-P004-C9D62F"
private const val PHYSICAL_FIXTURE = "ANDHUB-P004-R3-9D71"
private const val LIMIT = 2

// These are manufactured test vectors. The provider cannot return a real inbox row
// unless its body exactly equals one of this experiment's known synthetic values.
private enum class Fixture(val body: String, val eligible: Boolean = true) {
    A("$MARKER-A"),
    B("$MARKER-B-SEARCH"),
    C("$MARKER-C"),
    PROTECTED("$MARKER-PROTECTED", eligible = false),
}

private data class Key(val date: Long, val id: Long) {
    init {
        require(date >= 0 && id > 0)
    }
}

private val descendingKey = compareByDescending<Key> { it.date }.thenByDescending { it.id }
private data class Row(val key: Key, val fixture: Fixture, val subscriptionKnown: Boolean?)
private data class Page(val rows: List<Row>, val next: Key?)

class ProviderActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var output: TextView
    private lateinit var check: Button
    private var physicalWindowStart = 0L

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        physicalWindowStart = savedInstanceState?.getLong("physicalWindowStart") ?: 0L
        output = TextView(this)
        check = Button(this).apply {
            text = "Verify fixtures"
            setOnClickListener { verify() }
        }
        val request = Button(this).apply {
            text = "Request fixture read permission"
            setOnClickListener {
                requestPermissions(arrayOf(Manifest.permission.READ_SMS), 1)
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setOnApplyWindowInsetsListener { view, insets ->
                val top = if (Build.VERSION.SDK_INT >= 30)
                    insets.getInsets(WindowInsets.Type.systemBars()).top else insets.systemWindowInsetTop
                view.setPadding(0, top, 0, 0)
                insets
            }
            addView(request)
            addView(check)
            addView(Button(context).apply {
                text = "Arm physical fixture check"
                setOnClickListener {
                    physicalWindowStart = System.currentTimeMillis()
                    report("P004_PHYSICAL_READY")
                }
            })
            addView(Button(context).apply {
                text = "Verify physical fixture"
                setOnClickListener {
                    val from = physicalWindowStart
                    if (from == 0L) report("P004_PHYSICAL_NOT_ARMED")
                    else verify { measurePhysical(contentResolver, from) }
                }
            })
            addView(output)
        })
        if (intent.getBooleanExtra("run", false)) verify()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra("run", false)) verify()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("physicalWindowStart", physicalWindowStart)
    }

    private fun verify(work: () -> String = { measure(contentResolver) }) {
        if (!check.isEnabled) return
        if (checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            report("P004_DENIED query_skipped")
            return
        }
        check.isEnabled = false
        worker.execute {
            val result = try {
                work()
            } catch (_: SecurityException) {
                "P004_DENIED provider_denied"
            } catch (_: IllegalStateException) {
                "P004_FAIL fixture_or_contract_check"
            } catch (_: IllegalArgumentException) {
                "P004_FAIL provider_arguments"
            }
            runOnUiThread {
                if (!isDestroyed) {
                    report(result)
                    check.isEnabled = true
                }
            }
        }
    }

    private fun report(result: String) {
        output.text = result
        Log.i(TAG, result)
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}

private fun measurePhysical(resolver: ContentResolver, from: Long): String {
    val start = SystemClock.elapsedRealtimeNanos()
    val args = arrayOf(PHYSICAL_FIXTURE, from.toString())
    val selection = "${Sms.BODY} = ? AND ${Sms.DATE} >= ?"
    val cursor = try {
        resolver.query(Sms.Inbox.CONTENT_URI, arrayOf(Sms.BODY, Sms.SUBSCRIPTION_ID), selection, args, null)
    } catch (_: IllegalArgumentException) {
        resolver.query(Sms.Inbox.CONTENT_URI, arrayOf(Sms.BODY), selection, args, null)
    } ?: return "P004_PHYSICAL_UNAVAILABLE"
    cursor.use {
        if (!it.moveToFirst()) return "P004_PHYSICAL_ABSENT"
        check(it.getString(it.getColumnIndexOrThrow(Sms.BODY)) == PHYSICAL_FIXTURE)
        val column = it.getColumnIndex(Sms.SUBSCRIPTION_ID)
        val known = column >= 0 && !it.isNull(column) && it.getInt(column) >= 0
        if (it.moveToNext()) return "P004_PHYSICAL_DUPLICATE"
        val elapsed = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000
        return "P004_PHYSICAL_PASS body_match=1 subscription_known=${if (known) 1 else 0} query_ms=$elapsed"
    }
}

private fun measure(resolver: ContentResolver): String {
    val start = SystemClock.elapsedRealtimeNanos()
    val samples = LongArray(12)
    var knownSubscriptions = 0
    for (n in samples.indices) {
        val started = SystemClock.elapsedRealtimeNanos()
        val first = readPage(resolver)
        val second = readPage(resolver, checkNotNull(first.next))
        val rows = first.rows + second.rows
        check(second.next == null)
        check(rows.map(Row::fixture).toSet() == setOf(Fixture.A, Fixture.B, Fixture.C))
        check(rows.size == 3)
        check(rows.zipWithNext().all { (a, b) -> descendingKey.compare(a.key, b.key) < 0 })
        check(rows.none { it.fixture == Fixture.PROTECTED })
        knownSubscriptions = rows.count { it.subscriptionKnown == true }
        samples[n] = (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000
    }
    val search = readPage(resolver, search = "SEARCH", includeSubscription = false)
    check(search.rows.single().fixture == Fixture.B)
    check(search.rows.single().subscriptionKnown == null)
    check(runCatching { Key(0, 0) }.exceptionOrNull() is IllegalArgumentException)
    val volumeCount = verifySyntheticVolume()
    val totalMs = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000
    val ordered = samples.sorted()
    return "P004_PASS body_matches=3 protected_excluded=1 pages=2 search=1 " +
        "optional_subscription=1 known_subscription_rows=$knownSubscriptions " +
        "synthetic_model_rows=$volumeCount query_samples=${samples.size} " +
        "query_median_ms=${ordered[samples.size / 2]} query_max_ms=${ordered.last()} total_ms=$totalMs"
}

private fun readPage(
    resolver: ContentResolver,
    after: Key? = null,
    search: String? = null,
    includeSubscription: Boolean = true,
): Page {
    val projected = mutableListOf(Sms._ID, Sms.DATE, Sms.BODY, Sms.TYPE)
    if (includeSubscription) projected += Sms.SUBSCRIPTION_ID

    val arguments = Fixture.entries.map { it.body }.toMutableList()
    val clauses = mutableListOf("${Sms.BODY} IN (${arguments.joinToString(",") { "?" }})")
    if (search != null) {
        clauses += "${Sms.BODY} LIKE ?"
        arguments += "%$search%"
    }
    if (after != null) {
        clauses += "(${Sms.DATE} < ? OR (${Sms.DATE} = ? AND ${Sms._ID} < ?))"
        arguments += listOf(after.date.toString(), after.date.toString(), after.id.toString())
    }
    val cursor = checkNotNull(resolver.query(
        Sms.Inbox.CONTENT_URI,
        projected.toTypedArray(),
        clauses.joinToString(" AND "),
        arguments.toTypedArray(),
        "${Sms.DATE} DESC, ${Sms._ID} DESC",
    ))
    return cursor.use {
        val subscription = it.getColumnIndex(Sms.SUBSCRIPTION_ID)
        val rows = mutableListOf<Row>()
        var last: Key? = null
        repeat(LIMIT) {
            if (!cursor.moveToNext()) return@use Page(rows, null)
            val key = Key(cursor.getLong(1), cursor.getLong(0))
            check(cursor.getInt(3) == Sms.MESSAGE_TYPE_INBOX)
            val body = cursor.getString(2)
            val entry = Fixture.entries.singleOrNull { fixture -> fixture.body == body }
            if (entry?.eligible == true) {
                val known = if (subscription < 0 || cursor.isNull(subscription)) null
                    else cursor.getLong(subscription) >= 0
                rows += Row(key, entry, known)
            }
            last = key
        }
        Page(rows, if (cursor.moveToNext()) last else null)
    }
}

private fun verifySyntheticVolume(): Int {
    val total = 100_000
    val size = 128
    val model = List(total) {
        val id = (total - it).toLong()
        Key(date = id / 4, id = id)
    }
    var anchor: Key? = null
    var observed = 0
    while (observed < total) {
        val offset = anchor?.let { model.binarySearch(it, descendingKey) + 1 } ?: 0
        val page = model.subList(offset, minOf(offset + size, total))
        check(page.isNotEmpty())
        for (key in page) {
            check(anchor?.let { descendingKey.compare(it, key) < 0 } ?: true)
            observed++
            anchor = key
        }
    }
    check(model.binarySearch(checkNotNull(anchor), descendingKey) + 1 == total)
    return observed
}
