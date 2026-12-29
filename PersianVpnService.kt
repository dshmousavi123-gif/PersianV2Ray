package ir.persianv2ray.app.vpn

import android.net.VpnService
import android.content.Intent
import android.os.IBinder
import android.util.Log

/**
 * Safe integration stub. This service intentionally does NOT establish a VPN tunnel.
 * Replace with the sing-box/libbox service lifecycle before enabling real connections.
 */
class PersianVpnService : VpnService() {
    override fun onBind(intent: Intent?): IBinder? = super.onBind(intent)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> Log.i(TAG, "VPN engine is not integrated; refusing to report a connection")
            ACTION_STOP -> Log.i(TAG, "No active tunnel to stop")
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }

    companion object {
        const val ACTION_START = "ir.persianv2ray.app.vpn.START"
        const val ACTION_STOP = "ir.persianv2ray.app.vpn.STOP"
        private const val TAG = "PersianV2Ray"
    }
}
