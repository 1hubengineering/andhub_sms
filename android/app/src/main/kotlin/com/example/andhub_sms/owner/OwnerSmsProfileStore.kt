package com.example.andhub_sms.owner

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.andhub.sms.platform.AndroidSmsDispatch
import org.json.JSONObject

internal object OwnerSmsProtection {
    @Synchronized
    private fun key(alias: String, algorithm: String, purposes: Int, encrypt: Boolean = false): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val options = KeyGenParameterSpec.Builder(alias, purposes)
        if (encrypt) options.setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        return KeyGenerator.getInstance(algorithm, "AndroidKeyStore").apply { init(options.build()) }.generateKey()
    }

    fun digest(vararg parts: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(key("owner-sms-hmac-v1", KeyProperties.KEY_ALGORITHM_HMAC_SHA256, KeyProperties.PURPOSE_SIGN))
        parts.forEach {
            val bytes = it.encodeToByteArray()
            mac.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
            mac.update(bytes)
        }
        return Base64.encodeToString(mac.doFinal(), Base64.NO_WRAP)
    }

    fun cipher(alias: String = "owner-sms-profile-v1"): Pair<Cipher, SecretKey> = Cipher.getInstance("AES/GCM/NoPadding") to key(
        alias, KeyProperties.KEY_ALGORITHM_AES,
        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT, encrypt = true,
    )
}

internal class OwnerSmsProfileStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "owner-sms-profile-v1"))
    private val radio = AndroidSmsDispatch(context)

    private fun routes() = (1..2).mapNotNull(radio::resolve).associate { route ->
        route.slot.toLong() to OwnerSmsProtection.digest("subscription", route.subscription.toString())
    }

    @Synchronized
    fun inspect(): OwnerSmsProfile {
        val current = read()
        return OwnerSmsProfile(current.optString("name"), routes().map { (slot, key) ->
            val details = current.optJSONObject(key)
            OwnerSimProfile(slot, key, details?.optString("label").orEmpty(), details?.optString("number").orEmpty())
        })
    }

    @Synchronized
    fun save(profile: OwnerSmsProfile, available: () -> Boolean): Boolean {
        val active = routes()
        if (!available() || profile.name.length > 60 || profile.name.any(Char::isISOControl) ||
            profile.sims.size != active.size || profile.sims.map { it.slot }.toSet() != active.keys) return false
        val current = read()
        current.put("name", profile.name.trim())
        for (sim in profile.sims) {
            if (active[sim.slot] != sim.subscription || sim.label.length > 32 || sim.label.any(Char::isISOControl) ||
                !sim.number.matches(Regex("[+0-9 ()-]{0,24}"))) return false
            if (sim.label.isBlank() && sim.number.isBlank()) current.remove(sim.subscription)
            else current.put(sim.subscription, JSONObject().put("label", sim.label.trim()).put("number", sim.number.trim()))
        }
        if (current.length() > 33 || !available() || active != routes()) return false
        val (cipher, key) = OwnerSmsProtection.cipher()
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val encrypted = cipher.iv + cipher.doFinal(current.toString().encodeToByteArray())
        val stream = file.startWrite()
        try {
            stream.write(encrypted)
            file.finishWrite(stream)
        } catch (failure: IOException) {
            file.failWrite(stream)
            throw failure
        }
        return true
    }

    private fun read(): JSONObject {
        if (!file.baseFile.exists()) return JSONObject()
        val encrypted = file.readFully()
        if (encrypted.size !in 29..16_384) throw IOException("Invalid profile record")
        val (cipher, key) = OwnerSmsProtection.cipher()
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, encrypted.copyOfRange(0, 12)))
        return JSONObject(cipher.doFinal(encrypted, 12, encrypted.size - 12).decodeToString())
    }
}
