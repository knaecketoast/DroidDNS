package io.droiddns.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import java.security.MessageDigest

internal val HelperStatus?.needsRootHelp: Boolean
    get() = this == HelperStatus.ROOT_DENIED || this == HelperStatus.TIMEOUT || this == HelperStatus.ROOT_MISSING

/** Optional shortcut to the manager's normal launcher. Never send a command or request a policy change. */
internal object MagiskLauncher {
    private const val PACKAGE = "com.topjohnwu.magisk"
    // Current signing certificate from the verified Magisk 31.1 release, not its APK digest.
    private const val SIGNER = "b4cb83b4dad99f997dbe872f013aa16c14eec41d167021f371f7e1330f273ee6"

    internal fun trusted(packageName: String, signers: List<String>) =
        packageName == PACKAGE && signers.singleOrNull() == SIGNER

    // Magisk 31.1 handles this navigation hint on launch and onNewIntent.
    // Other builds keep the regular launcher and manual instructions.
    internal fun sectionFor(versionCode: Int): String? =
        if (versionCode == 31100) "superuser" else null

    @Suppress("DEPRECATION")
    private fun launcher(context: Context): Intent? {
        val pm = context.packageManager
        val component = pm.getLaunchIntentForPackage(PACKAGE)?.component ?: return null
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES
        val info = pm.getPackageInfo(PACKAGE, flags)
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners
            else info.signatures
        val digests = signatures.orEmpty().map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
        }
        if (!trusted(component.packageName, digests)) return null
        return Intent.makeMainActivity(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
            sectionFor(info.versionCode)?.let { putExtra("section", it) }
        }
    }

    fun available(context: Context) = runCatching { launcher(context) != null }.getOrDefault(false)

    // Recheck the target at tap time. A missing, hidden or replaced app leaves the manual instructions visible.
    fun open(context: Context) = runCatching {
        context.startActivity(checkNotNull(launcher(context)))
    }.isSuccess
}

@Composable
internal fun RootAccessHelp(magiskAvailable: Boolean, reviewEnabled: Boolean, onReview: () -> Unit) {
    val context = LocalContext.current
    var launchFailed by remember { mutableStateOf(false) }
    val type = MaterialTheme.typography
    Text(appString(R.string.root_guide), Modifier.semantics { heading() }, style = type.titleMedium)
    Text(appString(R.string.server_helper), style = type.bodySmall)
    Text(appString(R.string.root_step_open), style = type.bodyMedium)
    Text(appString(R.string.root_step_grant, context.packageName), style = type.bodyMedium)
    Text(appString(R.string.root_step_return), style = type.bodyMedium)
    if (magiskAvailable && !launchFailed) {
        OutlinedButton(onClick = { launchFailed = !MagiskLauncher.open(context) }, modifier = Modifier.fillMaxWidth()) {
            Text(appString(R.string.root_open))
        }
    } else {
        Text(appString(R.string.root_manual), style = type.bodySmall)
    }
    if (reviewEnabled) {
        Button(onClick = onReview, modifier = Modifier.fillMaxWidth()) {
            Text(appString(R.string.root_review))
        }
    } else {
        Text(appString(R.string.root_review_later), style = type.bodySmall)
    }
}
