package io.github.warleysr.dechainer.activities

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ApkInstallActivityTest {

    @Test
    fun `manifest declares REQUEST_INSTALL_PACKAGES and exported APK viewer activity`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pm = context.packageManager

        val pkgInfo = pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        pkgInfo.requestedPermissions?.toList().orEmpty() shouldContain
            Manifest.permission.REQUEST_INSTALL_PACKAGES

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                Uri.parse("content://app.morphe.manager.installerfileprovider/dummy.apk"),
                "application/vnd.android.package-archive"
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val matches = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        val activity = matches.firstOrNull { it.activityInfo.name == ApkInstallActivity::class.java.name }

        activity?.activityInfo?.exported shouldBe true
    }

    @Test
    fun `extractApkUri accepts VIEW intent with content uri`() {
        val uri = Uri.parse("content://dev.imranr.obtainium.fileprovider/apks/app.apk")
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(
            uri,
            "application/vnd.android.package-archive"
        )

        ApkInstallActivity.extractApkUri(intent) shouldBe uri
    }

    @Test
    fun `extractApkUri accepts VIEW intent with file uri`() {
        val uri = Uri.parse("file:///storage/emulated/0/Download/app.apk")
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(
            uri,
            "application/vnd.android.package-archive"
        )

        ApkInstallActivity.extractApkUri(intent) shouldBe uri
    }

    @Test
    fun `extractApkUri rejects null intent, missing data, wrong action, and unsupported schemes`() {
        ApkInstallActivity.extractApkUri(null) shouldBe null

        ApkInstallActivity.extractApkUri(Intent(Intent.ACTION_VIEW)) shouldBe null

        val httpIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/app.apk"))
        ApkInstallActivity.extractApkUri(httpIntent) shouldBe null

        val wrongActionIntent = Intent(
            Intent.ACTION_SEND,
            Uri.parse("content://dev.imranr.obtainium.fileprovider/apks/app.apk")
        )
        ApkInstallActivity.extractApkUri(wrongActionIntent) shouldBe null
    }
}
