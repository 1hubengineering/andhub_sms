package org.andhub.sms.platform

import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import org.andhub.sms.core.sms.PhoneNumbers

object EthiopianPhoneNumbers : PhoneNumbers {
    private val phoneUtil by lazy { PhoneNumberUtil.getInstance() }

    override fun e164(raw: String): String? = try {
        val number = phoneUtil.parse(raw, "ET")
        if (number.hasExtension() || !phoneUtil.isValidNumber(number)) null
        else phoneUtil.format(number, PhoneNumberUtil.PhoneNumberFormat.E164)
    } catch (_: NumberParseException) {
        null
    }
}
