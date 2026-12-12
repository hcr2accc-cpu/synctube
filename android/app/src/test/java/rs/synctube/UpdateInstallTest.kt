package rs.synctube

import android.app.Application
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.os.Looper
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSigningInfo
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UpdateInstallTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val pm = shadowOf(app.packageManager)
    private val update = AppUpdate("v9.0.0", "https://example.org/synctube.apk", 3)
    private val requests = AtomicInteger()

    private fun updater(body: (Int) -> String = { "apk" }): Updater {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body(requests.incrementAndGet()).toResponseBody()).build()
        }.build()
        return Updater(app, http)
    }

    @Suppress("DEPRECATION")
    private fun packages(candidateKey: String, code: Long = 13) {
        fun signing(key: String) = SigningInfo().also {
            Shadow.extract<ShadowSigningInfo>(it).setSignatures(arrayOf(Signature(key.toByteArray())))
        }
        val current = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PROVIDERS or PackageManager.GET_META_DATA)
        current.longVersionCode = 12
        current.signingInfo = signing("release")
        pm.installPackage(current)
        val candidate = PackageInfo().apply {
            packageName = app.packageName
            longVersionCode = code
            signingInfo = signing(candidateKey)
        }
        pm.setPackageArchiveInfo(File(app.cacheDir, "updates/synctube.apk").absolutePath, candidate)
    }

    private fun finish(updater: Updater): UpdatePhase {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            val state = updater.phase.value
            if (state !is UpdatePhase.Checking && state !is UpdatePhase.Downloading) return state
            Thread.sleep(10)
        }
        error("Updater did not finish")
    }

    @Test fun permissionThenInstall() {
        packages("release")
        val updater = updater()
        pm.setCanRequestPackageInstalls(false)
        updater.install(update)
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, shadowOf(app).nextStartedActivity.action)
        updater.onResume()
        assertEquals(UpdatePhase.NeedsPermission(update), updater.phase.value)
        assertEquals(0, requests.get())
        pm.setCanRequestPackageInstalls(true)
        updater.onResume()
        assertEquals(UpdatePhase.Available(update), finish(updater))
        val intent = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertEquals("${app.packageName}.updates", intent.data?.authority)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(1, requests.get())
    }

    @Test fun refusesWrongKeyAndOldBuild() {
        pm.setCanRequestPackageInstalls(true)
        val updater = updater()
        packages("other")
        updater.install(update)
        assertEquals(UpdatePhase.Failed(S.UPDATE_SIGNATURE, update), finish(updater))
        packages("release", 12)
        updater.install(update)
        assertEquals(UpdatePhase.Failed(S.UPDATE_INVALID, update), finish(updater))
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun failedCheckCanBeRetriedInSameProcess() {
        val updater = updater { n ->
            if (n == 1) "{}" else """[{"tag_name":"v9.0.0","assets":[{"name":"synctube.apk","browser_download_url":"${update.url}","size":3}]}]"""
        }
        updater.onResume()
        assertEquals(UpdatePhase.Failed(S.UPDATE_CHECK_FAILED, null), finish(updater))
        updater.check()
        assertEquals(UpdatePhase.Available(update), finish(updater))
        updater.onResume()
        assertEquals(2, requests.get())
    }
}
