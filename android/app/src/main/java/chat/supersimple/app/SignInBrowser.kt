package chat.supersimple.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent

internal fun Activity.openSignInBrowser(url: String, separateSession: Boolean = false) {
    val target = Uri.parse(url)
    // Discover general browsers on a neutral host, independently of the server's app links.
    val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://browser.invalid")).addCategory(Intent.CATEGORY_BROWSABLE)
    val default = packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    val browsers = packageManager.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY or PackageManager.GET_RESOLVED_FILTER)
        .filter { it.filter?.countDataAuthorities() == 0 }
        .map { it.activityInfo.packageName }
        .filter { it != packageName }
        .distinct()
        .sortedBy { it != default }
    for (browser in browsers) {
        if (CustomTabsClient.getPackageName(this, listOf(browser), true) != null) {
            val tab = CustomTabsIntent.Builder()
                .setSendToExternalDefaultHandlerEnabled(false)
                .setEphemeralBrowsingEnabled(separateSession && CustomTabsClient.isEphemeralBrowsingSupported(this, browser))
                .build()
            tab.intent.setPackage(browser)
            try {
                tab.launchUrl(this, target)
                return
            } catch (_: ActivityNotFoundException) {
                // Some browser versions expose the service without an available Custom Tab activity.
            }
        }
        val fullBrowser = Intent(Intent.ACTION_VIEW, target).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(browser)
        try {
            startActivity(CustomTabsIntent.setAlwaysUseBrowserUI(fullBrowser))
            return
        } catch (_: ActivityNotFoundException) {
            // The browser may have been disabled since package resolution.
        }
    }
    throw ActivityNotFoundException("No browser can open sign-in.")
}
