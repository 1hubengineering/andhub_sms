package com.example.andhub_sms.owner

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import org.json.JSONArray
import org.json.JSONObject

internal const val INBOX_PAGE_SIZE = 25

internal data class InboxMessageRef(val receivedAt: Long, val rowId: Long) {
    val valid: Boolean get() = receivedAt >= 0 && rowId > 0
    fun toWire() = OwnerSmsInboxCursor(receivedAt, rowId)
}

internal fun OwnerSmsInboxCursor.toRef() = InboxMessageRef(receivedAt, rowId)

internal data class InboxOrganization(
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val labels: Set<String> = emptySet(),
) {
    val empty: Boolean get() = !pinned && !archived && labels.isEmpty()
}

internal object InboxOrganizationStore {
    private const val MAX_MESSAGES = 128
    private const val MAX_LABELS = 32
    private const val MAX_LABELS_PER_MESSAGE = 8
    private const val MAX_LABEL_LENGTH = 32

    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "owner-inbox-v1.json"))

    @Synchronized
    fun snapshot(context: Context): Map<InboxMessageRef, InboxOrganization> = read(file(context))

    @Synchronized
    fun edit(
        context: Context,
        selected: Set<InboxMessageRef>,
        action: OwnerSmsInboxAction,
        label: String?,
        liveRefs: (Set<InboxMessageRef>) -> Set<InboxMessageRef>?,
        authorized: () -> Boolean,
    ): Boolean {
        if (selected.isEmpty() || selected.size > INBOX_PAGE_SIZE || selected.any { !it.valid }) return false
        val labelAction = action == OwnerSmsInboxAction.ADD_LABEL || action == OwnerSmsInboxAction.REMOVE_LABEL
        if (labelAction != (label != null) || label?.let { !validLabel(it) } == true) return false
        val file = file(context)
        val items = read(file).toMutableMap()
        val live = liveRefs(items.keys + selected) ?: return false
        if (!live.containsAll(selected)) return false
        items.keys.retainAll(live)
        val normalizedLabel = label?.let { name ->
            items.values.asSequence().flatMap { it.labels.asSequence() }
                .firstOrNull { it.equals(name, ignoreCase = true) } ?: name
        }
        for (ref in selected) {
            val item = items[ref] ?: InboxOrganization()
            val updated = when (action) {
                OwnerSmsInboxAction.PIN -> item.copy(pinned = true)
                OwnerSmsInboxAction.UNPIN -> item.copy(pinned = false)
                OwnerSmsInboxAction.ARCHIVE -> item.copy(archived = true)
                OwnerSmsInboxAction.RESTORE -> item.copy(archived = false)
                OwnerSmsInboxAction.ADD_LABEL -> item.copy(labels = item.labels + requireNotNull(normalizedLabel))
                OwnerSmsInboxAction.REMOVE_LABEL -> item.copy(labels = item.labels - requireNotNull(normalizedLabel))
            }
            if (updated.empty) items.remove(ref) else items[ref] = updated
        }
        if (!withinLimits(items)) return false
        return write(file, items, authorized)
    }

    @Synchronized
    fun discard(context: Context, refs: Set<InboxMessageRef>) {
        val file = file(context)
        val items = read(file)
        if (refs.any(items::containsKey)) write(file, items - refs) { true }
    }

    private fun write(
        file: AtomicFile,
        items: Map<InboxMessageRef, InboxOrganization>,
        authorized: () -> Boolean,
    ): Boolean {
        val rows = JSONArray()
        items.forEach { (ref, item) ->
            rows.put(JSONObject().put("id", ref.rowId).put("date", ref.receivedAt)
                .put("pinned", item.pinned).put("archived", item.archived).put("labels", JSONArray(item.labels)))
        }
        val bytes = JSONObject().put("version", 1).put("rows", rows).toString().toByteArray(Charsets.UTF_8)
        if (!authorized()) return false
        val output = file.startWrite()
        try {
            output.write(bytes)
            if (!authorized()) {
                file.failWrite(output)
                return false
            }
            file.finishWrite(output)
        } catch (failure: Exception) {
            file.failWrite(output)
            throw failure
        }
        // AtomicFile reports some finish failures through Android logging. Verify the committed state.
        return read(file) == items
    }

    private fun read(file: AtomicFile): Map<InboxMessageRef, InboxOrganization> {
        val json = try {
            JSONObject(file.readFully().toString(Charsets.UTF_8))
        } catch (missing: FileNotFoundException) {
            if (file.baseFile.exists()) throw missing
            return emptyMap()
        }
        check(json.getInt("version") == 1)
        val rows = json.getJSONArray("rows")
        check(rows.length() <= MAX_MESSAGES)
        return buildMap {
            for (index in 0 until rows.length()) {
                val row = rows.getJSONObject(index)
                val ref = InboxMessageRef(row.getLong("date"), row.getLong("id"))
                val labels = row.getJSONArray("labels")
                check(ref.valid && labels.length() <= MAX_LABELS_PER_MESSAGE)
                val names = (0 until labels.length()).map(labels::getString).toSet()
                check(names.all(::validLabel))
                val item = InboxOrganization(row.getBoolean("pinned"), row.getBoolean("archived"), names)
                check(!item.empty && put(ref, item) == null)
            }
        }.also { check(withinLimits(it)) }
    }

    private fun validLabel(label: String) =
        label.length in 1..MAX_LABEL_LENGTH && label == label.trim() && label.none(Char::isISOControl)

    private fun withinLimits(items: Map<InboxMessageRef, InboxOrganization>) = items.size <= MAX_MESSAGES &&
        items.values.all { it.labels.size <= MAX_LABELS_PER_MESSAGE } &&
        items.values.flatMap { it.labels }.toSet().size <= MAX_LABELS
}
