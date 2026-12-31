package org.andhub.sms.platform

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import java.security.MessageDigest
import org.andhub.sms.core.access.AndroidIdentity
import org.andhub.sms.core.access.InstalledAndroidClient

class AndroidClientVerifier(private val context: Context) {
    private val packages = context.packageManager

    fun verifyCaller(uid: Int): InstalledAndroidClient? {
        if (uid <= 0 || uid == Process.myUid() || UserHandle.getUserHandleForUid(uid) != Process.myUserHandle()) return null
        val name = try {
            packages.getPackagesForUid(uid)?.singleOrNull()
        } catch (_: SecurityException) {
            null
        } ?: return null
        return inspect(name)?.takeIf { it.uid == uid }
    }

    @Suppress("DEPRECATION")
    fun inspect(name: String): InstalledAndroidClient? {
        return try {
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            val info = packages.getPackageInfo(name, flags)
            val uid = info.applicationInfo?.uid ?: return null
            if (info.packageName != name || info.sharedUserId != null || info.firstInstallTime <= 0 ||
                UserHandle.getUserHandleForUid(uid) != Process.myUserHandle() ||
                packages.getPackagesForUid(uid)?.singleOrNull() != name) return null
            val signature = if (Build.VERSION.SDK_INT >= 28) {
                info.signingInfo?.takeUnless { it.hasMultipleSigners() }?.apkContentsSigners?.singleOrNull()
            } else info.signatures?.singleOrNull()
            val certificate = signature ?: return null
            val serial = context.getSystemService(UserManager::class.java)?.getSerialNumberForUser(Process.myUserHandle())
                ?: return null
            if (serial !in 0..Int.MAX_VALUE.toLong()) return null
            val digest = MessageDigest.getInstance("SHA-256").digest(certificate.toByteArray()).toHexString()
            InstalledAndroidClient(AndroidIdentity(serial.toInt(), name, digest), uid, info.firstInstallTime)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }
}
