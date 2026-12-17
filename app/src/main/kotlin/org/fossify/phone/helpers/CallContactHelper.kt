package org.fossify.phone.helpers

import android.content.Context
import android.net.Uri
import android.telecom.Call
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import org.fossify.commons.extensions.formatPhoneNumber
import org.fossify.commons.extensions.getMyContactsCursor
import org.fossify.commons.extensions.getPhoneNumberTypeText
import org.fossify.commons.extensions.normalizePhoneNumber
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.helpers.MyContactsContentProvider
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.models.PhoneNumber
import org.fossify.commons.models.contacts.Contact
import org.fossify.phone.R
import org.fossify.phone.extensions.config
import org.fossify.phone.extensions.isConference
import org.fossify.phone.models.CallContact
import java.util.Locale

private const val COMPARABLE_PHONE_NUMBER_LENGTH = 9

fun getCallContact(context: Context, call: Call?, callback: (CallContact) -> Unit) {
    if (call.isConference()) {
        callback(CallContact(context.getString(R.string.conference), "", "", ""))
        return
    }

    val privateCursor = context.getMyContactsCursor(favoritesOnly = false, withPhoneNumbersOnly = true)
    ensureBackgroundThread {
        val callContact = CallContact("", "", "", "")
        val handle = try {
            call?.details?.handle?.toString()
        } catch (_: NullPointerException) {
            null
        }

        if (handle == null) {
            callback(callContact)
            return@ensureBackgroundThread
        }

        val uri = Uri.decode(handle)
        if (uri.startsWith("tel:")) {
            val number = uri.substringAfter("tel:")
            ContactsHelper(context).getContacts(getAll = true, showOnlyContactsWithNumbers = true) { contacts ->
                val privateContacts = MyContactsContentProvider.getContacts(context, privateCursor)
                if (privateContacts.isNotEmpty()) {
                    contacts.addAll(privateContacts)
                }

                callContact.number = if (context.config.formatPhoneNumbers) {
                    number.formatPhoneNumber()
                } else {
                    number
                }

                val regionIso = getRegionCountryIso(context)
                val match = findBestMatchingContact(contacts, number, regionIso)
                if (match != null) {
                    val (contact, specificPhoneNumber) = match
                    callContact.name = contact.getNameToDisplay()
                    callContact.photoUri = contact.photoUri

                    if (contact.phoneNumbers.size > 1 && specificPhoneNumber != null) {
                        callContact.numberLabel = context.getPhoneNumberTypeText(
                            specificPhoneNumber.type,
                            specificPhoneNumber.label
                        )
                    }
                } else {
                    callContact.name = callContact.number
                }

                callback(callContact)
            }
        }
    }
}

private fun getRegionCountryIso(context: Context): String {
    val telephonyManager = context.getSystemService(TelephonyManager::class.java)
    return listOf(
        telephonyManager?.simCountryIso,
        telephonyManager?.networkCountryIso,
        Locale.getDefault().country
    )
        .firstOrNull { !it.isNullOrBlank() }
        ?.uppercase(Locale.US)
        .orEmpty()
}

internal fun findBestMatchingContact(
    contacts: List<Contact>,
    rawNumber: String,
    regionIso: String,
): Pair<Contact, PhoneNumber?>? {
    if (rawNumber.isBlank()) {
        return null
    }

    val normalizedNumber = rawNumber.normalizePhoneNumber().orEmpty()
    val e164Number = formatToE164(rawNumber, regionIso)
    return findExactContactMatch(contacts, rawNumber, normalizedNumber)
        ?: findE164ContactMatch(contacts, e164Number, regionIso)
        ?: findSuffixContactMatch(contacts, rawNumber, normalizedNumber, e164Number, regionIso)
        ?: findFallbackContactMatch(contacts, rawNumber)
}

private fun findExactContactMatch(
    contacts: List<Contact>,
    rawNumber: String,
    normalizedNumber: String,
): Pair<Contact, PhoneNumber>? {
    return findContactWithPhone(contacts) { phone ->
        val phoneNormalized = normalizedPhone(phone)
        phone.value == rawNumber ||
            (normalizedNumber.isNotEmpty() && phoneNormalized == normalizedNumber)
    }
}

private fun findE164ContactMatch(
    contacts: List<Contact>,
    e164Number: String?,
    regionIso: String,
): Pair<Contact, PhoneNumber>? {
    if (e164Number == null) {
        return null
    }
    return findContactWithPhone(contacts) { phone ->
        val phoneNormalized = normalizedPhone(phone)
        phoneNormalized == e164Number || formatToE164(phoneNormalized, regionIso) == e164Number
    }
}

private fun findSuffixContactMatch(
    contacts: List<Contact>,
    rawNumber: String,
    normalizedNumber: String,
    rawE164: String?,
    regionIso: String,
): Pair<Contact, PhoneNumber>? {
    if (normalizedNumber.length < COMPARABLE_PHONE_NUMBER_LENGTH) {
        return null
    }
    val rawHasPlus = rawNumber.trim().startsWith("+")
    val targetSuffix = normalizedNumber.takeLast(COMPARABLE_PHONE_NUMBER_LENGTH)
    return findContactWithPhone(contacts) { phone ->
        val phoneNormalized = normalizedPhone(phone)
        val hasDifferentInternationalPrefix = rawHasPlus &&
            (phone.value.trim().startsWith("+") || phoneNormalized.startsWith("+"))
        val phoneE164 = if (rawE164 != null) formatToE164(phoneNormalized, regionIso) else null
        val hasConflictingE164 = rawE164 != null && phoneE164 != null && rawE164 != phoneE164

        !hasDifferentInternationalPrefix &&
            !hasConflictingE164 &&
            phoneNormalized.length >= COMPARABLE_PHONE_NUMBER_LENGTH &&
            phoneNormalized.takeLast(COMPARABLE_PHONE_NUMBER_LENGTH) == targetSuffix
    }
}

private fun findFallbackContactMatch(
    contacts: List<Contact>,
    rawNumber: String,
): Pair<Contact, PhoneNumber?>? {
    val fallbackContact = contacts.firstOrNull { it.doesHavePhoneNumber(rawNumber) } ?: return null
    val fallbackPhone = fallbackContact.phoneNumbers.firstOrNull { phone ->
        @Suppress("DEPRECATION")
        PhoneNumberUtils.compare(phone.normalizedNumber.ifBlank { phone.value }, rawNumber)
    }
    return fallbackContact to fallbackPhone
}

private fun normalizedPhone(phone: PhoneNumber): String {
    return phone.normalizedNumber.ifBlank { phone.value }.normalizePhoneNumber().orEmpty()
}

private fun findContactWithPhone(
    contacts: List<Contact>,
    predicate: (PhoneNumber) -> Boolean,
): Pair<Contact, PhoneNumber>? {
    for (contact in contacts) {
        val matched = contact.phoneNumbers.firstOrNull(predicate)
        if (matched != null) {
            return contact to matched
        }
    }
    return null
}

private fun formatToE164(number: String, regionIso: String): String? {
    if (regionIso.isEmpty()) {
        return null
    }
    return PhoneNumberUtils.formatNumberToE164(number, regionIso)
}
