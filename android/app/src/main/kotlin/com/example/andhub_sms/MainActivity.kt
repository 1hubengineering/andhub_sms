package com.example.andhub_sms

import android.content.Intent
import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.andhub_sms.owner.OwnerSendLabApi
import com.example.andhub_sms.owner.OwnerSmsComposerApi
import com.example.andhub_sms.owner.OwnerSmsProfile
import com.example.andhub_sms.owner.OwnerSmsProfileApi
import com.example.andhub_sms.owner.OwnerSmsProfileStore
import com.example.andhub_sms.owner.OwnerSmsSubmission
import com.example.andhub_sms.owner.SendLabClient

import com.example.andhub_sms.owner.FoundationMode
import com.example.andhub_sms.owner.FoundationStatus
import com.example.andhub_sms.owner.FlutterError
import com.example.andhub_sms.owner.CallReply
import com.example.andhub_sms.owner.DefaultSms
import com.example.andhub_sms.owner.InboxMessageRef
import com.example.andhub_sms.owner.OwnerAccessApi
import com.example.andhub_sms.owner.OwnerConversationsApi
import com.example.andhub_sms.owner.OwnerMessageExtras
import com.example.andhub_sms.owner.OwnerMessageExtrasApi
import com.example.andhub_sms.owner.OwnerExpenseRule
import com.example.andhub_sms.owner.OwnerExpenses
import com.example.andhub_sms.owner.OwnerExpensesApi
import com.example.andhub_sms.owner.OwnerExportActivity
import com.example.andhub_sms.owner.OwnerExportApi
import com.example.andhub_sms.owner.OwnerFoundationApi
import com.example.andhub_sms.owner.OwnerMessagingApi
import com.example.andhub_sms.owner.OwnerMessagingEvents
import com.example.andhub_sms.owner.OwnerMessagingStatus
import com.example.andhub_sms.owner.OwnerSmsConversation
import com.example.andhub_sms.owner.OwnerSmsNotificationApi
import com.example.andhub_sms.owner.OwnerSmsNotificationLaunch
import com.example.andhub_sms.owner.OwnerSmsConversations
import com.example.andhub_sms.owner.OwnerSmsDeleteReview
import com.example.andhub_sms.owner.OwnerSmsInboxAction
import com.example.andhub_sms.owner.OwnerSmsInboxCursor
import com.example.andhub_sms.owner.OwnerSmsInboxQuery
import com.example.andhub_sms.owner.OwnerReadTrialApi
import com.example.andhub_sms.owner.OwnerQueryApi
import com.example.andhub_sms.owner.OwnerSenderPicker
import com.example.andhub_sms.owner.OwnerSenderPickerApi
import com.example.andhub_sms.owner.QueryOwner
import com.example.andhub_sms.owner.SyntheticOwnerAccessApi
import com.example.andhub_sms.owner.SystemSmsDraft
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import org.andhub.sms.core.OwnerMode
import org.andhub.sms.core.OwnerSnapshot
import org.andhub.sms.platform.AndroidClientVerifier
import org.andhub.sms.platform.AndroidSmsDispatch
import java.io.File
import java.util.UUID

class MainActivity : FlutterActivity() {
    @Volatile internal var ownerResumed = false
        private set
    @Volatile private var ownerWindowFocused = false
    @Volatile private var inboxWindowRevision = 0L
    private var inboxDeleteReview: InboxDeleteReview? = null
    private var ownerExport: OwnerExportActivity? = null
    private var readTrial: ReadTrialHost? = null
    private var pendingQueryReview: String? = null
    private var senderPicker: OwnerSenderPicker? = null
    private var composerPermissionResult: CompletableDeferred<Boolean>? = null
    private var systemDraft: SystemSmsDraft? = null
    private var systemDraftRevision = 0L
    private var notificationReplyId: String? = null
    private var notificationMessage: InboxMessageRef? = null
    private val defaultPromptDismissal by lazy { File(noBackupFilesDir, "default-sms-prompt-dismissed") }

    private data class InboxDeleteReview(
        val id: String,
        val refs: Set<InboxMessageRef>,
        val windowRevision: Long,
        val expiresAt: Long,
    )

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pendingQueryReview = intent.getStringExtra(QUERY_REVIEW)
        readSystemDraft(intent)
        OwnerSmsNotificationLaunch.take(intent)?.let { notificationMessage = it }
        if (intent.action == Intent.ACTION_SENDTO && systemDraft != null) publishComposer(systemDraftRevision)
        openNotificationReply()
        publishSmsNotification()
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val foundation = application as FoundationApplication
        foundation.ownerEngineAttached = true
        val core = foundation.ownerCore
        val messenger = flutterEngine.dartExecutor.binaryMessenger
        val appearance = applicationContext.getSharedPreferences("appearance", MODE_PRIVATE)
        MethodChannel(messenger, "org.andhub.sms/appearance").setMethodCallHandler { call, result ->
            when (call.method) {
                "readDark" -> result.success(
                    if (appearance.contains("dark")) appearance.getBoolean("dark", false) else null,
                )
                "writeDark" -> {
                    val dark = call.arguments as? Boolean
                    if (dark == null) {
                        result.error("invalid_argument", "Expected a Boolean appearance preference.", null)
                    } else {
                        appearance.edit().putBoolean("dark", dark).apply()
                        result.success(null)
                    }
                }
                else -> result.notImplemented()
            }
        }
        readSystemDraft(intent)
        OwnerSmsNotificationLaunch.take(intent)?.let { notificationMessage = it }
        ownerExport = if (BuildConfig.DEFAULT_SMS_QUALIFICATION) OwnerExportActivity(this) {
            composerAvailable() && DefaultSms.canReadInbox(applicationContext)
        } else null
        OwnerExportApi.setUp(messenger, ownerExport)
        OwnerMessagingApi.setUp(messenger, object : OwnerMessagingApi {
            override fun inspect(): OwnerMessagingStatus? = if (BuildConfig.DEFAULT_SMS_QUALIFICATION) {
                OwnerMessagingStatus(
                    DefaultSms.held(this@MainActivity),
                    DefaultSms.permitted(this@MainActivity, Manifest.permission.RECEIVE_SMS),
                    getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true,
                    systemDraftRevision.takeIf { systemDraft != null },
                    if (sendReviewAvailable()) CallReply.pendingId(applicationContext) else null,
                    readGranted = DefaultSms.canReadInbox(this@MainActivity),
                    defaultPromptDismissed = defaultPromptDismissal.isFile,
                )
            } else null

            override fun requestRole(): Boolean {
                if (!BuildConfig.DEFAULT_SMS_QUALIFICATION || !composerAvailable() || DefaultSms.held(this@MainActivity)) return false
                val request = DefaultSms.request(this@MainActivity) ?: return false
                return runCatching { startActivityForResult(request, SMS_ROLE_REQUEST) }.isSuccess
            }

            override fun requestReadAccess(): Boolean {
                if (!BuildConfig.DEFAULT_SMS_QUALIFICATION || !composerAvailable()) return false
                if (DefaultSms.canReadInbox(this@MainActivity)) return true
                return runCatching {
                    requestPermissions(arrayOf(Manifest.permission.READ_SMS), OWNER_READ_PERMISSION_REQUEST)
                }.isSuccess
            }

            override fun dismissDefaultPrompt(): Boolean {
                if (!BuildConfig.DEFAULT_SMS_QUALIFICATION || !composerAvailable()) return false
                return runCatching {
                    defaultPromptDismissal.createNewFile()
                    defaultPromptDismissal.isFile
                }.getOrDefault(false)
            }

            override fun openDefaultApps(): Boolean = BuildConfig.DEFAULT_SMS_QUALIFICATION && composerAvailable() &&
                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) }.isSuccess

            override fun requestNotifications() {
                if (BuildConfig.DEFAULT_SMS_QUALIFICATION && composerAvailable() && DefaultSms.held(this@MainActivity) &&
                    Build.VERSION.SDK_INT >= 33
                ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), SMS_NOTIFICATIONS_REQUEST)
            }

            override fun reviewCallReply(id: String): Long? = openCallReply(id)

            override suspend fun inbox(query: OwnerSmsInboxQuery) = readOwnerSms { allowed ->
                DefaultSms.inbox(applicationContext, query, allowed)
            }

            override suspend fun organize(refs: List<OwnerSmsInboxCursor>, action: OwnerSmsInboxAction, label: String?): Boolean {
                val revision = inboxWindowRevision
                return withContext(Dispatchers.IO) {
                    DefaultSms.organize(applicationContext, refs, action, label) { inboxOwnerAvailable(revision) }
                }
            }

            override suspend fun setRead(refs: List<OwnerSmsInboxCursor>, read: Boolean): Boolean {
                val selected = DefaultSms.selection(refs) ?: return false
                val revision = inboxWindowRevision
                if (!inboxWriterAvailable(revision)) return false
                return withContext(Dispatchers.IO) {
                    DefaultSms.setRead(applicationContext, selected, read) { inboxWriterAvailable(revision) }
                }
            }

            override suspend fun prepareDelete(refs: List<OwnerSmsInboxCursor>): OwnerSmsDeleteReview? {
                inboxDeleteReview = null
                val selected = DefaultSms.selection(refs) ?: return null
                val revision = inboxWindowRevision
                if (!inboxWriterAvailable(revision)) return null
                val available = withContext(Dispatchers.IO) { DefaultSms.selectionExists(applicationContext, selected) }
                if (!available || !inboxWriterAvailable(revision)) return null
                val review = InboxDeleteReview(UUID.randomUUID().toString(), selected, revision, SystemClock.elapsedRealtime() + 60_000L)
                inboxDeleteReview = review
                return OwnerSmsDeleteReview(review.id, review.refs.size.toLong())
            }

            override suspend fun confirmDelete(id: String): Boolean {
                val review = inboxDeleteReview?.takeIf { it.id == id } ?: return false
                inboxDeleteReview = null
                val authorized = {
                    inboxWriterAvailable(review.windowRevision) && SystemClock.elapsedRealtime() < review.expiresAt
                }
                if (!authorized()) return false
                return withContext(Dispatchers.IO) {
                    DefaultSms.delete(applicationContext, review.refs, authorized)
                }
            }

            override fun cancelDelete(id: String) {
                if (inboxDeleteReview?.id == id) inboxDeleteReview = null
            }

            override fun takeDraft(): SystemSmsDraft? = if (sendReviewAvailable() && DefaultSms.held(this@MainActivity)) {
                systemDraft.also { systemDraft = null }
            } else null
        })
        OwnerConversationsApi.setUp(messenger, object : OwnerConversationsApi {
            override suspend fun conversations(search: String, after: OwnerSmsInboxCursor?) = readOwnerSms { allowed ->
                OwnerSmsConversations.conversations(applicationContext, search, after, allowed)
            }?.takeIf { page -> !page.contactsGranted || DefaultSms.permitted(this@MainActivity, Manifest.permission.READ_CONTACTS) }

            override suspend fun thread(key: String, before: OwnerSmsInboxCursor?) = readOwnerSms { allowed ->
                OwnerSmsConversations.thread(applicationContext, key, before, allowed)
            }
        })
        OwnerSmsNotificationApi.setUp(messenger, object : OwnerSmsNotificationApi {
            override suspend fun takeConversation(): OwnerSmsConversation? {
                if (!composerAvailable() || !DefaultSms.held(applicationContext)) return null
                val ref = notificationMessage ?: return null
                notificationMessage = null
                return readOwnerSms { ownerAvailable ->
                    val allowed = { ownerAvailable() && DefaultSms.held(applicationContext) }
                    OwnerSmsConversations.fromNotification(applicationContext, ref, allowed)
                }
            }
        })
        if (BuildConfig.DEFAULT_SMS_QUALIFICATION) {
            OwnerMessageExtrasApi.setUp(messenger, OwnerMessageExtras(this) {
                val revision = inboxWindowRevision
                val allowed = { inboxOwnerAvailable(revision) && DefaultSms.canReadInbox(applicationContext) }
                allowed
            })
        }
        if (BuildConfig.INBOX_PILOT) {
            OwnerExpensesApi.setUp(messenger, object : OwnerExpensesApi {
                override suspend fun audit(from: Long, until: Long) = readOwnerSms { allowed ->
                    OwnerExpenses.audit(applicationContext, from, until, allowed)
                }

                override suspend fun details(rowId: Long, receivedAt: Long) = readOwnerSms { allowed ->
                    OwnerExpenses.details(applicationContext, rowId, receivedAt, allowed)
                }

                override suspend fun review(rowId: Long, receivedAt: Long) = readOwnerSms { allowed ->
                    OwnerExpenses.review(applicationContext, rowId, receivedAt, allowed)
                }

                override suspend fun preview(rowId: Long, receivedAt: Long, rule: OwnerExpenseRule) = readOwnerSms { allowed ->
                    OwnerExpenses.preview(applicationContext, rowId, receivedAt, rule, allowed)
                }

                override suspend fun saveRule(rowId: Long, receivedAt: Long, rule: OwnerExpenseRule) = readOwnerSms { allowed ->
                    OwnerExpenses.saveRule(applicationContext, rowId, receivedAt, rule, allowed)
                } == true
            })
        }
        readTrial = createOwnerReadTrial(this)
        OwnerReadTrialApi.setUp(messenger, readTrial)
        OwnerFoundationApi.setUp(
            messenger,
            object : OwnerFoundationApi {
                override suspend fun inspect() = core.inspect().toWire(readTrial != null)

                override suspend fun setSyntheticEnabled(enabled: Boolean) =
                    core.setSyntheticEnabled(enabled).toWire(readTrial != null)
            },
        )
        val verifier = if (BuildConfig.DEBUG || BuildConfig.INBOX_QUERY) AndroidClientVerifier(foundation) else null
        pendingQueryReview = intent.getStringExtra(QUERY_REVIEW)
        OwnerQueryApi.setUp(messenger, verifier?.let {
            QueryOwner(foundation.syntheticAccess, it, this, foundation.queryInbox, foundation.androidSendAccessGate) {
                pendingQueryReview.also { pendingQueryReview = null }
            }
        })
        senderPicker = if (BuildConfig.INBOX_QUERY) OwnerSenderPicker(this, foundation.syntheticAccess) else null
        OwnerSenderPickerApi.setUp(messenger, senderPicker)
        OwnerAccessApi.setUp(messenger, SyntheticOwnerAccessApi(foundation.syntheticAccess, verifier,
            foundation.androidSendAccessGate))
        val sendLab = foundation.sendLab ?: foundation.androidClientSend
        val nativeClientSend = BuildConfig.ANDROID_CLIENT_SEND
        val canReviewSend = if (nativeClientSend) ::composerAvailable else ::sendReviewAvailable
        OwnerSendLabApi.setUp(messenger, object : OwnerSendLabApi {
            override suspend fun allowDirect(client: String, recipients: List<String>, slots: List<Long>): Boolean {
                if (client != SendLabClient.EXPENSES.name || !composerAvailable()) return false
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                return withContext(Dispatchers.IO) {
                    foundation.withAndroidSendAccess {
                        foundation.androidClientSend?.allowDirect(SendLabClient.EXPENSES, recipients, slots, ::composerAvailable) == true
                    }
                }
            }

            override suspend fun inspect() = sendLab?.takeIf { sendReviewAvailable() }?.let {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                withContext(Dispatchers.IO) { it.snapshot() }.takeIf { canReviewSend() }
            }

            override suspend fun setAllowed(client: String, allowed: Boolean) {
                if (client != SendLabClient.EXPENSES.name || !canReviewSend() || sendLab == null) return
                withContext(Dispatchers.IO) {
                    foundation.withAndroidSendAccess {
                        sendLab.setAllowed(SendLabClient.EXPENSES, allowed, canReviewSend)
                        if (nativeClientSend && allowed && client !in sendLab.snapshot().allowed) {
                            throw FlutterError("send-grant-unavailable", "Connect the Android app and review its SMS access first.")
                        }
                    }
                }
            }

            override suspend fun review(draftId: String, approve: Boolean): Boolean {
                if (!canReviewSend()) return false
                return withContext(Dispatchers.IO) {
                    foundation.withAndroidSendAccess { sendLab?.review(draftId, approve, canReviewSend) == true }
                }
            }

            override fun requestCarrierPermissions() {
                if (BuildConfig.CARRIER_LAB && sendReviewAvailable()) {
                    requestPermissions(arrayOf(Manifest.permission.SEND_SMS, Manifest.permission.READ_PHONE_STATE), 491)
                }
            }

            override suspend fun prepareCarrier(recipient: String, simSlot: Long): Boolean {
                if (simSlot !in 1L..2L || !sendReviewAvailable()) return false
                return withContext(Dispatchers.IO) {
                    foundation.sendLab?.prepareCarrier(recipient, simSlot.toInt(), ::sendReviewAvailable) == true
                }
            }

            override suspend fun dispatchCarrier(draftId: String): Boolean = withContext(Dispatchers.IO) {
                foundation.sendLab?.dispatchCarrier(draftId, ::sendReviewAvailable) == true
            }
        })
        val composer = foundation.smsComposer
        val profile = OwnerSmsProfileStore(applicationContext)
        OwnerSmsProfileApi.setUp(messenger, object : OwnerSmsProfileApi {
            override suspend fun inspect(): OwnerSmsProfile? {
                if (!composerAvailable()) return null
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                return withContext(Dispatchers.IO) { profile.inspect() }.takeIf { composerAvailable() }
            }

            override suspend fun save(profileDetails: OwnerSmsProfile): Boolean {
                if (!composerAvailable()) return false
                return withContext(Dispatchers.IO) { profile.save(profileDetails, ::composerAvailable) }
            }
        })
        OwnerSmsComposerApi.setUp(messenger, object : OwnerSmsComposerApi {
            override suspend fun sendNow(recipient: String, body: String, slot: Long): OwnerSmsSubmission {
                if (composer == null || !composerAvailable() || slot !in 1L..2L) {
                    return OwnerSmsSubmission(null, "Select an active SIM while AndHub is open.")
                }
                return withContext(Dispatchers.IO) {
                    composer.sendComposerNow(recipient, body, slot.toInt(), ::composerAvailable)
                }
            }

            override suspend fun inspect() = composer?.takeIf { sendReviewAvailable() }?.let {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                withContext(Dispatchers.IO) { it.composerSnapshot(::sendReviewAvailable) }
            }

            override suspend fun requestAccess(): Boolean =
                composer != null && requestComposerPermissions()

            override suspend fun prepare(recipient: String, body: String, slot: Long, requiresDefaultRole: Boolean): String? {
                if (composer == null || !composerAvailable()) return "SMS sending is unavailable."
                if (slot !in 1L..2L) return "Select an active SIM."
                return withContext(Dispatchers.IO) {
                    composer.prepareComposer(recipient, body, slot.toInt(), requiresDefaultRole, ::composerAvailable)
                }
            }

            override suspend fun confirm(draftId: String): Boolean = withContext(Dispatchers.IO) {
                composer?.confirmComposer(draftId, ::composerAvailable) == true
            }

            override suspend fun cancel(draftId: String): Boolean = withContext(Dispatchers.IO) {
                composer?.cancelComposer(draftId, ::composerAvailable) == true
            }
        })
    }

    override fun onResume() {
        super.onResume()
        // A new compose intent can pause and resume this activity without a window focus callback.
        ownerWindowFocused = hasWindowFocus()
        ownerResumed = true
        if (ownerWindowFocused) ownerExport?.onOwnerFocused()
        openNotificationReply()
        publishSmsNotification()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        ownerWindowFocused = hasFocus
        if (!hasFocus) invalidateInboxReview()
        else {
            if (ownerResumed) ownerExport?.onOwnerFocused()
            openNotificationReply()
            publishSmsNotification()
        }
    }

    private fun composerAvailable() = ownerWindowFocused && sendReviewAvailable()

    private fun inboxOwnerAvailable(revision: Long) =
        BuildConfig.DEFAULT_SMS_QUALIFICATION && inboxWindowRevision == revision && composerAvailable()

    private fun inboxWriterAvailable(revision: Long) =
        inboxOwnerAvailable(revision) && DefaultSms.canWriteInbox(applicationContext)

    private suspend fun <T> readOwnerSms(read: (() -> Boolean) -> T?): T? {
        val revision = inboxWindowRevision
        val allowed = { inboxOwnerAvailable(revision) && DefaultSms.canReadInbox(applicationContext) }
        if (!allowed()) return null
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        return withContext(Dispatchers.IO) { read(allowed) }?.takeIf { allowed() }
    }

    private fun invalidateInboxReview() {
        inboxWindowRevision++
        inboxDeleteReview = null
        ownerExport?.clearReview()
    }

    private fun readSystemDraft(request: Intent?) {
        if (!BuildConfig.DEFAULT_SMS_QUALIFICATION || request == null) return
        if (request.action == CallReply.OPEN) {
            notificationReplyId = request.getStringExtra(CallReply.REQUEST_ID)?.takeIf { it.length == 36 }
            return
        }
        if (request.action != Intent.ACTION_SENDTO || !DefaultSms.held(this)) return
        val destination = request.data ?: return
        val raw = destination.encodedSchemeSpecificPart ?: return
        if (raw.length > 2048) return
        systemDraft = when (destination.scheme) {
            "mms", "mmsto" -> SystemSmsDraft("", "", true, false)
            "sms", "smsto" -> {
                val uriText = raw.substringAfter('?', "").split('&').firstOrNull { it.startsWith("body=") }
                    ?.substringAfter('=')?.let(Uri::decode)
                SystemSmsDraft(Uri.decode(raw.substringBefore('?')),
                    (request.getStringExtra("sms_body") ?: uriText.orEmpty()).take(2048), false, false)
            }
            else -> null
        }
        if (systemDraft != null) systemDraftRevision++
    }

    private fun openCallReply(id: String): Long? {
        if (!BuildConfig.DEFAULT_SMS_QUALIFICATION || !composerAvailable()) return null
        val reply = CallReply.take(applicationContext, id) ?: return null
        systemDraft = reply
        return ++systemDraftRevision
    }

    private fun openNotificationReply() {
        val id = notificationReplyId ?: return
        if (!composerAvailable()) return
        notificationReplyId = null
        openCallReply(id)?.let(::publishComposer)
    }

    private fun publishComposer(revision: Long) {
        val messenger = flutterEngine?.dartExecutor?.binaryMessenger ?: return
        CoroutineScope(Dispatchers.Main.immediate).launch {
            runCatching { OwnerMessagingEvents(messenger).openComposer(revision) }
        }
    }

    private fun publishSmsNotification() {
        if (notificationMessage == null || !composerAvailable()) return
        val messenger = flutterEngine?.dartExecutor?.binaryMessenger ?: return
        CoroutineScope(Dispatchers.Main.immediate).launch {
            runCatching { OwnerMessagingEvents(messenger).notificationConversationAvailable() }
        }
    }

    private suspend fun requestComposerPermissions(): Boolean {
        if (!composerAvailable()) return false
        val missing = AndroidSmsDispatch.missingPermissions(this)
        if (missing.isEmpty()) return true
        if (composerPermissionResult != null) return false
        val result = CompletableDeferred<Boolean>()
        composerPermissionResult = result
        return try {
            requestPermissions(missing, COMPOSER_PERMISSION_REQUEST)
            result.await()
        } finally {
            composerPermissionResult = null
        }
    }

    private fun sendReviewAvailable(): Boolean {
        if (!ownerResumed) return false
        val power = getSystemService(PowerManager::class.java) ?: return false
        val keyguard = getSystemService(KeyguardManager::class.java) ?: return false
        return power.isInteractive && !keyguard.isDeviceLocked && !keyguard.isKeyguardLocked
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        senderPicker?.permissionFinished(requestCode)
        if (requestCode == COMPOSER_PERMISSION_REQUEST) {
            composerPermissionResult?.complete(AndroidSmsDispatch.missingPermissions(this).isEmpty())
        }
    }

    @Deprecated("Platform activity result callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        senderPicker?.pickerFinished(requestCode, resultCode, data)
        ownerExport?.onActivityResult(requestCode, resultCode, data)
    }

    override fun onPause() {
        ownerResumed = false
        ownerWindowFocused = false
        invalidateInboxReview()
        readTrial?.stop()
        super.onPause()
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        invalidateInboxReview()
        (application as FoundationApplication).ownerEngineAttached = false
        OwnerFoundationApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        OwnerAccessApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        OwnerSendLabApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        OwnerQueryApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        senderPicker?.close()
        senderPicker = null
        OwnerSenderPickerApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        readTrial?.stop()
        readTrial = null
        OwnerReadTrialApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        composerPermissionResult?.complete(false)
        OwnerSmsComposerApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        OwnerSmsProfileApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        OwnerMessagingApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        OwnerSmsNotificationApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        OwnerConversationsApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        OwnerMessageExtrasApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        OwnerExpensesApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        ownerExport?.clearOwnerExport()
        ownerExport = null
        OwnerExportApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        systemDraft = null
        notificationReplyId = null
        notificationMessage = null
        super.cleanUpFlutterEngine(flutterEngine)
    }
}

private const val COMPOSER_PERMISSION_REQUEST = 492
private const val SMS_ROLE_REQUEST = 493
private const val SMS_NOTIFICATIONS_REQUEST = 494
private const val OWNER_READ_PERMISSION_REQUEST = 495

internal const val QUERY_REVIEW = "org.andhub.sms.QUERY_REVIEW"

internal interface ReadTrialHost : OwnerReadTrialApi {
    fun stop()
}

private fun OwnerSnapshot.toWire(hasReadTrial: Boolean) = FoundationStatus(
    mode = when (mode) {
        OwnerMode.PAUSED -> FoundationMode.PAUSED
        OwnerMode.SYNTHETIC -> FoundationMode.SYNTHETIC
        OwnerMode.STORAGE_UNAVAILABLE -> FoundationMode.STORAGE_UNAVAILABLE
        OwnerMode.KEYSTORE_UNAVAILABLE -> FoundationMode.KEYSTORE_UNAVAILABLE
    },
    fixtureCount = fixtureCount.toLong(),
    appVersion = "${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}",
    hasReadTrial = hasReadTrial,
    singleBeta = BuildConfig.INBOX_PILOT,
)
