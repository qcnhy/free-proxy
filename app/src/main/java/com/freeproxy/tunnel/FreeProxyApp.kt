package com.freeproxy.tunnel

import android.app.Application
import com.freeproxy.tunnel.vpn.VpnNotifications

class FreeProxyApp : Application() {

    override fun onCreate() {
        super.onCreate()
        AppContainer.init(this)
        VpnNotifications.ensureChannel(this)
    }
}
