package io.github.warleysr.dechainer.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.os.UserManager
import android.provider.OpenableColumns
import androidx.core.content.edit
import io.github.warleysr.dechainer.models.SuspensionReason
import io.github.warleysr.dechainer.notifications.ApkUpdateResultReceiver
import io.github.warleysr.dechainer.security.SecurityManager
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * Lets an APK picked from the lock screen replace an app that is already installed, while new apps
 * stay blocked. The unknown sources restrictions are lifted only for the duration of the install
 * and put back once its result arrives.
 */
object ApkUpdateInstaller {
    const val EXTRA_PACKAGE = "io.github.warleysr.dechainer.extra.APK_UPDATE_PACKAGE"
    const val EXTRA_IS_DOWNGRADE = "io.github.warleysr.dechainer.extra.APK_UPDATE_IS_DOWNGRADE"
    const val EXTRA_DOWNGRADE_SESSION_ID = "io.github.warleysr.dechainer.extra.APK_DOWNGRADE_SESSION_ID"

    private const val PREFS_NAME = "security_prefs"
    private const val KEY_RESTORE_RESTRICTIONS = "apk_update_restore_restrictions"
    private const val KEY_ACTIVE_UPDATE_PACKAGES = "apk_update_active_packages"
    private const val KEY_RESTRICTION_LIFT_END_ELAPSED = "apk_update_lift_end_elapsed"
    private const val KEY_RESTORE_UNINSTALL_BLOCKED = "apk_update_restore_uninstall_blocked"
    private const val KEY_RESTORE_SUSPENDED = "apk_update_restore_suspended"
    private const val KEY_RESTORE_HIDDEN = "apk_update_restore_hidden"

    private const val POST_RESTORE_GRACE_MS = 10_000L

    private const val INSTALL_REQUEST_DOWNGRADE = 0x00000080
    private const val INSTALL_ALLOW_DOWNGRADE = 0x00100000

    internal const val MAX_APK_SIZE_BYTES = 512L * 1024L * 1024L
    internal const val MAX_COPY_DURATION_MS = 30_000L

    private val unknownSourcesRestrictions = listOf(
        UserManager.DISALLOW_INSTALL_APPS,
        UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
        UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY,
        "no_non_market_app_by_knox"
    )

    private val downgradeRestrictions = unknownSourcesRestrictions + UserManager.DISALLOW_UNINSTALL_APPS

    sealed interface Inspection {
        data class Update(
            val file: File,
            val packageName: String,
            val label: String,
            val icon: Drawable?,
            val installedVersion: String,
            val newVersion: String,
            val isDowngrade: Boolean = false,
            val requiresUninstall: Boolean = false
        ) : Inspection

        data class UpdateBlocked(
            val packageName: String,
            val label: String
        ) : Inspection

        data object SignatureMismatch : Inspection
        data object NewApp : Inspection
        data object Invalid : Inspection
    }

    /**
     * Whether installing APKs is blocked, which is the only case where this updater is useful.
     * Restrictions lifted by an update still in progress count as active.
     */
    fun isUnknownSourcesRestricted(context: Context): Boolean {
        val dpm = DeviceAdmin.policyManager
        val admin = DeviceAdmin.component
        if (!dpm.isAdminActive(admin)) return false

        val pending = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_RESTORE_RESTRICTIONS, null)
        if (!pending.isNullOrEmpty()) return true

        val active = dpm.getUserRestrictions(admin)
        return unknownSourcesRestrictions.any { active.getBoolean(it) }
    }

    fun inspect(context: Context, uri: Uri): Inspection {
        val reportedSize = queryUriSize(context, uri)
        if (reportedSize != null && reportedSize > MAX_APK_SIZE_BYTES) {
            return Inspection.Invalid
        }

        val dir = File(context.cacheDir, "apk_update").apply { mkdirs() }
        val file = File.createTempFile("update", ".apk", dir)
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)!!.use { input ->
                file.outputStream().use { output ->
                    copyStreamBounded(input, output)
                }
            }
        }.getOrDefault(false)
        if (!copied) return Inspection.Invalid.also { file.delete() }
        return inspectFile(context, file)
    }

    private fun queryUriSize(context: Context, uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) {
                cursor.getLong(idx)
            } else {
                null
            }
        }
    }.getOrNull()

    internal fun copyStreamBounded(
        input: InputStream,
        output: OutputStream,
        maxBytes: Long = MAX_APK_SIZE_BYTES,
        maxDurationMs: Long = MAX_COPY_DURATION_MS
    ): Boolean {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        val deadlineNanos = System.nanoTime() + maxDurationMs * 1_000_000L
        while (true) {
            if (System.nanoTime() > deadlineNanos) return false
            val read = input.read(buffer)
            if (read < 0) return true
            total += read
            if (total > maxBytes) return false
            output.write(buffer, 0, read)
        }
    }

    fun inspectFile(context: Context, file: File): Inspection {
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(file.path, 0)
            ?: return Inspection.Invalid.also { file.delete() }
        val installed = installedInfo(context, archive.packageName)
            ?: return Inspection.NewApp.also { file.delete() }

        val appInfo = installed.applicationInfo
        val label = appInfo?.loadLabel(pm)?.toString() ?: archive.packageName
        if (archive.packageName != context.packageName && AppRepository.isUpdateBlocked(archive.packageName)) {
            file.delete()
            return Inspection.UpdateBlocked(
                packageName = archive.packageName,
                label = label
            )
        }

        if (!hasMatchingSignature(context, archive.packageName, file)) {
            file.delete()
            return Inspection.SignatureMismatch
        }

        val isDowngrade = archive.longVersionCode < installed.longVersionCode ||
            (archive.longVersionCode == installed.longVersionCode &&
                archive.baseRevisionCode < installed.baseRevisionCode)
        val requiresUninstall = isDowngrade &&
            needsUninstallForDowngrade(context, file, archive.packageName)

        return Inspection.Update(
            file = file,
            packageName = archive.packageName,
            label = label,
            icon = appInfo?.loadIcon(pm),
            installedVersion = installed.versionName ?: installed.longVersionCode.toString(),
            newVersion = archive.versionName ?: archive.longVersionCode.toString(),
            isDowngrade = isDowngrade,
            requiresUninstall = requiresUninstall
        )
    }

    fun hasMatchingSignature(context: Context, apkFile: File): Boolean =
        hasMatchingSignature(context, context.packageName, apkFile)

    fun hasMatchingSignature(context: Context, packageName: String, apkFile: File): Boolean {
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val installed = runCatching { pm.getPackageInfo(packageName, flags) }.getOrNull()
            ?: return false
        val archive = pm.getPackageArchiveInfo(apkFile.path, flags) ?: return false

        val installedSigners = installed.signingInfo?.apkContentsSigners
        val archiveSigners = archive.signingInfo?.apkContentsSigners
        if (installedSigners.isNullOrEmpty() || archiveSigners.isNullOrEmpty()) return false

        return installedSigners.any { inst -> archiveSigners.any { arch -> inst == arch } }
    }

    fun install(context: Context, update: Inspection.Update): Boolean {
        val installer = context.packageManager.packageInstaller
        var sessionId: Int? = null

        return try {
            if (installedInfo(context, update.packageName) == null) {
                return false
            }
            if (update.packageName != context.packageName && AppRepository.isUpdateBlocked(update.packageName)) {
                return false
            }

            val uninstallFirst = update.isDowngrade &&
                needsUninstallForDowngrade(context, update.file, update.packageName)

            // Downgrading via uninstall deletes the app's private data and temporarily lifts
            // uninstall protection, so require an authenticated recovery session when configured.
            if (uninstallFirst &&
                SecurityManager.getRecoveryCode(context) != null &&
                !SecurityManager.isSessionActive()
            ) {
                return false
            }

            // Uninstalling before installing bypasses Android's own same-signature update check;
            // verify the archive is signed by the same certificate as the installed app first.
            if (uninstallFirst && !hasMatchingSignature(context, update.packageName, update.file)) {
                return false
            }

            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                .apply {
                    setAppPackageName(update.packageName)
                    if (update.isDowngrade) requestDowngrade(this)
                }

            // PackageInstallerService.createSessionInternal enforces install user restrictions,
            // so they must be lifted before creating the session.
            markActiveUpdatePackage(context, update.packageName)
            liftUnknownSourcesRestrictions(context, includeUninstall = false)
            val createdSessionId = installer.createSession(params)
            sessionId = createdSessionId

            installer.openSession(createdSessionId).use { session ->
                update.file.inputStream().use { input ->
                    session.openWrite("base.apk", 0, update.file.length()).use { output ->
                        input.copyTo(output)
                        session.fsync(output)
                    }
                }
                if (installedInfo(context, update.packageName) == null) {
                    session.abandon()
                    restoreUnknownSourcesRestrictionsIfIdle(context, createdSessionId)
                    return false
                }
                if (uninstallFirst) {
                    savePreDowngradeState(context, update.packageName)
                    liftUnknownSourcesRestrictions(context, includeUninstall = true)
                    installer.uninstall(
                        update.packageName,
                        downgradeUninstallSender(context, createdSessionId, update.packageName)
                    )
                } else {
                    session.commit(
                        resultSender(
                            context,
                            createdSessionId,
                            update.packageName,
                            isDowngrade = update.isDowngrade
                        )
                    )
                }
            }
            true
        } catch (_: Exception) {
            sessionId?.let { runCatching { installer.abandonSession(it) } }
            unmarkActiveUpdatePackage(context, update.packageName)
            restorePreDowngradeState(context, update.packageName)
            restoreUnknownSourcesRestrictionsIfIdle(context, sessionId)
            false
        } finally {
            update.file.delete()
        }
    }

    /** Commits a staged downgrade session once the older version's predecessor has been uninstalled. */
    fun commitDowngradeSession(context: Context, sessionId: Int, packageName: String): Boolean {
        val installer = context.packageManager.packageInstaller
        return try {
            installer.openSession(sessionId).use { session ->
                session.commit(resultSender(context, sessionId, packageName, isDowngrade = true))
            }
            true
        } catch (_: Exception) {
            abortDowngradeSession(context, sessionId, packageName)
            false
        }
    }

    /** Cleans up a staged downgrade session when the preliminary uninstall fails. */
    fun abortDowngradeSession(context: Context, sessionId: Int, packageName: String) {
        runCatching { context.packageManager.packageInstaller.abandonSession(sessionId) }
        onInstallFinished(context, sessionId, packageName)
    }

    /** Restores per-package policies and user restrictions once an install session finishes. */
    fun onInstallFinished(context: Context, sessionId: Int, packageName: String?) {
        if (packageName != null) {
            unmarkActiveUpdatePackage(context, packageName)
            restorePreDowngradeState(context, packageName)
        }
        AppRepository.invalidateCache()
        restoreUnknownSourcesRestrictionsIfIdle(context, sessionId)
    }

    /**
     * Lets the session install an older version when the OS allows in-place downgrades (debuggable
     * builds or debuggable packages). [PackageInstaller.SessionParams.installFlags] is on the
     * light greylist (`@UnsupportedAppUsage`), whereas `setRequestDowngrade` is a hidden `@SystemApi`.
     */
    internal fun requestDowngrade(params: PackageInstaller.SessionParams) {
        runCatching {
            val field = PackageInstaller.SessionParams::class.java.getField("installFlags")
            field.setInt(
                params,
                field.getInt(params) or INSTALL_REQUEST_DOWNGRADE or INSTALL_ALLOW_DOWNGRADE
            )
        }
        runCatching {
            PackageInstaller.SessionParams::class.java
                .getMethod("setRequestDowngrade", Boolean::class.javaPrimitiveType)
                .invoke(params, true)
        }
    }

    private val isBuildDebuggable: Boolean
        get() = runCatching {
            Build::class.java.getField("IS_DEBUGGABLE").getBoolean(null)
        }.getOrDefault(Build.TYPE == "userdebug" || Build.TYPE == "eng")

    /**
     * Production Android (`!isBuildDebuggable`) blocks in-place downgrades of non-debuggable
     * packages even when `INSTALL_REQUEST_DOWNGRADE` is set, requiring the current version to be
     * uninstalled before the older APK session is committed.
     */
    private fun needsUninstallForDowngrade(
        context: Context,
        archiveFile: File,
        packageName: String
    ): Boolean {
        if (packageName == context.packageName) return false
        val installed = installedInfo(context, packageName) ?: return false
        val flags = installed.applicationInfo?.flags ?: 0
        val isSystem = (flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val isUpdatedSystem = (flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        if (isSystem) {
            if (!isUpdatedSystem) return false
            val archiveVersion = context.packageManager
                .getPackageArchiveInfo(archiveFile.path, 0)?.longVersionCode ?: return false
            val systemVersion = runCatching {
                context.packageManager
                    .getPackageInfo(packageName, PackageManager.MATCH_SYSTEM_ONLY)
                    .longVersionCode
            }.getOrNull()
            if (systemVersion != null && archiveVersion < systemVersion) return false
        }
        val isAppDebuggable = (flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return !isBuildDebuggable && !isAppDebuggable
    }

    internal fun savePreDowngradeState(context: Context, packageName: String) {
        val dpm = DeviceAdmin.policyManager
        val admin = DeviceAdmin.component
        if (!dpm.isAdminActive(admin)) return

        val wasUninstallBlocked = runCatching { dpm.isUninstallBlocked(admin, packageName) }.getOrDefault(false)
        val wasSuspended = runCatching { dpm.isPackageSuspended(admin, packageName) }.getOrDefault(false)
        val wasHidden = runCatching { dpm.isApplicationHidden(admin, packageName) }.getOrDefault(false)

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit(commit = true) {
            if (wasUninstallBlocked) {
                val set = prefs.getStringSet(KEY_RESTORE_UNINSTALL_BLOCKED, null).orEmpty()
                putStringSet(KEY_RESTORE_UNINSTALL_BLOCKED, set + packageName)
            }
            if (wasSuspended) {
                val set = prefs.getStringSet(KEY_RESTORE_SUSPENDED, null).orEmpty()
                putStringSet(KEY_RESTORE_SUSPENDED, set + packageName)

                val previousReason = SuspensionLogRepository.getLogs(context)
                    .firstOrNull { it.packageName == packageName }
                    ?.reason ?: SuspensionReason.MANUAL
                putString("apk_update_restore_reason_$packageName", previousReason.name)
            }
            if (wasHidden) {
                val set = prefs.getStringSet(KEY_RESTORE_HIDDEN, null).orEmpty()
                putStringSet(KEY_RESTORE_HIDDEN, set + packageName)
            }
        }

        if (wasUninstallBlocked) {
            runCatching { dpm.setUninstallBlocked(admin, packageName, false) }
        }
    }

    internal fun restorePreDowngradeState(context: Context, packageName: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val unblockSet = prefs.getStringSet(KEY_RESTORE_UNINSTALL_BLOCKED, null).orEmpty()
        val suspendedSet = prefs.getStringSet(KEY_RESTORE_SUSPENDED, null).orEmpty()
        val hiddenSet = prefs.getStringSet(KEY_RESTORE_HIDDEN, null).orEmpty()

        val restoreUninstallBlocked = packageName in unblockSet
        val restoreSuspended = packageName in suspendedSet
        val restoreHidden = packageName in hiddenSet
        if (!restoreUninstallBlocked && !restoreSuspended && !restoreHidden) return

        val dpm = DeviceAdmin.policyManager
        val admin = DeviceAdmin.component
        if (dpm.isAdminActive(admin) && installedInfo(context, packageName) != null) {
            if (restoreUninstallBlocked) {
                runCatching { dpm.setUninstallBlocked(admin, packageName, true) }
            }
            if (restoreSuspended) {
                val success = runCatching {
                    dpm.setPackagesSuspended(admin, arrayOf(packageName), true)
                }.isSuccess
                if (success) {
                    val reasonName = prefs.getString("apk_update_restore_reason_$packageName", null)
                    val reason = reasonName?.let {
                        runCatching { SuspensionReason.valueOf(it) }.getOrNull()
                    } ?: SuspensionLogRepository.getLogs(context)
                        .firstOrNull { it.packageName == packageName }
                        ?.reason
                        ?: SuspensionReason.MANUAL

                    SuspensionLogRepository.log(context, packageName, reason)
                }
            }
            if (restoreHidden) {
                runCatching { dpm.setApplicationHidden(admin, packageName, true) }
            }
        }

        prefs.edit {
            val nextUnblock = unblockSet - packageName
            if (nextUnblock.isEmpty()) remove(KEY_RESTORE_UNINSTALL_BLOCKED)
            else putStringSet(KEY_RESTORE_UNINSTALL_BLOCKED, nextUnblock)

            val nextSuspended = suspendedSet - packageName
            if (nextSuspended.isEmpty()) remove(KEY_RESTORE_SUSPENDED)
            else putStringSet(KEY_RESTORE_SUSPENDED, nextSuspended)
            remove("apk_update_restore_reason_$packageName")

            val nextHidden = hiddenSet - packageName
            if (nextHidden.isEmpty()) remove(KEY_RESTORE_HIDDEN)
            else putStringSet(KEY_RESTORE_HIDDEN, nextHidden)
        }
    }

    /** Puts back the restrictions lifted by [install]; a no-op when none are pending. */
    private fun restoreUnknownSourcesRestrictions(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val keys = prefs.getStringSet(KEY_RESTORE_RESTRICTIONS, null) ?: return

        val dpm = DeviceAdmin.policyManager
        val admin = DeviceAdmin.component
        if (dpm.isAdminActive(admin)) {
            keys.forEach { dpm.addUserRestriction(admin, it) }
        }
        prefs.edit(commit = true) {
            remove(KEY_RESTORE_RESTRICTIONS)
            putLong(KEY_RESTRICTION_LIFT_END_ELAPSED, SystemClock.elapsedRealtime())
        }
    }

    /**
     * Checks whether a newly installed package arrived while Déchaîner had temporarily lifted
     * device-wide install restrictions for its own update session. Any unrelated fresh install
     * during that window (or immediately after restoration) is uninstalled automatically.
     */
    fun handlePackageAddedDuringUpdateWindow(
        context: Context,
        packageName: String,
        isReplacing: Boolean
    ): Boolean {
        if (isReplacing || packageName == context.packageName) return false

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val currentlyLifted = !prefs.getStringSet(KEY_RESTORE_RESTRICTIONS, null).isNullOrEmpty()
        val liftEnd = prefs.getLong(KEY_RESTRICTION_LIFT_END_ELAPSED, 0L)
        val now = SystemClock.elapsedRealtime()
        val recentlyRestored = liftEnd > 0L && now >= liftEnd && (now - liftEnd) <= POST_RESTORE_GRACE_MS
        if (!currentlyLifted && !recentlyRestored) return false

        val activePackages = prefs.getStringSet(KEY_ACTIVE_UPDATE_PACKAGES, null).orEmpty()
        if (packageName in activePackages) return false

        uninstall(context, packageName)
        return true
    }

    private fun markActiveUpdatePackage(context: Context, packageName: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(KEY_ACTIVE_UPDATE_PACKAGES, null).orEmpty()
        prefs.edit(commit = true) { putStringSet(KEY_ACTIVE_UPDATE_PACKAGES, current + packageName) }
    }

    private fun unmarkActiveUpdatePackage(context: Context, packageName: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(KEY_ACTIVE_UPDATE_PACKAGES, null).orEmpty()
        val next = current - packageName
        prefs.edit(commit = true) {
            if (next.isEmpty()) remove(KEY_ACTIVE_UPDATE_PACKAGES)
            else putStringSet(KEY_ACTIVE_UPDATE_PACKAGES, next)
        }
    }

    /**
     * Restores the restrictions unless another update is still running. [finishedSessionId] is the
     * session whose result is being handled, which may not have been cleaned up yet.
     */
    fun restoreUnknownSourcesRestrictionsIfIdle(context: Context, finishedSessionId: Int? = null) {
        val sessions = context.packageManager.packageInstaller.mySessions
        if (sessions.all { it.sessionId == finishedSessionId }) {
            restoreUnknownSourcesRestrictions(context)
        }
    }

    fun isFreshInstall(context: Context, packageName: String): Boolean {
        val info = installedInfo(context, packageName) ?: return false
        return info.firstInstallTime == info.lastUpdateTime
    }

    fun uninstall(context: Context, packageName: String) {
        val intent = Intent(context, ApkUpdateResultReceiver::class.java)
            .setAction(ApkUpdateResultReceiver.ACTION_UNINSTALL_RESULT)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            packageName.hashCode(),
            intent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        context.packageManager.packageInstaller.uninstall(packageName, pendingIntent.intentSender)
    }

    private fun liftUnknownSourcesRestrictions(context: Context, includeUninstall: Boolean) {
        val dpm = DeviceAdmin.policyManager
        val admin = DeviceAdmin.component
        if (!dpm.isAdminActive(admin)) return

        val active = dpm.getUserRestrictions(admin)
        val candidates = if (includeUninstall) downgradeRestrictions else unknownSourcesRestrictions
        val lifted = candidates.filter { active.getBoolean(it) }
        if (lifted.isEmpty()) return

        // Saved before clearing, so a crash in between still leaves a way to put them back.
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pending = prefs.getStringSet(KEY_RESTORE_RESTRICTIONS, null).orEmpty()
        prefs.edit(commit = true) { putStringSet(KEY_RESTORE_RESTRICTIONS, pending + lifted) }
        lifted.forEach { dpm.clearUserRestriction(admin, it) }
    }

    private fun installedInfo(context: Context, packageName: String) = try {
        context.packageManager.getPackageInfo(packageName, 0)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun downgradeUninstallSender(context: Context, sessionId: Int, packageName: String) =
        PendingIntent.getBroadcast(
            context,
            sessionId,
            Intent(context, ApkUpdateResultReceiver::class.java)
                .setAction(ApkUpdateResultReceiver.ACTION_DOWNGRADE_UNINSTALL_RESULT)
                .putExtra(EXTRA_DOWNGRADE_SESSION_ID, sessionId)
                .putExtra(EXTRA_PACKAGE, packageName),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        ).intentSender

    private fun resultSender(
        context: Context,
        sessionId: Int,
        packageName: String,
        isDowngrade: Boolean = false
    ) =
        PendingIntent.getBroadcast(
            context,
            sessionId,
            Intent(context, ApkUpdateResultReceiver::class.java)
                .setAction(ApkUpdateResultReceiver.ACTION_INSTALL_RESULT)
                .putExtra(EXTRA_PACKAGE, packageName)
                .putExtra(EXTRA_IS_DOWNGRADE, isDowngrade),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        ).intentSender
}
