package io.github.warleysr.dechainer.data

import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.app.admin.DevicePolicyManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.IInterface
import android.os.Process
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import androidx.core.net.toUri
import io.github.warleysr.dechainer.DechainerApplication
import io.github.warleysr.dechainer.utils.ShizukuRunner
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import timber.log.Timber
import java.net.InetSocketAddress
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** Device-owner setup/state: Shizuku shell commands plus the [DevicePolicyManager] calls they unlock. */
object DeviceOwnerRepository {
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

    // Settings.Global private DNS keys and value (hidden API names, stable since Android 9).
    private const val PRIVATE_DNS_MODE = "private_dns_mode"
    private const val PRIVATE_DNS_SPECIFIER = "private_dns_specifier"
    private const val PRIVATE_DNS_MODE_HOSTNAME = "hostname"
    private const val DOT_PORT = 853
    private const val DOT_TIMEOUT_MS = 5_000
    private const val KEY_DNS_RESTRICTION_LIFTED = "dns_restriction_lifted"

    private val repoPrefs get() = context.getSharedPreferences("device_owner_repository", Context.MODE_PRIVATE)

    private val context = DechainerApplication.getInstance()
    private val dpm get() = DeviceAdmin.policyManager
    private val adminName get() = DeviceAdmin.component
    private val packageName = context.packageName
    private val serviceComponent = "$packageName/.DechainerAccessibilityService"

    fun isDeviceOwner(): Boolean = dpm.isDeviceOwnerApp(packageName)

    fun isShizukuInstalled(): Boolean {
        return try {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0) != null
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun installShizuku() {
        val intent = try {
            Intent(Intent.ACTION_VIEW, "market://details?id=$SHIZUKU_PACKAGE".toUri())
                .apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
        } catch (e: ActivityNotFoundException) {
            Intent(
                Intent.ACTION_VIEW,
                "https://play.google.com/store/apps/details?id=$SHIZUKU_PACKAGE".toUri(),
            ).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
        }
        context.startActivity(intent)
    }

    fun openShizukuSetupGuide() {
        val intent = Intent(
            Intent.ACTION_VIEW,
            "https://shizuku.rikka.app/guide/setup/".toUri(),
        ).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
        context.startActivity(intent)
    }

    fun checkShizukuPermission(): Boolean {
        if (Shizuku.isPreV11()) return false
        return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }

    fun getUserId(): Int = Process.myUid() / 100000

    @SuppressLint("PrivateApi")
    fun <T> withShizukuDevicePolicyManager(action: (DevicePolicyManager) -> T): T {
        val manager = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val field = manager.javaClass.getDeclaredField("mService").apply { isAccessible = true }
        val originalService = field.get(manager) as IInterface
        val wrappedBinder = ShizukuBinderWrapper(originalService.asBinder())
        val stubClass = Class.forName("android.app.admin.IDevicePolicyManager\$Stub")
        val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
        val proxiedService = asInterface.invoke(null, wrappedBinder)

        field.set(manager, proxiedService)
        return try {
            action(manager)
        } finally {
            try {
                field.set(manager, originalService)
            } catch (_: Throwable) {
            }
        }
    }

    @SuppressLint("PrivateApi")
    private fun DevicePolicyManager.forceUpdateUserSetupComplete(userId: Int) {
        val clazz = this::class.java
        runCatching {
            clazz.getDeclaredMethod("forceUpdateUserSetupComplete", Int::class.javaPrimitiveType!!)
                .also { it.isAccessible = true }.invoke(this, userId)
        }.onFailure {
            runCatching {
                clazz.getDeclaredMethod("forceUpdateUserSetupComplete")
                    .also { it.isAccessible = true }.invoke(this)
            }
        }
    }

    @SuppressLint("PrivateApi")
    private fun DevicePolicyManager.setActiveAdminCompat(receiver: ComponentName, refreshing: Boolean, userId: Int) {
        val clazz = this::class.java
        val method3 = clazz.methods.firstOrNull {
            it.name == "setActiveAdmin" && it.parameterTypes.size == 3 &&
                    it.parameterTypes[0] == ComponentName::class.java &&
                    it.parameterTypes[1] == java.lang.Boolean.TYPE &&
                    it.parameterTypes[2] == java.lang.Integer.TYPE
        } ?: clazz.declaredMethods.firstOrNull {
            it.name == "setActiveAdmin" && it.parameterTypes.size == 3 &&
                    it.parameterTypes[0] == ComponentName::class.java &&
                    it.parameterTypes[1] == java.lang.Boolean.TYPE &&
                    it.parameterTypes[2] == java.lang.Integer.TYPE
        }

        if (method3 != null) {
            method3.isAccessible = true
            method3.invoke(this, receiver, refreshing, userId)
        } else {
            val method2 = clazz.methods.firstOrNull {
                it.name == "setActiveAdmin" && it.parameterTypes.size == 2 &&
                        it.parameterTypes[0] == ComponentName::class.java &&
                        it.parameterTypes[1] == java.lang.Boolean.TYPE
            } ?: clazz.declaredMethods.firstOrNull {
                it.name == "setActiveAdmin" && it.parameterTypes.size == 2 &&
                        it.parameterTypes[0] == ComponentName::class.java &&
                        it.parameterTypes[1] == java.lang.Boolean.TYPE
            }
            method2?.isAccessible = true
            method2?.invoke(this, receiver, refreshing)
        }
    }

    @SuppressLint("PrivateApi")
    private fun DevicePolicyManager.setDeviceOwnerCompat(who: ComponentName, ownerName: String?, userId: Int): Boolean {
        val clazz = this::class.java

        val method2 = clazz.methods.firstOrNull {
            it.name == "setDeviceOwner" && it.parameterTypes.size == 2 &&
                    it.parameterTypes[0] == ComponentName::class.java &&
                    it.parameterTypes[1] == java.lang.Integer.TYPE
        } ?: clazz.declaredMethods.firstOrNull {
            it.name == "setDeviceOwner" && it.parameterTypes.size == 2 &&
                    it.parameterTypes[0] == ComponentName::class.java &&
                    it.parameterTypes[1] == java.lang.Integer.TYPE
        }
        if (method2 != null) {
            method2.isAccessible = true
            val res = method2.invoke(this, who, userId)
            return (res as? Boolean) ?: true
        }

        val method3 = clazz.methods.firstOrNull {
            it.name == "setDeviceOwner" && it.parameterTypes.size == 3 &&
                    it.parameterTypes[0] == ComponentName::class.java &&
                    it.parameterTypes[1] == String::class.java &&
                    it.parameterTypes[2] == java.lang.Integer.TYPE
        } ?: clazz.declaredMethods.firstOrNull {
            it.name == "setDeviceOwner" && it.parameterTypes.size == 3 &&
                    it.parameterTypes[0] == ComponentName::class.java &&
                    it.parameterTypes[1] == String::class.java &&
                    it.parameterTypes[2] == java.lang.Integer.TYPE
        }
        if (method3 != null) {
            method3.isAccessible = true
            val res = method3.invoke(this, who, ownerName, userId)
            return (res as? Boolean) ?: true
        }

        val methodLegacy = clazz.methods.firstOrNull {
            it.name == "setDeviceOwner" && it.parameterTypes.size == 2 &&
                    it.parameterTypes[0] == String::class.java &&
                    it.parameterTypes[1] == String::class.java
        } ?: clazz.declaredMethods.firstOrNull {
            it.name == "setDeviceOwner" && it.parameterTypes.size == 2 &&
                    it.parameterTypes[0] == String::class.java &&
                    it.parameterTypes[1] == String::class.java
        }
        if (methodLegacy != null) {
            methodLegacy.isAccessible = true
            val res = methodLegacy.invoke(this, who.packageName, ownerName)
            return (res as? Boolean) ?: true
        }

        return false
    }

    fun bypassUserSetupComplete(userId: Int = getUserId()): Boolean {
        val current = ShizukuRunner.exec("settings", "--user", "$userId", "get", "secure", "user_setup_complete")
        if (current?.output?.trim() != "1") return false
        val put = ShizukuRunner.exec("settings", "--user", "$userId", "put", "secure", "user_setup_complete", "0")
        if (put == null || put.exitCode != 0) return false
        refreshUserSetupComplete(userId)
        return true
    }

    fun restoreUserSetupComplete(userId: Int = getUserId()) {
        ShizukuRunner.exec("settings", "--user", "$userId", "put", "secure", "user_setup_complete", "1")
        refreshUserSetupComplete(userId)
    }

    fun refreshUserSetupComplete(userId: Int = getUserId()) {
        runCatching {
            withShizukuDevicePolicyManager { manager ->
                manager.forceUpdateUserSetupComplete(userId)
            }
        }.onFailure {
            Timber.w(it, "forceUpdateUserSetupComplete failed (may not be supported on this Android version)")
        }
    }

    fun restoreStuckUserSetupComplete() {
        if (!Shizuku.pingBinder() || !checkShizukuPermission()) return
        val userId = getUserId()
        val setup = ShizukuRunner.exec("settings", "--user", "$userId", "get", "secure", "user_setup_complete")?.output?.trim()
        if (setup != "0") return
        val provisioned = ShizukuRunner.exec("settings", "--user", "$userId", "get", "global", "device_provisioned")?.output?.trim()
        if (provisioned != "1") return
        restoreUserSetupComplete(userId)
    }

    /** Removes device-owner status, or requests it via Shizuku with setup bypass — returns the command output. */
    fun processDeviceOwnerPrivileges(remove: Boolean = false): String {
        if (remove && dpm.isAdminActive(adminName)) {
            dpm.clearDeviceOwnerApp(packageName)
            return ""
        }

        val userId = getUserId()
        val bypassed = bypassUserSetupComplete(userId)
        var commandOutput = ""

        try {
            var success = false
            runCatching {
                withShizukuDevicePolicyManager { wrappedDpm ->
                    wrappedDpm.setActiveAdminCompat(adminName, true, userId)
                    success = wrappedDpm.setDeviceOwnerCompat(adminName, null, userId)
                }
            }.onFailure {
                Timber.w(it, "Direct binder setDeviceOwner failed, trying shell command")
            }

            if (!success && !dpm.isDeviceOwnerApp(packageName)) {
                ShizukuRunner.command(
                    command = "dpm set-device-owner $packageName/.DechainerDeviceAdminReceiver",
                    listener = object : ShizukuRunner.CommandResultListener {
                        override fun onCommandResult(output: String, done: Boolean) {
                            println("Output: $output Done: $done")
                            if (output.isNotBlank()) {
                                commandOutput = output.trim()
                            }
                        }
                        override fun onCommandError(error: String) {
                            Log.e("Shizuku", error)
                            if (error.isNotBlank()) {
                                commandOutput = if (commandOutput.isNotBlank()) {
                                    "$commandOutput\n${error.trim()}"
                                } else {
                                    error.trim()
                                }
                            }
                        }
                    })
            }
        } finally {
            if (bypassed) {
                restoreUserSetupComplete(userId)
            }
        }

        val granted = dpm.isDeviceOwnerApp(packageName)
        if (granted) {
            ColorFilterController.grantPermissionViaShizuku(context)
            BatteryOptimization.grantViaShizuku(context)
        }
        return commandOutput
    }

    /**
     * Forces the device-wide private DNS host. Android refuses the device-owner API while any profile is
     * unaffiliated with the device owner (e.g. an employer's work profile), so in that case the setting is
     * written directly instead.
     */
    fun setPrivateDNS(host: String): Int = try {
        dpm.setGlobalPrivateDnsModeSpecifiedHost(adminName, host)
    } catch (e: SecurityException) {
        Timber.w(e, "setGlobalPrivateDns refused (unaffiliated profiles); writing the setting directly")
        setPrivateDnsDirectly(host)
    }

    private fun setPrivateDnsDirectly(host: String): Int {
        // The device-owner API checks the host serves DNS-over-TLS; writing the setting doesn't, and a
        // host that doesn't would cut the device off from DNS, so check it here first.
        if (!isPrivateDnsHostServing(host)) return DevicePolicyManager.PRIVATE_DNS_SET_ERROR_HOST_NOT_SERVING

        // Writes to these settings are refused while DISALLOW_CONFIG_PRIVATE_DNS is on, so lift our own
        // restriction for the write and always put it back.
        val restricted = dpm.getUserRestrictions(adminName).getBoolean(UserManager.DISALLOW_CONFIG_PRIVATE_DNS)
        if (restricted) {
            // Recorded first, so restoreLiftedPrivateDnsRestriction() can put it back if the process dies
            // mid-write.
            repoPrefs.edit(commit = true) { putBoolean(KEY_DNS_RESTRICTION_LIFTED, true) }
            dpm.clearUserRestriction(adminName, UserManager.DISALLOW_CONFIG_PRIVATE_DNS)
        }
        return try {
            val resolver = context.contentResolver
            val written = Settings.Global.putString(resolver, PRIVATE_DNS_SPECIFIER, host) &&
                Settings.Global.putString(resolver, PRIVATE_DNS_MODE, PRIVATE_DNS_MODE_HOSTNAME)
            if (written) DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR
            else DevicePolicyManager.PRIVATE_DNS_SET_ERROR_FAILURE_SETTING
        } catch (e: SecurityException) {
            Timber.e(e, "Writing private DNS settings failed (WRITE_SECURE_SETTINGS missing?)")
            DevicePolicyManager.PRIVATE_DNS_SET_ERROR_FAILURE_SETTING
        } finally {
            if (restricted) {
                dpm.addUserRestriction(adminName, UserManager.DISALLOW_CONFIG_PRIVATE_DNS)
                repoPrefs.edit(commit = true) { remove(KEY_DNS_RESTRICTION_LIFTED) }
            }
        }
    }

    /** Puts back a private-DNS restriction the direct write lifted, if the process died before restoring it. */
    fun restoreLiftedPrivateDnsRestriction() {
        if (!repoPrefs.getBoolean(KEY_DNS_RESTRICTION_LIFTED, false)) return
        if (isDeviceOwner()) dpm.addUserRestriction(adminName, UserManager.DISALLOW_CONFIG_PRIVATE_DNS)
        repoPrefs.edit(commit = true) { remove(KEY_DNS_RESTRICTION_LIFTED) }
    }

    /**
     * Whether [host] completes a TLS handshake on the DNS-over-TLS port. Blocking; call off the main
     * thread.
     */
    private fun isPrivateDnsHostServing(host: String): Boolean = runCatching {
        (SSLSocketFactory.getDefault().createSocket() as SSLSocket).use { socket ->
            socket.soTimeout = DOT_TIMEOUT_MS
            socket.connect(InetSocketAddress(host, DOT_PORT), DOT_TIMEOUT_MS)
            socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            socket.startHandshake()
            true
        }
    }.getOrElse {
        Timber.w(it, "Private DNS host $host failed the DNS-over-TLS check")
        false
    }

    fun getPrivateDNS(): String? {
        if (dpm.getGlobalPrivateDnsMode(adminName) != DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME)
            return null
        return dpm.getGlobalPrivateDnsHost(adminName)
    }

    fun getAllAccountsViaShizuku(): List<Pair<String, String>> {
        val accounts = mutableListOf<Pair<String, String>>()
        try {
            ShizukuRunner.command(
                command = "dumpsys account",
                listener = object : ShizukuRunner.CommandResultListener {
                    override fun onCommandResult(output: String, done: Boolean) {
                        val regex = " {4}Account \\{name=(.*?), type=(.*?)\\}".toRegex()

                        output.lines().forEach { line ->
                            val match = regex.find(line)
                            if (match != null) {
                                val accountName = match.groupValues[1]
                                val accountType = match.groupValues[2]
                                accounts.add(Pair(accountType, accountName))
                            }
                        }

                        println("Output: \n$output")
                    }
                    override fun onCommandError(error: String) {
                        Log.e("Shizuku", error)
                    }
                })

        } catch (e: Exception) {
            Log.e("ShizukuError", "Erro ao buscar contas", e)
        }
        return accounts
    }

    fun getAppNameFromAccountType(context: Context, accountType: String): String {
        val am = AccountManager.get(context)
        val packManager = context.packageManager

        val authenticators = am.authenticatorTypes

        val auth = authenticators.find { it.type == accountType }

        return if (auth != null) {
            try {
                val appInfo = packManager.getApplicationInfo(auth.packageName, 0)
                packManager.getApplicationLabel(appInfo).toString()
            } catch (e: Exception) {
                accountType
            }
        } else {
            accountType
        }
    }


    private fun listOwners(): String? =
        runCatching { ShizukuRunner.exec("dpm list-owners") }.getOrNull()?.takeIf { it.exitCode == 0 }?.output

    /**
     * Reads the device owner from `dpm list-owners`. Only the `DeviceOwner` line counts: a managed
     * profile's admin is listed too, as `ProfileOwner`, and isn't a device owner.
     */
    internal fun parseDeviceOwner(dpmOutput: String): Pair<String, String>? {
        val line = dpmOutput.lines().firstOrNull { ",DeviceOwner" in it } ?: return null
        val componentPath = line.substringAfter("admin=", "").substringBefore(",", "")
        if (!componentPath.contains("/")) return null

        val parts = componentPath.split("/")
        val packageName = parts[0].trim()
        var receiverName = parts[1].trim()
        if (receiverName.startsWith(".")) {
            receiverName = "$packageName/$receiverName"
        }
        return Pair(packageName, receiverName)
    }

    /**
     * What device-owner setup needs to know about the device: users that block it, profiles the user may
     * keep, and any existing device owner.
     */
    data class OtherUsers(
        val status: Status,
        val blocking: List<String>,
        val keepable: List<ProfileChoices.Profile>,
        val deviceOwner: Pair<String, String>? = null
    ) {
        enum class Status {
            /** Every user's type was read; [keepable] is complete. */
            CLASSIFIED,
            /** Types couldn't be read, so every other user is in [blocking] and nothing is keepable. */
            UNCLASSIFIED,
            /** Users couldn't be read at all; setup must stay blocked. */
            UNREADABLE
        }
    }

    /**
     * Reads the device's other users and owners. Blocking (Shizuku shell calls): call off the main thread.
     * Fails closed: see [OtherUsers.Status].
     */
    fun getOtherUsers(): OtherUsers {
        val owners = listOwners()
        val deviceOwner = owners?.let(::parseDeviceOwner)
        val verbose = runCatching { ShizukuRunner.exec("cmd user list -v") }.getOrNull()
        if (verbose?.exitCode == 0) {
            parseOtherUsers(verbose.output, parseProfileOwners(owners.orEmpty()))
                ?.let { return it.copy(deviceOwner = deviceOwner) }
        }
        val legacy = runCatching { ShizukuRunner.exec("pm list users") }.getOrNull()
        val legacyNames = legacy?.takeIf { it.exitCode == 0 }?.let { parseLegacyUserNames(it.output) }
        if (legacyNames != null) {
            return OtherUsers(OtherUsers.Status.UNCLASSIFIED, legacyNames, emptyList(), deviceOwner)
        }
        return OtherUsers(OtherUsers.Status.UNREADABLE, emptyList(), emptyList(), deviceOwner)
    }

    // A user line of `cmd user list -v`, e.g.:
    // "1: id=10, name=Work profile, type=profile.MANAGED, flags=… (parentId=0) …"
    private val USER_LINE = Regex("""\bid=(\d+), name=(.*)""")
    // The last "type=…, flags=" on a line is the real one: a user's name could contain text that looks like
    // a type. A name with a line break would spill a "type=" onto a line without "id=", which fails the read.
    private val USER_TYPE = Regex(""".*, type=([\w.]+), flags=""")
    private val LEGACY_USER_LINE = Regex("""UserInfo\{(\d+):([^:]+):""")
    private val PROFILE_OWNER_LINE = Regex("""User\s+(\d+): admin=([\w.]+)/[^,]+,ProfileOwner""")

    /**
     * Classifies the users in `cmd user list -v` output, or returns null if the owner (user 0) isn't listed,
     * any other user's type can't be read, or a type appears outside a user line. Only Android's own types
     * count, never vendor names or ids: managed (`profile.MANAGED`) and clone (`profile.CLONE`) profiles with a
     * parent may be kept; every other user or profile type (secondary, guest, private space, unknown) blocks,
     * since each would be a space outside every restriction.
     */
    internal fun parseOtherUsers(userList: String, ownerByUser: Map<Int, String>): OtherUsers? {
        val blocking = mutableListOf<String>()
        val keepable = mutableListOf<ProfileChoices.Profile>()
        var ownerListed = false
        for (line in userList.lines()) {
            val match = USER_LINE.find(line)
            if (match == null) {
                if ("type=" in line) return null
                continue
            }
            val id = match.groupValues[1].toInt()
            if (id == 0) {
                ownerListed = true
                continue
            }
            val type = USER_TYPE.find(line)?.groupValues?.get(1) ?: return null
            val name = match.groupValues[2].substringBeforeLast(", type=")
            val kind = when (type) {
                "profile.MANAGED" -> ProfileChoices.Kind.MANAGED
                "profile.CLONE" -> ProfileChoices.Kind.CLONE
                else -> null
            }
            if (kind != null && "(parentId=" in line) keepable += ProfileChoices.Profile(id, name, kind, ownerByUser[id])
            else blocking += name
        }
        return if (ownerListed) OtherUsers(OtherUsers.Status.CLASSIFIED, blocking, keepable) else null
    }

    /**
     * Names of all other users in `pm list users` output, which has no types: every one blocks. Null if the
     * owner (user 0) isn't listed, since then the output wasn't understood.
     */
    internal fun parseLegacyUserNames(pmOutput: String): List<String>? {
        val users = LEGACY_USER_LINE.findAll(pmOutput).toList()
        if (users.none { it.groupValues[1] == "0" }) return null
        return users.filter { it.groupValues[1] != "0" }.map { it.groupValues[2] }
    }

    /** Package of each user's profile owner, from `dpm list-owners`. */
    internal fun parseProfileOwners(dpmOutput: String): Map<Int, String> =
        PROFILE_OWNER_LINE.findAll(dpmOutput).associate { it.groupValues[1].toInt() to it.groupValues[2] }

    fun getAccessibilityServices(): String {
        var services = ""
        ShizukuRunner.command(
            "settings get secure enabled_accessibility_services",
            listener = object : ShizukuRunner.CommandResultListener {
                override fun onCommandResult(output: String, done: Boolean) {
                    println("Output: $output Done: $done")
                    services = output
                }

                override fun onCommandError(error: String) {
                    Log.e("Shizuku", error)
                }
            })
        return services.replace("\n", "")
    }

    fun isAccessibilityGranted(): Boolean {
        return getAccessibilityServices().contains(".DechainerAccessibilityService")
    }

    fun changeAccessibilityPermission(grant: Boolean) {
        var services = getAccessibilityServices()
        val isGranted = isAccessibilityGranted()

        if (grant && !isGranted) {
            if (services.isNotEmpty())
                services += ":"
            services += serviceComponent
        }
        else if (!grant && isGranted) {
            services = "'null'"
        }

        ShizukuRunner.command(
            "settings put secure enabled_accessibility_services $services",
            listener = object : ShizukuRunner.CommandResultListener {
                override fun onCommandResult(output: String, done: Boolean) {
                    println("Output: $output Done: $done")
                }

                override fun onCommandError(error: String) {
                    Log.e("Shizuku", error)
                }
            })

        ShizukuRunner.command(
            "settings put secure accessibility_enabled 1",
            listener = object : ShizukuRunner.CommandResultListener {
                override fun onCommandResult(output: String, done: Boolean) {
                    println("Output: $output Done: $done")
                }

                override fun onCommandError(error: String) {
                    Log.e("Shizuku", error)
                }
            })

        if (grant) {
            ColorFilterController.grantPermissionViaShizuku(context)
            BatteryOptimization.grantViaShizuku(context)
        }
    }
}
