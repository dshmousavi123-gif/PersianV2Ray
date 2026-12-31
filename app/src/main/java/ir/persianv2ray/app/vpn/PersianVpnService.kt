package ir.persianv2ray.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager.NameNotFoundException
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.OsConstants
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface
import ir.persianv2ray.app.BuildConfig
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
    private val connectivityManager by lazy { checkNotNull(getSystemService<ConnectivityManager>()) }
    private var interfaceUpdateListener: io.nekohasekai.libbox.InterfaceUpdateListener? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var networkMonitorThread: HandlerThread? = null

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
            Libbox.setup(
                SetupOptions().apply {
                    basePath = filesDir.absolutePath
                    workingPath = filesDir.absolutePath
                    tempPath = cacheDir.absolutePath
                    fixAndroidStack = true
                    commandServerListenPort = 0
                    commandServerSecret = ""
                    logMaxLines = 0
                    debug = false
                    crashReportSource = "PersianV2Ray"
                    appVersion = BuildConfig.VERSION_CODE.toString()
                    appMarketingVersion = BuildConfig.VERSION_NAME
                    oomKillerEnabled = false
                    oomKillerDisabled = false
                    oomMemoryLimit = 0L
                    powerReportEnabled = false
                    platformMetadata = "{}"
                }
            )
            val server = CommandServer(this, this)
            commandServer = server
            server.start()
            server.startOrReloadService(
                config,
                OverrideOptions().apply {
                    autoRedirect = false
                    includePackage = EmptyStringIterator
                    excludePackage = EmptyStringIterator
                }
            )
            check(tunnel != null) { "TUN interface was not established" }
            VpnState.state.value = VpnUiState(VpnStatus.CONNECTED, "متصل", SystemClock.elapsedRealtime())
            getSystemService<NotificationManager>()?.notify(NOTIFICATION_ID, notification("اتصال برقرار است"))
        } catch (exception: Exception) {
            Log.e(TAG, "sing-box startup failed (${exception.javaClass.simpleName})")
            closeEngine()
            fail("اتصال برقرار نشد. کانفیگ یا دسترسی VPN را بررسی کنید.")
            stopSelf(startId)
        }
    }

    private suspend fun stopEngine(startId: Int? = null): Unit = lifecycleMutex.withLock {
        if (VpnState.state.value.status != VpnStatus.DISCONNECTED) {
            VpnState.state.value = VpnUiState(VpnStatus.DISCONNECTING, "در حال قطع اتصال…")
            closeEngine()
            VpnState.state.value = VpnUiState()
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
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
            commandServer?.close()
        } catch (exception: Exception) {
            Log.w(TAG, "sing-box cleanup failed (${exception.javaClass.simpleName})")
        }
        interfaceUpdateListener?.let(::closeDefaultInterfaceMonitor)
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
        networkMonitorThread?.quitSafely()
        networkMonitorThread = null
        if (VpnState.state.value.status != VpnStatus.ERROR) VpnState.state.value = VpnUiState()
        super.onDestroy()
    }

    override fun serviceStop() {
        serviceScope.launch { stopEngine() }
    }

    override fun serviceReload() {
        Log.w(TAG, "Unexpected sing-box reload request ignored")
    }

    override fun getSystemProxyStatus(): io.nekohasekai.libbox.SystemProxyStatus? =
        io.nekohasekai.libbox.SystemProxyStatus().apply {
            available = false
            enabled = false
        }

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
        val inet4Address = options.inet4Address
        while (inet4Address.hasNext()) {
            val address = inet4Address.next()
            builder.addAddress(address.address(), address.prefix())
        }
        val inet6Address = options.inet6Address
        while (inet6Address.hasNext()) {
            val address = inet6Address.next()
            builder.addAddress(address.address(), address.prefix())
        }
        if (options.autoRoute) {
            val dnsServers = options.dnsServerAddress
            while (dnsServers.hasNext()) builder.addDnsServer(dnsServers.next())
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
                    builder.addRoute(route.address(), route.prefix())
                }
                val v6Routes = options.inet6RouteRange
                while (v6Routes.hasNext()) {
                    val route = v6Routes.next()
                    builder.addRoute(route.address(), route.prefix())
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

    override fun startDefaultInterfaceMonitor(listener: io.nekohasekai.libbox.InterfaceUpdateListener) {
        networkCallback?.let(connectivityManager::unregisterNetworkCallback)
        interfaceUpdateListener = listener
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = updateDefaultInterface(network, listener)
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                updateDefaultInterface(network, listener)

            override fun onLost(network: Network) {
                if (connectivityManager.activeNetwork == network) {
                    updateDefaultInterface(connectivityManager.activeNetwork, listener)
                }
            }
        }
        networkCallback = callback
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
            .build()
        val thread = networkMonitorThread ?: HandlerThread("vpn-network-monitor").apply {
            start()
            networkMonitorThread = this
        }
        val handler = Handler(thread.looper)
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                connectivityManager.registerBestMatchingNetworkCallback(request, callback, handler)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ->
                connectivityManager.requestNetwork(request, callback, handler)
            else -> connectivityManager.registerDefaultNetworkCallback(callback, handler)
        }
        connectivityManager.activeNetwork?.let { updateDefaultInterface(it, listener) }
    }

    override fun closeDefaultInterfaceMonitor(listener: io.nekohasekai.libbox.InterfaceUpdateListener) {
        if (interfaceUpdateListener !== listener) return
        networkCallback?.let(connectivityManager::unregisterNetworkCallback)
        networkCallback = null
        interfaceUpdateListener = null
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        val systemInterfaces = java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        val interfaces = connectivityManager.allNetworks.mapNotNull { network ->
            val properties = connectivityManager.getLinkProperties(network) ?: return@mapNotNull null
            val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return@mapNotNull null
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@mapNotNull null
            val name = properties.interfaceName ?: return@mapNotNull null
            val systemInterface = systemInterfaces.firstOrNull { it.name == name } ?: return@mapNotNull null
            LibboxNetworkInterface().apply {
                this.name = name
                index = systemInterface.index
                mtu = systemInterface.mtu
                type = when {
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Libbox.InterfaceTypeWIFI
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Libbox.InterfaceTypeCellular
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Libbox.InterfaceTypeEthernet
                    else -> Libbox.InterfaceTypeOther
                }
                addresses = ListStringIterator(
                    systemInterface.interfaceAddresses.mapNotNull { entry ->
                        entry.address.hostAddress?.let { "$it/${entry.networkPrefixLength}" }
                    }
                )
                dnsServer = ListStringIterator(properties.dnsServers.mapNotNull { it.hostAddress })
                gateway = ListStringIterator(
                    properties.routes
                        .filter { it.destination.prefixLength == 0 }
                        .mapNotNull { it.gateway }
                        .filterNot { it.isAnyLocalAddress }
                        .mapNotNull { it.hostAddress }
                )
                var interfaceFlags = 0
                if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    interfaceFlags = interfaceFlags or OsConstants.IFF_UP or OsConstants.IFF_RUNNING
                }
                if (systemInterface.isLoopback) interfaceFlags = interfaceFlags or OsConstants.IFF_LOOPBACK
                if (systemInterface.isPointToPoint) interfaceFlags = interfaceFlags or OsConstants.IFF_POINTOPOINT
                if (systemInterface.supportsMulticast()) interfaceFlags = interfaceFlags or OsConstants.IFF_MULTICAST
                flags = interfaceFlags
                metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            }
        }
        return ListNetworkInterfaceIterator(interfaces)
    }

    private fun updateDefaultInterface(
        network: Network?,
        listener: io.nekohasekai.libbox.InterfaceUpdateListener
    ) {
        if (interfaceUpdateListener !== listener) return
        val properties = network?.let(connectivityManager::getLinkProperties)
        val capabilities = network?.let(connectivityManager::getNetworkCapabilities)
        if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) return
        val name = properties?.interfaceName.orEmpty()
        val index = try {
            java.net.NetworkInterface.getByName(name)?.index ?: 0
        } catch (exception: java.net.SocketException) {
            Log.w(TAG, "Default network interface lookup failed (${exception.javaClass.simpleName})")
            0
        }
        listener.updateDefaultInterface(
            name,
            index,
            capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false,
            false
        )
        listener.updateNetworkPath(name)
    }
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
        android.net.IpPrefix(java.net.InetAddress.getByName(address()), prefix())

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
    }
}

private class ListStringIterator(private val values: List<String>) : StringIterator {
    private var index = 0

    override fun len() = values.size
    override fun hasNext() = index < values.size
    override fun next() = values[index++]
}

private class ListNetworkInterfaceIterator(
    private val values: List<LibboxNetworkInterface>
) : NetworkInterfaceIterator {
    private var index = 0

    override fun hasNext() = index < values.size
    override fun next(): LibboxNetworkInterface? = values.getOrNull(index++)
}
