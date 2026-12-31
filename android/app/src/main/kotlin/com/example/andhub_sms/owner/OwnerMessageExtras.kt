package com.example.andhub_sms.owner

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle

/** Foreground owner actions on SMS already visible through the owner inbox. */
internal class OwnerMessageExtras(
    private val activity: Activity,
    private val accessForAction: () -> (() -> Boolean),
) : OwnerMessageExtrasApi {
    override suspend fun copyText(text: String, sensitive: Boolean): Boolean {
        if (text.isEmpty() || text.length > MAX_CLIPBOARD_CHARS || !accessForAction()()) return false
        val clipboard = activity.getSystemService(ClipboardManager::class.java) ?: return false
        val clip = ClipData.newPlainText("AndHub SMS", text)
        if (sensitive) clip.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
        return try {
            clipboard.setPrimaryClip(clip)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    override suspend fun openTarget(kind: String, value: String): Boolean {
        if (!accessForAction()() || value.any { it.isISOControl() }) return false
        val intent = when (kind) {
            "phone" -> {
                if (!phone.matches(value)) return false
                val digits = value.filter { it in '0'..'9' }
                if (digits.length !in 5..20) return false
                val formatted = if (value.startsWith('+')) "+$digits" else digits
                Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", formatted, null))
            }
            "link" -> {
                if (value.length !in 1..2048 || value.any(Char::isWhitespace)) return false
                val uri = Uri.parse(value).normalizeScheme()
                if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank() || uri.encodedUserInfo != null) return false
                Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
            }
            else -> return false
        }
        return try {
            activity.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private companion object {
        const val MAX_CLIPBOARD_CHARS = 250_000
        val phone = Regex("\\+?[0-9 ()\\-]{5,32}")
    }
}
