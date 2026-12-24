package com.example.arthva

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.PhoneLookup

internal fun matchContact(context: Context, owner: String, payment: Payment): Payment {
    val route = CaptureRoute.CONTACTS
    val allowed = CaptureRoute.active(context, route) == owner && CaptureRoute.allowed(context, route)
    return categorizeContact(payment, allowed) { phone, label ->
        val uri = if (phone != null) Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(phone))
            else Uri.withAppendedPath(Contacts.CONTENT_FILTER_URI, Uri.encode(label))
        val field = if (phone != null) PhoneLookup.DISPLAY_NAME else Contacts.DISPLAY_NAME_PRIMARY
        runCatching {
            context.contentResolver.query(uri, arrayOf(field), null, null, null)?.use {
                val matches = mutableListOf<String>()
                while (it.moveToNext()) {
                    val name = it.getString(0) ?: continue
                    if (phone != null || name.trim().equals(label, true)) matches.add(name)
                }
                matches.singleOrNull()
            }
        }.getOrNull()
    }
}

internal fun categorizeContact(payment: Payment, allowed: Boolean, lookup: (String?, String) -> String?): Payment {
    val clean = payment.copy(lookupPhone = null)
    if (!allowed || (payment.genericLabel && payment.lookupPhone == null)) return clean
    val name = lookup(payment.lookupPhone, payment.label) ?: return clean
    return clean.copy(label = if (payment.genericLabel) name.take(70) else payment.label,
        category = Category.Contacts)
}
