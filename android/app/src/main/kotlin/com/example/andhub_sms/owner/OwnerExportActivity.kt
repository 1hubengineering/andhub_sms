package com.example.andhub_sms.owner

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle
import android.provider.DocumentsContract
import android.view.WindowManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.andhub.sms.core.sms.OwnerSmsExport
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

/** Activity-local owner search state. Only the explicitly started save survives the picker. */
internal class OwnerExportActivity(
    private val activity: Activity,
    private val ownerAvailable: () -> Boolean,
) : OwnerExportApi {
    @Volatile private var generation = 0L
    private var previewRevision = 0L
    private var nextSaveRequest = 1600
    private var search: Search? = null
    private var snapshot: List<OwnerExportSearch.Match> = emptyList()
    private var review: Review? = null
    @Volatile private var pendingSave: PendingSave? = null

    private class Search {
        @Volatile var progress = OwnerExportProgress(0L, 0L)
        var job: Job? = null
    }

    private data class Review(
        val allMatches: Boolean,
        val keys: Set<String>,
        val includeText: Boolean,
        val rows: List<OwnerExportSearch.Match>,
    )

    private class PendingSave(val requestCode: Int) {
        val result = CompletableDeferred<Uri?>()
        var uri: Uri? = null
    }

    private enum class Format(val extension: String, val mimeType: String) {
        JSON("json", "application/json"),
        CSV("csv", "text/csv"),
        XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    }

    override suspend fun searchOwnerExport(query: OwnerExportQuery): OwnerExportSearchResult? = coroutineScope {
        if (!ownerAvailable() || pendingSave != null) return@coroutineScope null
        clearReview()
        val revision = generation
        val allowed = { generation == revision && ownerAvailable() }
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val run = Search()
        search = run
        val worker = async(Dispatchers.IO) {
            OwnerExportSearch.query(activity.applicationContext, query, allowed) { scanned, matched ->
                run.progress = OwnerExportProgress(scanned, matched)
            }
        }
        run.job = worker
        try {
            val result = worker.await() ?: return@coroutineScope null
            if (!allowed()) return@coroutineScope null
            snapshot = result.matches
            OwnerExportSearchResult(snapshot.size.toLong(), result.omittedOversized, result.labels)
        } catch (error: CancellationException) {
            if (generation == revision) throw error
            null
        } finally {
            if (search === run) search = null
        }
    }

    override fun ownerExportProgress(): OwnerExportProgress? = search?.progress?.takeIf { ownerAvailable() }

    override suspend fun pageOwnerExport(offset: Long): List<OwnerExportRow>? {
        if (!ownerAvailable() || pendingSave != null || offset < 0 || offset >= snapshot.size) return null
        val start = offset.toInt()
        val rows = snapshot.subList(start, start + minOf(PAGE_SIZE, snapshot.size - start))
        val revision = generation
        val allowed = { generation == revision && ownerAvailable() }
        val loaded = withContext(Dispatchers.IO) {
            OwnerExportSearch.readMatches(activity, rows, allowed, bodyLimit = CARD_TEXT_CHARS)
        }
        if (!allowed()) return null
        return loaded ?: throw sourceChanged()
    }

    override suspend fun previewOwnerExport(selection: OwnerExportSelection, includeText: Boolean): OwnerExportPreview? {
        review = null
        val preview = ++previewRevision
        if (!ownerAvailable() || pendingSave != null || selection.keys.size > snapshot.size) return null
        val keys = selection.keys.toSet()
        if (keys.size != selection.keys.size) return null
        val current = snapshot
        val revision = generation
        val allowed = { generation == revision && ownerAvailable() }
        val projection = try {
            withContext(Dispatchers.IO) {
                val rows = if (selection.allMatches && keys.isEmpty()) current else
                    current.filter { (it.key in keys) != selection.allMatches }
                val matchedKeys = if (selection.allMatches) current.size - rows.size else rows.size
                if (rows.isEmpty() || matchedKeys != keys.size || !allowed()) return@withContext null
                val sample = ArrayList<OwnerSmsExport.Row>(minOf(PREVIEW_ROWS, rows.size))
                var previewChars = 2 // Opening and closing array brackets.
                for (row in exportRows(rows.take(PREVIEW_ROWS), includeText, allowed)) {
                    val rowChars = OwnerSmsExport.json(listOf(row), includeText).length - 2
                    if (previewChars + rowChars > MAX_PREVIEW_CHARS) break
                    sample.add(row)
                    previewChars += rowChars
                }
                rows to OwnerExportPreview(OwnerSmsExport.json(sample, includeText), sample.size.toLong())
            }
        } catch (_: SourceChanged) {
            if (!allowed() || previewRevision != preview) return null
            throw sourceChanged()
        } catch (_: IOException) {
            return null
        }
        if (!allowed() || previewRevision != preview) return null
        val (rows, result) = projection ?: return null
        review = Review(selection.allMatches, keys, includeText, rows)
        return result
    }

    override suspend fun copyOwnerExport(selection: OwnerExportSelection, includeText: Boolean): Boolean {
        val approved = reviewed(selection, includeText) ?: return false
        val revision = generation
        val allowed = { generation == revision && ownerAvailable() }
        val json = try {
            withContext(Dispatchers.IO) {
                val buffer = ClipboardBuffer()
                OwnerSmsExport.write("json", exportRows(approved.rows, includeText, allowed), includeText, buffer)
                buffer.text()
            }
        } catch (_: ClipboardLimit) {
            if (!allowed() || review !== approved) return false
            throw FlutterError("export_too_large", "This selection is too large to copy. Save it as a JSON file instead.")
        } catch (_: SourceChanged) {
            if (!allowed() || review !== approved) return false
            throw sourceChanged()
        } catch (_: IOException) {
            return false
        }
        if (!allowed() || review !== approved) return false
        val clipboard = activity.getSystemService(ClipboardManager::class.java) ?: return false
        val clip = ClipData.newPlainText("AndHub SMS export", json)
        clip.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
        return try {
            clipboard.setPrimaryClip(clip)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    @Suppress("DEPRECATION")
    override suspend fun saveOwnerExport(format: String, selection: OwnerExportSelection, includeText: Boolean): Boolean {
        val approved = reviewed(selection, includeText) ?: return false
        val fileFormat = Format.entries.firstOrNull { it.extension == format } ?: return false
        val pending = PendingSave(nextSaveRequest)
        nextSaveRequest = if (nextSaveRequest == 8191) 1600 else nextSaveRequest + 1
        pendingSave = pending
        return try {
            val picker = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = fileFormat.mimeType
                putExtra(Intent.EXTRA_TITLE, "andhub-sms.${fileFormat.extension}")
                putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            }
            activity.startActivityForResult(picker, pending.requestCode)
            val destination = withTimeoutOrNull(SAVE_TIMEOUT_MILLIS) { pending.result.await() } ?: return false
            val writeRevision = generation
            val allowed = { pendingSave === pending && generation == writeRevision && ownerAvailable() }
            withContext(Dispatchers.IO) {
                writeDocument(destination, fileFormat, approved, allowed)
            }
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        } finally {
            if (pendingSave === pending) pendingSave = null
        }
    }

    private fun writeDocument(destination: Uri, format: Format, approved: Review, allowed: () -> Boolean): Boolean {
        var complete = false
        try {
            if (!allowed()) return false
            val output = activity.contentResolver.openOutputStream(destination, "wt") ?: return false
            output.use { stream ->
                val guarded = object : OutputStream() {
                    override fun write(value: Int) {
                        if (!allowed()) throw IOException("Owner SMS access unavailable")
                        stream.write(value)
                    }

                    override fun write(buffer: ByteArray, offset: Int, length: Int) {
                        if (!allowed()) throw IOException("Owner SMS access unavailable")
                        stream.write(buffer, offset, length)
                    }
                }
                val bodyColumns = if (format == Format.XLSX && approved.includeText) {
                    approved.rows.maxOf { it.bodyColumnCount }
                } else 1
                OwnerSmsExport.write(
                    format.extension,
                    exportRows(approved.rows, approved.includeText, allowed),
                    approved.includeText,
                    guarded,
                    bodyColumns = bodyColumns,
                )
            }
            complete = true
            return true
        } catch (_: SourceChanged) {
            if (allowed()) throw sourceChanged()
            return false
        } catch (_: IOException) {
            return false
        } catch (_: SecurityException) {
            return false
        } catch (_: IllegalArgumentException) {
            return false
        } finally {
            if (!complete && !removeIncompleteDocument(destination)) {
                throw FlutterError("export_incomplete", "The save was interrupted. A partial file may remain at the selected destination.")
            }
        }
    }

    // ACTION_CREATE_DOCUMENT gives this request a new document. Delete only that document on failure.
    private fun removeIncompleteDocument(destination: Uri): Boolean = try {
        DocumentsContract.isDocumentUri(activity, destination) &&
            DocumentsContract.deleteDocument(activity.contentResolver, destination)
    } catch (_: Exception) {
        false
    }

    private fun exportRows(
        selection: List<OwnerExportSearch.Match>,
        includeText: Boolean,
        allowed: () -> Boolean,
    ): Sequence<OwnerSmsExport.Row> = sequence {
        for (matches in selection.asSequence().chunked(RELOAD_BATCH)) {
            if (!allowed()) throw IOException("Owner SMS access unavailable")
            val rows = if (includeText) OwnerExportSearch.readMatches(activity, matches, allowed)
                else OwnerExportSearch.readMatches(activity, matches, allowed, bodyLimit = 0)
            if (rows == null) throw SourceChanged()
            for (row in rows) {
                if (!allowed()) throw IOException("Owner SMS access unavailable")
                yield(OwnerSmsExport.Row(row.address, row.timestampMillis, row.direction, row.simId, row.body))
            }
        }
    }

    private class SourceChanged : IOException()

    private fun sourceChanged() = FlutterError("source_changed", "Messages changed. Run the search again before exporting.")

    private class ClipboardLimit : IOException()

    private class ClipboardBuffer : OutputStream() {
        private val bytes = ByteArrayOutputStream()

        override fun write(value: Int) {
            if (bytes.size() >= MAX_CLIPBOARD_BYTES) throw ClipboardLimit()
            bytes.write(value)
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            if (length > MAX_CLIPBOARD_BYTES - bytes.size()) throw ClipboardLimit()
            bytes.write(buffer, offset, length)
        }

        fun text(): String = bytes.toString(Charsets.UTF_8.name()).also {
            if (it.length > MAX_CLIPBOARD_CHARS) throw ClipboardLimit()
        }
    }

    override fun clearOwnerExport() {
        clearReview()
        pendingSave?.result?.complete(null)
        pendingSave = null
    }

    fun clearReview() {
        generation++
        search?.job?.cancel()
        search = null
        snapshot = emptyList()
        review = null
    }

    fun onOwnerFocused() {
        val save = pendingSave ?: return
        val destination = save.uri ?: return
        save.result.complete(destination)
    }

    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val save = pendingSave ?: return
        if (requestCode != save.requestCode) return
        val uri = data?.data?.takeIf { it.scheme == "content" }
        if (resultCode != Activity.RESULT_OK || uri == null) save.result.complete(null)
        else {
            save.uri = uri
            if (ownerAvailable()) onOwnerFocused()
        }
    }

    private fun reviewed(selection: OwnerExportSelection, includeText: Boolean): Review? {
        val approved = review ?: return null
        return approved.takeIf {
            pendingSave == null && ownerAvailable() && includeText == it.includeText &&
                selection.allMatches == it.allMatches && selection.keys.size == it.keys.size && selection.keys.toSet() == it.keys
        }
    }

    private companion object {
        const val PAGE_SIZE = 10
        const val CARD_TEXT_CHARS = 512
        const val PREVIEW_ROWS = 40
        const val RELOAD_BATCH = 16
        const val SAVE_TIMEOUT_MILLIS = 120_000L
        const val MAX_PREVIEW_CHARS = 96_000
        const val MAX_CLIPBOARD_BYTES = 500_000
        const val MAX_CLIPBOARD_CHARS = 250_000
    }
}
