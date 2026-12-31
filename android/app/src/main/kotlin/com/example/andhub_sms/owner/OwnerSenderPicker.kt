package com.example.andhub_sms.owner

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Data
import com.example.andhub_sms.MainActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.andhub.sms.core.access.QueryGrant
import org.andhub.sms.core.access.SyntheticAccess

/** Only the owner activity can open the directory. Names and provider IDs never reach grant storage. */
internal class OwnerSenderPicker(
    private val activity: MainActivity,
    private val access: SyntheticAccess,
) : OwnerSenderPickerApi {
    private val resolver get() = activity.contentResolver
    private var permissionResult: CompletableDeferred<Boolean>? = null
    private var pickerResult: CompletableDeferred<Uri?>? = null

    override fun normalize(address: String): String? = access.queryPeer(address.trim())?.address()

    override suspend fun pickSystemContacts(): List<SenderAddress>? {
        if (Build.VERSION.SDK_INT < 37) return null
        val uri = try {
            withContext(Dispatchers.Main.immediate) {
                requireOwner()
                if (pickerResult != null) return@withContext null
                val result = CompletableDeferred<Uri?>()
                pickerResult = result
                try {
                    val intent = Intent(PICK_CONTACTS).apply {
                        putExtra(USE_SYSTEM_PICKER, true)
                        putStringArrayListExtra(REQUESTED_FIELDS, arrayListOf(Phone.CONTENT_ITEM_TYPE))
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        putExtra(SELECTION_LIMIT, QueryGrant.maxSenders)
                    }
                    activity.startActivityForResult(intent, SYSTEM_PICKER_REQUEST)
                    result.await()
                } finally {
                    pickerResult = null
                }
            }
        } catch (_: ActivityNotFoundException) {
            return null
        } catch (_: SecurityException) {
            throw unavailable()
        } ?: return emptyList()
        // Android may qualify a session with its profile ID (content://<user>@<authority>/...).
        // Keep that qualifier in the query so Android can enforce the original URI grant.
        val profile = uri.userInfo
        if (uri.scheme != "content" || uri.host != SESSION_AUTHORITY || uri.port != -1 ||
            (profile != null && (profile.toIntOrNull() ?: -1) < 0)
        ) throw unavailable()
        return readContacts(requireBroadAccess = false) {
            val projection = arrayOf(Contacts.DISPLAY_NAME_PRIMARY, Data.MIMETYPE, Data.DATA1)
            resolver.query(uri, projection, null, null, null)?.use { cursor ->
                buildList {
                    while (size < MAX_CONTACT_ADDRESSES && cursor.moveToNext()) {
                        if (cursor.getString(1) == Phone.CONTENT_ITEM_TYPE) {
                            address(cursor.getString(2), cursor.getString(0))?.let(::add)
                        }
                    }
                }
            } ?: throw unavailable()
        }
    }

    override suspend fun requestContactsAccess(): Boolean = withContext(Dispatchers.Main.immediate) {
        requireOwner()
        if (hasPermission()) return@withContext true
        if (permissionResult != null) return@withContext false
        val result = CompletableDeferred<Boolean>()
        permissionResult = result
        try {
            activity.requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), CONTACTS_PERMISSION_REQUEST)
            result.await()
        } finally {
            permissionResult = null
        }
    }

    fun permissionFinished(request: Int) {
        if (request == CONTACTS_PERMISSION_REQUEST) permissionResult?.complete(hasPermission() && unlocked())
    }

    fun pickerFinished(request: Int, result: Int, data: Intent?) {
        if (request == SYSTEM_PICKER_REQUEST) {
            pickerResult?.complete(data?.data?.takeIf { result == Activity.RESULT_OK && unlocked() })
        }
    }

    fun close() {
        permissionResult?.complete(false)
        pickerResult?.complete(null)
    }

    override suspend fun contacts(name: String): SenderContactPage = readContacts {
        val filter = name.trim().take(100)
        val uri = if (filter.isEmpty()) Contacts.CONTENT_URI else Uri.withAppendedPath(
            Contacts.CONTENT_FILTER_URI, Uri.encode(filter),
        )
        val projection = arrayOf(Contacts._ID, Contacts.DISPLAY_NAME_PRIMARY)
        resolver.query(uri, projection, "${Contacts.HAS_PHONE_NUMBER} = ?", arrayOf("1"),
            "${Contacts.DISPLAY_NAME_PRIMARY} COLLATE LOCALIZED ASC, ${Contacts._ID} ASC")?.use { cursor ->
            val results = buildList {
                while (size < MAX_CONTACTS && cursor.moveToNext()) {
                    add(SenderContact(cursor.getLong(0), cursor.getString(1)?.ifBlank { null } ?: "Unnamed contact"))
                }
            }
            SenderContactPage(results, cursor.moveToNext())
        } ?: throw unavailable()
    }

    override suspend fun contactAddresses(contact: SenderContact): List<SenderAddress> = readContacts {
        val projection = arrayOf(Phone.NUMBER, Phone.DISPLAY_NAME_PRIMARY, Phone.TYPE, Phone.LABEL)
        resolver.query(Phone.CONTENT_URI, projection, "${Phone.CONTACT_ID} = ?", arrayOf(contact.id.toString()),
            "${Phone.IS_SUPER_PRIMARY} DESC, ${Phone._ID} ASC")?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    if (size == MAX_CONTACT_ADDRESSES) {
                        throw FlutterError("contact-address-limit", "This contact has too many entries to browse. Enter the sender manually.")
                    }
                    val label = Phone.getTypeLabel(activity.resources, cursor.getInt(2), cursor.getString(3))
                    address(cursor.getString(0), cursor.getString(1), label.toString())?.let(::add)
                }
            }
        } ?: throw unavailable()
    }

    private fun address(raw: String?, name: String?, label: String? = null): SenderAddress? {
        val canonical = raw?.let(::normalize) ?: return null
        return SenderAddress(raw, canonical, name?.ifBlank { null } ?: "Unnamed contact", label)
    }

    private fun hasPermission() = activity.checkSelfPermission(Manifest.permission.READ_CONTACTS) ==
        PackageManager.PERMISSION_GRANTED

    private fun unlocked() = activity.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false

    private fun requireOwner() {
        if (!activity.ownerResumed || !unlocked()) throw unavailable()
    }

    private suspend fun <T> readContacts(requireBroadAccess: Boolean = true, action: () -> T): T =
        withContext(Dispatchers.IO) {
            fun checkAccess() {
                if (requireBroadAccess) {
                    requireOwner()
                    if (!hasPermission()) throw denied()
                } else if (!unlocked()) {
                    throw unavailable()
                }
            }
            checkAccess()
            val result = try {
                action()
            } catch (_: SecurityException) {
                if (requireBroadAccess) throw denied() else throw unavailable()
            } catch (_: IllegalArgumentException) {
                throw unavailable()
            }
            checkAccess()
            result
        }

    private fun denied() = FlutterError("contacts-denied", "Contacts access is off. You can still enter a sender manually.")
    private fun unavailable() = FlutterError("contacts-unavailable", "Contacts are unavailable. You can still enter a sender manually.")

    private companion object {
        const val MAX_CONTACTS = 60
        const val MAX_CONTACT_ADDRESSES = 100
        const val CONTACTS_PERMISSION_REQUEST = 114
        const val SYSTEM_PICKER_REQUEST = 115
        // API 37 ContactsPickerSessionContract. Runtime-gated while the app compiles against API 36.
        const val PICK_CONTACTS = "android.provider.action.PICK_CONTACTS"
        const val USE_SYSTEM_PICKER = "android.intent.extra.USE_SYSTEM_CONTACTS_PICKER"
        const val REQUESTED_FIELDS = "android.provider.extra.PICK_CONTACTS_REQUESTED_DATA_FIELDS"
        const val SELECTION_LIMIT = "android.provider.extra.PICK_CONTACTS_SELECTION_LIMIT"
        const val SESSION_AUTHORITY = "com.android.contacts.picker.sessions"
    }
}
