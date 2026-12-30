package ir.persianv2ray.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager.NameNotFoundException
import android.net.VpnService
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.newCommandServer
import io.nekohasekai.libbox.setup
import io.nekohasekai.libbox.SetupOptions
import ir.persianv2ray.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class VpnStatus { DISCONNECTED, CONNECTING, CONNECTED, DISCONNECTING, ERROR }

data class VpnUiState(
    val status: VpnStatus = VpnStatus.DISCONNECTED,
    val message: String = "قطع",
    val connectedAt: Long? = null
)

object VpnState {
    val state = kotlinx.coroutines.flow.MutableStateFlow(VpnUiState())
}

class PersianVpnService : VpnService(), PlatformInterface, CommandServerHandler {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()
    private var commandServer: CommandServer? = null
    private var tunnel: ParcelFileDescriptor? = null
    private var shuttingDown = false

    override fun onBind(intent: Intent?): IBinder? = super.onBind(intent)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val config = intent.getStringExtra(EXTRA_CONFIG)
                if (config.isNullOrBlank()) {
                    fail("کانفیگ انتخاب‌شده خالی است.")
                    stopSelf(startId)
                } else if (commandServer == null && VpnState.state.value.status != VpnStatus.CONNECTING) {
                    startForeground(NOTIFICATION_ID, notification("در حال برقراری اتصال…"))
                    VpnState.state.value = VpnUiState(VpnStatus.CONNECTING, "در حال برقراری اتصال…")
                    serviceScope.launch { startEngine(config, startId) }
                }
            }
            ACTION_STOP -> serviceScope.launch { stopEngine(startId) }
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private suspend fun startEngine(config: String, startId: Int) = lifecycleMutex.withLock {
        try {
            synchronized(this) {
                check(commandServer == null) { "already connected" }
                shuttingDown = false
            }
            setup(
                SetupOptions(
                    filesDir.absolutePath,
                    filesDir.absolutePath,
                    cacheDir.absolutePath,
                    true,
                    0,
                    "",
                    0,
                    false,
                    "PersianV2Ray",
                    BuildConfig.VERSION_NAME,
                    BuildConfig.VERSION_NAME,
                    false,
                    false,
                    0L,
                    false,
                    "{}"
                )
            )
            val server = checkNotNull(newCommandServer(this, this))
            commandServer = server
            server.start()
            server.startOrReloadService(
                config,
                OverrideOptions(false, EmptyStringIterator, EmptyStringIterator)
            )
            check(tunnel != null) { "TUN interface was not established" }
            VpnState.state.value = VpnUiState(VpnStatus.CONNECTED, "متصل", System.currentTimeMillis())
            getSystemService<NotificationManager>()?.notify(NOTIFICATION_ID, notification("اتصال برقرار است"))
        } catch (exception: Exception) {
            Log.e(TAG, "sing-box startup failed (${exception.javaClass.simpleName})")
            closeEngine()
            fail("اتصال برقرار نشد. کانفیگ یا دسترسی VPN را بررسی کنید.")
            stopSelf(startId)
        }
    }

    private suspend fun stopEngine(startId: Int? = null) = lifecycleMutex.withLock {
        if (VpnState.state.value.status == VpnStatus.DISCONNECTED) {
            startId?.let(::stopSelf)
            return
        }
        VpnState.state.value = VpnUiState(VpnStatus.DISCONNECTING, "در حال قطع اتصال…")
        closeEngine()
        VpnState.state.value = VpnUiState()
        stopForeground(STOP_FOREGROUND_REMOVE)
        startId?.let(::stopSelf)
    }

    private fun closeEngine() {
        synchronized(this) {
            if (shuttingDown) return
            shuttingDown = true
        }
        try {
            commandServer?.closeService()
        } catch (exception: Exception) {
            Log.w(TAG, "sing-box service stop failed (${exception.javaClass.simpleName})")
        }
        try {
            commandServer?.use { it.goClose() }
        } catch (exception: Exception) {
            Log.w(TAG, "sing-box cleanup failed (${exception.javaClass.simpleName})")
        }
        commandServer = null
        try {
            tunnel?.close()
        } catch (exception: Exception) {
            Log.w(TAG, "TUN descriptor cleanup failed (${exception.javaClass.simpleName})")
        }
        tunnel = null
        shuttingDown = false
    }

    private fun fail(message: String) {
        VpnState.state.value = VpnUiState(VpnStatus.ERROR, message)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onRevoke() {
        serviceScope.launch {
            stopEngine()
            stopSelf()
        }
    }

    override fun onDestroy() {
        closeEngine()
        serviceScope.cancel()
        if (VpnState.state.value.status != VpnStatus.ERROR) VpnState.state.value = VpnUiState()
        super.onDestroy()
    }

    override fun serviceStop() {
        serviceScope.launch { stopEngine() }
    }

    override fun serviceReload() {
        Log.w(TAG, "Unexpected sing-box reload request ignored")
    }

    override fun getSystemProxyStatus() = io.nekohasekai.libbox.SystemProxyStatus(false, false)

    override fun setSystemProxyEnabled(enabled: Boolean) = Unit

    override fun triggerNativeCrash() = Unit

    override fun writeDebugMessage(message: String) {
        Log.d(TAG, "sing-box emitted a debug event")
    }

    override fun connectSSHAgent(): Int = -1

    override fun localDNSTransport(): io.nekohasekai.libbox.LocalDNSTransport? = null

    override fun usePlatformAutoDetectInterfaceControl() = true

    override fun autoDetectInterfaceControl(fd: Int) {
        check(protect(fd)) { "failed to protect proxy socket from VPN routing" }
    }

    override fun openTun(options: TunOptions): Int {
        check(prepare(this) == null) { "VPN permission is missing" }
        val builder = Builder().setSession("پرشین وی‌تو‌ری").setMtu(options.mtu)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
        for (address in options.inet4Address) builder.addAddress(address.address, address.prefix)
        for (address in options.inet6Address) builder.addAddress(address.address, address.prefix)
        if (options.autoRoute) {
            for (dns in options.dnsServerAddress) builder.addDnsServer(dns)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val v4Routes = options.inet4RouteAddress
                if (v4Routes.hasNext()) {
                    while (v4Routes.hasNext()) builder.addRoute(v4Routes.next().toIpPrefix())
                } else {
                    builder.addRoute("0.0.0.0", 0)
                }
                val v6Routes = options.inet6RouteAddress
                if (v6Routes.hasNext()) {
                    while (v6Routes.hasNext()) builder.addRoute(v6Routes.next().toIpPrefix())
                } else {
                    builder.addRoute("::", 0)
                }
                val excluded = options.inet4RouteExcludeAddress
                while (excluded.hasNext()) builder.excludeRoute(excluded.next().toIpPrefix())
                val excludedV6 = options.inet6RouteExcludeAddress
                while (excludedV6.hasNext()) builder.excludeRoute(excludedV6.next().toIpPrefix())
            } else {
                val v4Routes = options.inet4RouteRange
                while (v4Routes.hasNext()) {
                    val route = v4Routes.next()
                    builder.addRoute(route.address, route.prefix)
                }
                val v6Routes = options.inet6RouteRange
                while (v6Routes.hasNext()) {
                    val route = v6Routes.next()
                    builder.addRoute(route.address, route.prefix)
                }
            }
            val include = options.includePackage
            while (include.hasNext()) {
                try {
                    builder.addAllowedApplication(include.next())
                } catch (exception: NameNotFoundException) {
                    Log.w(TAG, "Configured app not installed")
                }
            }
            val exclude = options.excludePackage
            while (exclude.hasNext()) {
                try {
                    builder.addDisallowedApplication(exclude.next())
                } catch (exception: NameNotFoundException) {
                    Log.w(TAG, "Configured app not installed")
                }
            }
        }
        val descriptor = checkNotNull(builder.establish()) { "Android did not establish the VPN interface" }
        tunnel?.close()
        tunnel = descriptor
        return descriptor.fd
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int
    ): io.nekohasekai.libbox.ConnectionOwner? = null

    override fun startDefaultInterfaceMonitor(listener: io.nekohasekai.libbox.InterfaceUpdateListener) = Unit
    override fun closeDefaultInterfaceMonitor(listener: io.nekohasekai.libbox.InterfaceUpdateListener) = Unit
    override fun getInterfaces(): NetworkInterfaceIterator = EmptyNetworkInterfaceIterator
    override fun underNetworkExtension() = false
    override fun underAppStore() = false
    override fun includeAllNetworks() = false
    override fun readWIFIState() = io.nekohasekai.libbox.WIFIState("", "")
    override fun clearDNSCache() = Unit
    override fun sendNotification(notification: io.nekohasekai.libbox.Notification) = Unit
    override fun cancelNotification(identifier: String, typeID: Int) = Unit
    override fun startNeighborMonitor(listener: io.nekohasekai.libbox.NeighborUpdateListener) = Unit
    override fun closeNeighborMonitor(listener: io.nekohasekai.libbox.NeighborUpdateListener) = Unit
    override fun registerMyInterface(name: String) = Unit
    override fun usePlatformShell() = false
    override fun checkPlatformShell() = Unit
    override fun openShellSession(
        user: io.nekohasekai.libbox.PlatformUser,
        command: String,
        environ: StringIterator,
        term: String,
        rows: Int,
        cols: Int
    ): io.nekohasekai.libbox.ShellSession = error("Platform shell is unavailable")
    override fun lookupUser(username: String): io.nekohasekai.libbox.PlatformUser? = null
    override fun lookupSFTPServer(): String = ""
    override fun readSystemSSHHostKey(): String = ""
    override fun tailscaleHostname(): String = ""
    override fun usePlatformBridge() = false
    override fun createBridge(options: io.nekohasekai.libbox.BridgeOptions): io.nekohasekai.libbox.BridgeSession =
        error("Platform bridge is unavailable")

    private fun io.nekohasekai.libbox.RoutePrefix.toIpPrefix() =
        android.net.IpPrefix(java.net.InetAddress.getByName(address), prefix.toInt())

    private fun notification(text: String): Notification {
        val manager = getSystemService<NotificationManager>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "وضعیت اتصال VPN", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("پرشین وی‌تو‌ری")
            .setContentText(text)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_START = "ir.persianv2ray.app.vpn.START"
        const val ACTION_STOP = "ir.persianv2ray.app.vpn.STOP"
        const val EXTRA_CONFIG = "sing_box_config"
        private const val TAG = "PersianV2Ray"
        private const val CHANNEL_ID = "vpn_connection"
        private const val NOTIFICATION_ID = 8201
        private val EmptyStringIterator = object : StringIterator {
            override fun len() = 0
            override fun hasNext() = false
            override fun next() = ""
        }
        private val EmptyNetworkInterfaceIterator = object : NetworkInterfaceIterator {
            override fun hasNext() = false
            override fun next(): io.nekohasekai.libbox.NetworkInterface? = null
        }
    }
}
