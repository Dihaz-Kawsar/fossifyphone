package org.fossify.phone.extensions

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import org.fossify.commons.extensions.isPackageInstalled
import org.fossify.commons.extensions.launchActivityIntent
import org.fossify.commons.extensions.launchViewContactIntent
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.CONTACT_ID
import org.fossify.commons.helpers.FIRST_CONTACT_ID
import org.fossify.commons.helpers.IS_PRIVATE
import org.fossify.commons.helpers.ON_CLICK_CALL_CONTACT
import org.fossify.commons.helpers.ON_CLICK_VIEW_CONTACT
import org.fossify.commons.helpers.SimpleContactsHelper
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.models.contacts.Contact
import org.fossify.phone.activities.SimpleActivity

fun SimpleActivity.handleGenericContactClick(contact: Contact) {
    when (config.onContactClick) {
        ON_CLICK_CALL_CONTACT -> startCallWithConfirmationCheck(contact)
        ON_CLICK_VIEW_CONTACT -> startContactDetailsIntent(contact)
    }
}

fun SimpleActivity.launchCreateNewContactIntent() {
    val candidates = listOf(
        Intent(Intent.ACTION_INSERT).apply {
            data = ContactsContract.Contacts.CONTENT_URI
        },
        Intent(ContactsContract.Intents.Insert.ACTION).apply {
            type = ContactsContract.RawContacts.CONTENT_TYPE
        }
    )
    launchContactEditorIntent(candidates)
}

internal fun Activity.launchContactEditorIntent(candidates: List<Intent>) {
    for (candidate in candidates) {
        if (tryStartContactIntent(candidate)) {
            return
        }
    }
    toast(org.fossify.commons.R.string.no_app_found)
}

private fun Activity.tryStartContactIntent(intent: Intent): Boolean {
    val launchIntent = Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (startActivitySafely(launchIntent)) {
        return true
    }

    for (exportedHandler in findExportedHandlers(launchIntent)) {
        val explicitIntent = Intent(launchIntent).apply {
            component = exportedHandler
        }
        if (startActivitySafely(explicitIntent)) {
            return true
        }
    }
    return false
}

private fun Activity.startActivitySafely(intent: Intent): Boolean {
    return try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

private fun Activity.findExportedHandlers(intent: Intent): List<ComponentName> {
    val matches = packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
    return matches.mapNotNull { resolveInfo ->
        val info = resolveInfo.activityInfo
        val canInvoke = info.exported &&
            hasOptionalPermission(info.permission) &&
            hasOptionalPermission(info.applicationInfo?.permission)
        if (canInvoke) {
            ComponentName(info.packageName, info.name)
        } else {
            null
        }
    }
}

private fun Activity.hasOptionalPermission(permission: String?): Boolean {
    return permission == null || checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}

// handle private contacts differently, only Simple Contacts Pro can open them
fun Activity.startContactDetailsIntent(contact: Contact) {
    val simpleContacts = "org.fossify.contacts"
    val simpleContactsDebug = "org.fossify.contacts.debug"
    val isPrivateContact = contact.rawId > FIRST_CONTACT_ID
            && contact.contactId > FIRST_CONTACT_ID
            && contact.rawId == contact.contactId
            && (isPackageInstalled(simpleContacts) || isPackageInstalled(simpleContactsDebug))
    if (isPrivateContact) {
        Intent().apply {
            action = Intent.ACTION_VIEW
            putExtra(CONTACT_ID, contact.rawId)
            putExtra(IS_PRIVATE, true)
            `package` =
                if (isPackageInstalled(simpleContacts)) simpleContacts else simpleContactsDebug
            setDataAndType(
                ContactsContract.Contacts.CONTENT_LOOKUP_URI,
                "vnd.android.cursor.dir/person"
            )
            launchActivityIntent(this)
        }
    } else {
        ensureBackgroundThread {
            val lookupKey =
                SimpleContactsHelper(this).getContactLookupKey((contact).rawId.toString())
            val publicUri =
                Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_LOOKUP_URI, lookupKey)
            runOnUiThread {
                launchViewContactIntent(publicUri)
            }
        }
    }
}
