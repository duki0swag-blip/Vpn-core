package com.vpncore.local

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var web: WebView
    private var waitingForVpnConsent = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = WebViewClient()
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(Bridge(), "AndroidCore")
        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
    }

    inner class Bridge {
        @JavascriptInterface
        fun prepare() {
            runOnUiThread {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                    Toast.makeText(
                        this@MainActivity,
                        "Permite mostrar sobre otras aplicaciones y vuelve a tocar INICIAR.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@runOnUiThread
                }

                val consent = VpnService.prepare(this@MainActivity)
                if (consent != null) {
                    waitingForVpnConsent = true
                    @Suppress("DEPRECATION")
                    startActivityForResult(consent, VPN_REQUEST)
                } else {
                    startCoreService()
                }
            }
        }

        @JavascriptInterface
        fun toggle() {
            val intent = Intent(this@MainActivity, VpnCoreService::class.java)
                .setAction(VpnCoreService.ACTION_TOGGLE)
            startServiceCompat(intent)
        }

        @JavascriptInterface
        fun currentState(): Boolean = VpnCoreService.isBlocked

        @JavascriptInterface
        fun servicePrepared(): Boolean = VpnCoreService.isPrepared
    }

    @Deprecated("Handled for compatibility with Android VPN consent dialog")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == VPN_REQUEST && waitingForVpnConsent) {
            waitingForVpnConsent = false
            if (resultCode == RESULT_OK) startCoreService()
            else Toast.makeText(this, "Se necesita el permiso VPN para continuar.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::web.isInitialized) {
            web.postDelayed({
                if (::web.isInitialized) {
                    web.evaluateJavascript(
                        "if(window.refreshState){window.refreshState();}", null
                    )
                }
            }, 250)
        }
    }

    private fun startCoreService() {
        val intent = Intent(this, VpnCoreService::class.java).setAction(VpnCoreService.ACTION_START)
        startServiceCompat(intent)
        Toast.makeText(this, "VPN CORE preparada. Internet sigue permitido.", Toast.LENGTH_SHORT).show()
    }

    private fun startServiceCompat(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
    }

    companion object {
        private const val VPN_REQUEST = 7001
    }
}
