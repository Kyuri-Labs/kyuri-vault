package com.kyuri.vault.app.vault

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.kyuri.vault.app.R
import com.kyuri.vault.entries.EntryType
import com.kyuri.vault.entries.WifiSecurity
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.time.Instant

/**
 * A modification date in the date format of [locale] (medium style: "3 dic 2026" in Spanish, "Dec 3, 2026" in
 * English), in the time zone [zone] of the device. Formatting is a UI concern, so it lives in the app and not in
 * the SDK, which only returns the [Instant].
 */
internal fun formatModifiedDate(instant: Instant, locale: Locale, zone: ZoneId = ZoneId.systemDefault()): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(locale)
        .format(java.time.Instant.ofEpochMilli(instant.toEpochMilliseconds()).atZone(zone))

/** Label of an entry type: the item's right-hand label and the filter chip. */
@get:StringRes
internal val EntryType.labelRes: Int
    get() = when (this) {
        EntryType.LOGIN -> R.string.entry_type_login
        EntryType.CARD -> R.string.entry_type_card
        EntryType.WIFI -> R.string.entry_type_wifi
        EntryType.NOTE -> R.string.entry_type_note
    }

/** Round icon of an entry type. Decorative: the type label next to it says the same. */
@get:DrawableRes
internal val EntryType.iconRes: Int
    get() = when (this) {
        EntryType.LOGIN -> R.drawable.ic_type_login
        EntryType.CARD -> R.drawable.ic_type_card
        EntryType.WIFI -> R.drawable.ic_type_wifi
        EntryType.NOTE -> R.drawable.ic_type_note
    }

/** Second line of a Wi-Fi item. The protocol names are not translated; "Abierta" ("Open") is. */
@get:StringRes
internal val WifiSecurity.labelRes: Int
    get() = when (this) {
        WifiSecurity.WPA3 -> R.string.vault_subtitle_wifi_wpa3
        WifiSecurity.WPA2 -> R.string.vault_subtitle_wifi_wpa2
        WifiSecurity.WEP -> R.string.vault_subtitle_wifi_wep
        WifiSecurity.OPEN -> R.string.vault_subtitle_wifi_open
    }
