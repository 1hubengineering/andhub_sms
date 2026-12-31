package org.andhub.sms.core.sms

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.SecretKey

class SmsIdentity(private val key: SecretKey) {
    fun message(row: SmsRow, peer: PeerKey): UUID = uuid("andhub/sms/message/v1") {
        writeLong(row.position.rowId)
        writeLong(row.position.observedAt)
        writeLong(row.incarnation)
        writeUTF(requireNotNull(row.direction).name)
        writePeer(peer)
        writeInt(row.subscriptionHint?.takeIf { it >= 0 } ?: -1)
    }

    fun subscription(hint: Int?): UUID? = hint?.takeIf { it >= 0 }?.let {
        uuid("andhub/sms/subscription/v1") { writeInt(it) }
    }

    fun conversation(peer: PeerKey, subscription: UUID?): UUID = uuid("andhub/sms/conversation/v1") {
        writePeer(peer)
        writeBoolean(subscription != null)
        if (subscription != null) {
            writeLong(subscription.mostSignificantBits)
            writeLong(subscription.leastSignificantBits)
        }
    }

    private fun uuid(domain: String, write: DataOutputStream.() -> Unit): UUID {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeUTF(domain)
            it.write()
        }
        val digest = Mac.getInstance("HmacSHA256").run {
            init(key)
            doFinal(bytes.toByteArray())
        }
        digest[6] = ((digest[6].toInt() and 0x0f) or 0x80).toByte()
        digest[8] = ((digest[8].toInt() and 0x3f) or 0x80).toByte()
        val uuid = ByteBuffer.wrap(digest)
        return UUID(uuid.long, uuid.long)
    }

    private fun DataOutputStream.writePeer(peer: PeerKey) {
        when (peer) {
            is PeerKey.Phone -> { writeByte(1); writeUTF(peer.e164) }
            is PeerKey.ShortCode -> { writeByte(2); writeUTF(peer.digits) }
            is PeerKey.SenderId -> { writeByte(3); writeUTF(peer.exact) }
        }
    }
}
