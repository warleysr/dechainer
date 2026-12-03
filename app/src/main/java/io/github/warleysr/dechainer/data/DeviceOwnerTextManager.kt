package io.github.warleysr.dechainer.data

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import androidx.core.content.edit
import io.github.warleysr.dechainer.DechainerApplication
import timber.log.Timber

/** Snapshot of all user-visible texts configurable by a Device Owner via [DevicePolicyManager]. */
data class DeviceOwnerTexts(
    val organizationName: String = "",
    val lockScreenInfo: String = "",
    val shortSupportMessage: String = "",
    val longSupportMessage: String = "",
    val startUserSessionMessage: String = "",
    val endUserSessionMessage: String = "",
) {
    val hasAnyCustomText: Boolean
        get() = organizationName.isNotEmpty() ||
            lockScreenInfo.isNotEmpty() ||
            shortSupportMessage.isNotEmpty() ||
            longSupportMessage.isNotEmpty() ||
            startUserSessionMessage.isNotEmpty() ||
            endUserSessionMessage.isNotEmpty()

    fun valueFor(field: DeviceOwnerTextManager.Field): String = when (field) {
        DeviceOwnerTextManager.Field.ORGANIZATION_NAME -> organizationName
        DeviceOwnerTextManager.Field.LOCK_SCREEN_INFO -> lockScreenInfo
        DeviceOwnerTextManager.Field.SHORT_SUPPORT_MESSAGE -> shortSupportMessage
        DeviceOwnerTextManager.Field.LONG_SUPPORT_MESSAGE -> longSupportMessage
        DeviceOwnerTextManager.Field.START_USER_SESSION_MESSAGE -> startUserSessionMessage
        DeviceOwnerTextManager.Field.END_USER_SESSION_MESSAGE -> endUserSessionMessage
    }
}

/** Reads, updates, and resets all Device Owner text policies via [DevicePolicyManager]. */
object DeviceOwnerTextManager {

    private const val PREFS_NAME = "device_owner_texts_prefs"
    private const val KEY_ORGANIZATION_NAME = "organization_name"

    enum class Field {
        ORGANIZATION_NAME,
        LOCK_SCREEN_INFO,
        SHORT_SUPPORT_MESSAGE,
        LONG_SUPPORT_MESSAGE,
        START_USER_SESSION_MESSAGE,
        END_USER_SESSION_MESSAGE,
    }

    private fun prefs() = runCatching {
        DechainerApplication.getInstance().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }.getOrNull()

    fun normalize(value: String?): String? =
        value?.trim()?.takeIf { it.isNotEmpty() }

    fun readAll(
        dpm: DevicePolicyManager = DeviceAdmin.policyManager,
        admin: ComponentName = DeviceAdmin.component,
    ): DeviceOwnerTexts = DeviceOwnerTexts(
        organizationName = readOrganizationName(dpm, admin),
        lockScreenInfo = safeRead("lockScreenInfo") { dpm.deviceOwnerLockScreenInfo },
        shortSupportMessage = safeRead("shortSupportMessage") { dpm.getShortSupportMessage(admin) },
        longSupportMessage = safeRead("longSupportMessage") { dpm.getLongSupportMessage(admin) },
        startUserSessionMessage = safeRead("startUserSessionMessage") { dpm.getStartUserSessionMessage(admin) },
        endUserSessionMessage = safeRead("endUserSessionMessage") { dpm.getEndUserSessionMessage(admin) },
    )

    private fun readOrganizationName(dpm: DevicePolicyManager, admin: ComponentName): String {
        // On Android, DevicePolicyManager.getOrganizationName(ComponentName) can throw
        // SecurityException or return null when called by a Device Owner (it is restricted to
        // Profile Owners on several API levels). Fall back to our locally persisted value.
        val systemValue = runCatching { dpm.getOrganizationName(admin)?.toString() }.getOrNull()
        if (!systemValue.isNullOrEmpty()) return systemValue
        return prefs()?.getString(KEY_ORGANIZATION_NAME, null).orEmpty()
    }

    fun updateField(
        field: Field,
        value: String?,
        dpm: DevicePolicyManager = DeviceAdmin.policyManager,
        admin: ComponentName = DeviceAdmin.component,
    ): Boolean {
        val normalized = normalize(value)
        return runCatching {
            when (field) {
                Field.ORGANIZATION_NAME -> {
                    dpm.setOrganizationName(admin, normalized)
                    prefs()?.edit {
                        if (normalized != null) putString(KEY_ORGANIZATION_NAME, normalized)
                        else remove(KEY_ORGANIZATION_NAME)
                    }
                }
                Field.LOCK_SCREEN_INFO -> dpm.setDeviceOwnerLockScreenInfo(admin, normalized)
                Field.SHORT_SUPPORT_MESSAGE -> dpm.setShortSupportMessage(admin, normalized)
                Field.LONG_SUPPORT_MESSAGE -> dpm.setLongSupportMessage(admin, normalized)
                Field.START_USER_SESSION_MESSAGE -> dpm.setStartUserSessionMessage(admin, normalized)
                Field.END_USER_SESSION_MESSAGE -> dpm.setEndUserSessionMessage(admin, normalized)
            }
            true
        }.getOrElse { error ->
            Timber.w(error, "Failed to update Device Owner text field %s", field)
            false
        }
    }

    fun resetAll(
        dpm: DevicePolicyManager = DeviceAdmin.policyManager,
        admin: ComponentName = DeviceAdmin.component,
    ): Boolean {
        var allSucceeded = true
        for (field in Field.entries) {
            if (!updateField(field, null, dpm, admin)) {
                allSucceeded = false
            }
        }
        return allSucceeded
    }

    private inline fun safeRead(name: String, block: () -> CharSequence?): String =
        runCatching { block()?.toString().orEmpty() }.getOrElse { error ->
            Timber.w(error, "Failed to read Device Owner text field %s", name)
            ""
        }
}
