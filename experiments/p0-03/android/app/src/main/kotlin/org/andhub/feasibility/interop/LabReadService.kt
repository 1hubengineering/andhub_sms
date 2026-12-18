package org.andhub.feasibility.interop

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.util.Log
import java.security.MessageDigest

private const val EXPECTED_CLIENT = "org.andhub.feasibility.interop.client"

class LabReadService : Service() {
    private val stub = object : ILabRead.Stub() {
        override fun inspect(): String {
            val callerUid = Binder.getCallingUid()
            if (!isAllowed(callerUid)) {
                Log.i("AndHubInterop", "BINDER_DENIED")
                throw SecurityException("Client not enrolled")
            }
            val engine = if (OwnerEngine.attached.get()) "attached" else "absent"
            return "synthetic:engine=$engine:pid=${Process.myPid()}"
        }
    }

    override fun onBind(intent: Intent): Binder = stub

    @Suppress("DEPRECATION")
    private fun isAllowed(uid: Int): Boolean {
        if (BuildConfig.CLIENT_SHA256.isEmpty()) return false
        if (UserHandle.getUserHandleForUid(uid) != Process.myUserHandle()) return false
        val packages = packageManager.getPackagesForUid(uid) ?: return false
        if (packages.singleOrNull() != EXPECTED_CLIENT) return false
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        val flag = if (modern) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES
        val installed = try {
            packageManager.getPackageInfo(EXPECTED_CLIENT, flag)
        } catch (_: PackageManager.NameNotFoundException) {
            return false
        }
        // Reject declared shared UIDs even if visibility hides a sibling package.
        if (installed.sharedUserId != null || installed.applicationInfo?.uid != uid) return false
        val signature = if (modern) installed.signingInfo?.apkContentsSigners?.singleOrNull()
            else installed.signatures?.singleOrNull()
        if (signature == null) return false
        val digest = MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return digest.equals(BuildConfig.CLIENT_SHA256, ignoreCase = true)
    }
}
