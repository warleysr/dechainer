package io.github.warleysr.dechainer.viewmodels

import android.content.Context
import android.content.RestrictionEntry
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.warleysr.dechainer.DechainerApplication
import io.github.warleysr.dechainer.data.AppRepository
import io.github.warleysr.dechainer.data.DeviceOwnerRepository
import io.github.warleysr.dechainer.data.DeviceOwnerTextManager
import io.github.warleysr.dechainer.data.DeviceOwnerTexts
import io.github.warleysr.dechainer.data.ProfileChoices
import rikka.shizuku.Shizuku
import rikka.shizuku.Shizuku.OnRequestPermissionResultListener

class DeviceOwnerViewModel : ViewModel() {

    private var shizukuPermission = mutableStateOf(
        Shizuku.pingBinder() && DeviceOwnerRepository.checkShizukuPermission()
    )
    private var isDeviceOwner = mutableStateOf(DeviceOwnerRepository.isDeviceOwner())

    private val requestResultPermissionListener =
        OnRequestPermissionResultListener { requestCode: Int, grantResult: Int ->
            shizukuPermission.value = grantResult == PackageManager.PERMISSION_GRANTED
        }

    fun addShizukuListener() {
        Shizuku.addRequestPermissionResultListener(requestResultPermissionListener)
    }

    fun removeShizukuListener() {
        Shizuku.removeRequestPermissionResultListener(requestResultPermissionListener)
    }

    fun isShizukuPermissionGranted() = shizukuPermission.value

    fun isDeviceOwner() = isDeviceOwner.value

    fun isShizukuInstalled() = DeviceOwnerRepository.isShizukuInstalled()

    fun installShizuku() = DeviceOwnerRepository.installShizuku()

    fun openShizukuSetupGuide() = DeviceOwnerRepository.openShizukuSetupGuide()

    fun removeDeviceOwner() = processDeviceOwnerPrivileges(remove = true)

    fun processDeviceOwnerPrivileges(
        remove: Boolean = false,
        onComplete: ((String) -> Unit)? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!remove) {
                // Users may have changed since the screen was shown (e.g. a profile added meanwhile): re-check.
                val context = DechainerApplication.getInstance()
                val users = DeviceOwnerRepository.getOtherUsers()
                if (!canGrant(context, users)) {
                    withContext(Dispatchers.Main) {
                        show(context, users)
                        onComplete?.invoke("")
                    }
                    return@launch
                }
            }
            val output = DeviceOwnerRepository.processDeviceOwnerPrivileges(remove)
            val granted = DeviceOwnerRepository.isDeviceOwner()
            withContext(Dispatchers.Main) {
                isDeviceOwner.value = granted
                onComplete?.invoke(output)
            }
        }
    }

    fun setPrivateDNS(host: String): Int = DeviceOwnerRepository.setPrivateDNS(host)

    fun getPrivateDNS(): String? = DeviceOwnerRepository.getPrivateDNS()

    fun getAllAccountsViaShizuku(): List<Pair<String, String>> = DeviceOwnerRepository.getAllAccountsViaShizuku()

    fun getAppNameFromAccountType(context: Context, accountType: String): String =
        DeviceOwnerRepository.getAppNameFromAccountType(context, accountType)

    /** Other users and profiles, loaded off the main thread by [refreshOtherUsers]; null until loaded. */
    var otherUsers by mutableStateOf<DeviceOwnerRepository.OtherUsers?>(null)
        private set

    /** Keepable profiles that still need the user's keep/remove decision. */
    var undecidedProfiles by mutableStateOf<List<ProfileChoices.Profile>>(emptyList())
        private set

    fun refreshOtherUsers(context: Context) {
        viewModelScope.launch { show(context, withContext(Dispatchers.IO) { DeviceOwnerRepository.getOtherUsers() }) }
    }

    private fun show(context: Context, users: DeviceOwnerRepository.OtherUsers) {
        // Only a complete read can tell a removed profile from one that just wasn't classified.
        if (users.status == DeviceOwnerRepository.OtherUsers.Status.CLASSIFIED) {
            ProfileChoices.forgetMissing(context, users.keepable)
        }
        otherUsers = users
        undecidedProfiles = ProfileChoices.undecided(context, users.keepable)
    }

    /** Whether [users] still allow granting device owner: nothing blocking, undecided or already owning. */
    private fun canGrant(context: Context, users: DeviceOwnerRepository.OtherUsers): Boolean =
        users.status != DeviceOwnerRepository.OtherUsers.Status.UNREADABLE &&
            users.blocking.isEmpty() &&
            users.deviceOwner == null &&
            ProfileChoices.undecided(context, users.keepable).isEmpty()

    fun keepProfiles(context: Context, profiles: List<ProfileChoices.Profile>) {
        profiles.forEach { ProfileChoices.keep(context, it) }
        undecidedProfiles = ProfileChoices.undecided(context, otherUsers?.keepable.orEmpty())
    }

    fun changeAccessibilityPermission(grant: Boolean) = DeviceOwnerRepository.changeAccessibilityPermission(grant)

    fun getApplicationRestrictions(packageName: String): Bundle =
        AppRepository.getApplicationRestrictions(packageName)

    fun setApplicationRestrictions(packageName: String, restrictions: Bundle, merge: Boolean = false) =
        AppRepository.setApplicationRestrictions(packageName, restrictions, merge)

    fun getAvailableRestrictions(packageName: String): List<RestrictionEntry> =
        AppRepository.getAvailableRestrictions(packageName)

    fun loadDeviceOwnerTexts(): DeviceOwnerTexts = DeviceOwnerTextManager.readAll()

    fun updateDeviceOwnerText(field: DeviceOwnerTextManager.Field, value: String?): Boolean =
        DeviceOwnerTextManager.updateField(field, value)

    fun resetAllDeviceOwnerTexts(): Boolean = DeviceOwnerTextManager.resetAll()
}
