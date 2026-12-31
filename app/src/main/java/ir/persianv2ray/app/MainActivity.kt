package ir.persianv2ray.app

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.VpnService
import android.content.Context
import android.Manifest
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import ir.persianv2ray.app.vpn.ConfigParser
import ir.persianv2ray.app.vpn.formatConnectionDuration
import ir.persianv2ray.app.vpn.PersianVpnService
import ir.persianv2ray.app.vpn.ServerConnectivityTester
import ir.persianv2ray.app.vpn.ServerProfile
import ir.persianv2ray.app.vpn.ServerProfileQuery
import ir.persianv2ray.app.vpn.VpnProfileStore
import ir.persianv2ray.app.vpn.VpnState
import ir.persianv2ray.app.vpn.VpnStatus

private data class Skin(val name: String, val bg: Color, val panel: Color, val accent: Color, val secondary: Color, val dark: Boolean)
private val skins = listOf(
    Skin("دخترونه", Color(0xFF241827), Color(0xFF38243A), Color(0xFFFF91C8), Color(0xFFC9A4F5), true),
    Skin("پسرانه", Color(0xFF17191D), Color(0xFF292B30), Color(0xFFFFD43B), Color(0xFFE99B26), true),
    Skin("مدیران", Color(0xFFF2F7F2), Color(0xFFFFFFFF), Color(0xFF087A45), Color(0xFF54A879), false),
    Skin("خانومی", Color(0xFFEAF5F0), Color(0xFFF9FFFF), Color(0xFF79AFA0), Color(0xFF78BDE0), false),
    Skin("مردانه", Color(0xFF171F2B), Color(0xFF273447), Color(0xFF438BFF), Color(0xFF8A9BB3), true)
)
data class PhoneNetworkState(val technology: String = "در حال بررسی", val signal: String = "نامشخص", val level: Int = 0, val transport: String = "در حال بررسی")

private const val PHONE_PERMISSION_REQUIRED = "برای نمایش قدرت آنتن، مجوز تلفن لازم است"

class MainActivity : ComponentActivity() {
    private val phoneState = mutableStateOf(PhoneNetworkState())
    private var telephonyManager: TelephonyManager? = null
    private var signalCallback: TelephonyCallback? = null
    private var pendingVpnConfig: String? = null
    private val phonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refreshPhoneNetwork(granted)
    }

    private fun refreshPhoneNetwork(
        hasPermission: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ActivityCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
    ) {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val transport = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "وای‌فای"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "شبکه موبایل"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "اترنت"
            else -> "بدون اتصال"
        }
        clearSignalCallback()
        val technology = transport
        when {
            transport != "شبکه موبایل" -> {
                phoneState.value = PhoneNetworkState(technology, "فقط برای شبکهٔ موبایل", 0, transport)
            }
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> {
                phoneState.value = PhoneNetworkState(technology, "نمایش سیگنال به Android 12 یا بالاتر نیاز دارد", 0, transport)
            }
            !hasPermission -> {
                phoneState.value = PhoneNetworkState(technology, PHONE_PERMISSION_REQUIRED, 0, transport)
            }
            else -> {
                try {
                    val manager = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
                    telephonyManager = manager
                    val callback = object : TelephonyCallback(), TelephonyCallback.SignalStrengthsListener {
                        override fun onSignalStrengthsChanged(signalStrength: SignalStrength) {
                            val level = signalStrength.level.coerceIn(0, 4)
                            phoneState.value = phoneState.value.copy(
                                signal = when (level) {
                                    4 -> "عالی"
                                    3 -> "خوب"
                                    2 -> "متوسط"
                                    1 -> "ضعیف"
                                    else -> "بسیار ضعیف"
                                },
                                level = level
                            )
                        }
                    }
                    phoneState.value = PhoneNetworkState(technology, "در حال دریافت قدرت آنتن…", 0, transport)
                    manager.registerTelephonyCallback(mainExecutor, callback)
                    signalCallback = callback
                } catch (_: SecurityException) {
                    phoneState.value = PhoneNetworkState(technology, "دسترسی داده نشد", 0, transport)
                } catch (_: Exception) {
                    phoneState.value = PhoneNetworkState(technology, "قدرت آنتن در دسترس نیست", 0, transport)
                }
            }
        }
    }

    private fun clearSignalCallback() {
        val callback = signalCallback ?: return
        signalCallback = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            telephonyManager?.unregisterTelephonyCallback(callback)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPhoneNetwork()
    }

    override fun onDestroy() {
        clearSignalCallback()
        super.onDestroy()
    }

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val config = pendingVpnConfig
        pendingVpnConfig = null
        if (result.resultCode == Activity.RESULT_OK && config != null) {
            startVpnService(config)
        }
    }
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            requestVpnAuthorization()
        }

    private fun requestVpnAuthorization() {
        val config = pendingVpnConfig ?: return
        val request = VpnService.prepare(this)
        if (request != null) {
            vpnPermission.launch(request)
        } else {
            pendingVpnConfig = null
            startVpnService(config)
        }
    }

    private fun startVpnService(config: String) {
        ContextCompat.startForegroundService(
            this,
            Intent(this, PersianVpnService::class.java)
                .setAction(PersianVpnService.ACTION_START)
                .putExtra(PersianVpnService.EXTRA_CONFIG, config)
        )
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PersianV2RayApp(
                onAskVpn = { config ->
                    pendingVpnConfig = config
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                        ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        requestVpnAuthorization()
                    }
                },
                onStopVpn = {
                    startService(Intent(this, PersianVpnService::class.java).setAction(PersianVpnService.ACTION_STOP))
                },
                networkState = phoneState.value,
                onRequestPhonePermission = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        phonePermission.launch(Manifest.permission.READ_PHONE_STATE)
                    }
                }
            )
        }
    }
}

private fun decodeQrFromImage(context: Context, uri: Uri): String {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val boundsStream = resolver.openInputStream(uri) ?: error("تصویر انتخاب‌شده خوانده نشد.")
    boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "فایل تصویر معتبر نیست." }
    require(bounds.outWidth.toLong() * bounds.outHeight <= MAX_QR_IMAGE_PIXELS) { "تصویر بیش از حد بزرگ است." }
    var sampleSize = 1
    while (bounds.outWidth / sampleSize > MAX_QR_DIMENSION || bounds.outHeight / sampleSize > MAX_QR_DIMENSION) {
        sampleSize *= 2
    }
    val bitmap = resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(
            stream,
            null,
            BitmapFactory.Options().apply { inSampleSize = sampleSize }
        )
    } ?: error("تصویر QR رمزگشایی نشد.")
    try {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
        val hints = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true
        )
        val reader = MultiFormatReader()
        val result = try {
            reader.decode(BinaryBitmap(HybridBinarizer(source)), hints)
        } catch (_: com.google.zxing.NotFoundException) {
            reader.decode(BinaryBitmap(HybridBinarizer(source.rotateCounterClockwise())), hints)
        }
        return result.text.trim().also { require(it.isNotEmpty()) { "QR خالی است." } }
    } finally {
        bitmap.recycle()
    }
}

private const val MAX_QR_DIMENSION = 2048
private const val MAX_QR_IMAGE_PIXELS = 100_000_000L

@Composable
private fun PersianV2RayApp(
    onAskVpn: (String) -> Unit,
    onStopVpn: () -> Unit,
    networkState: PhoneNetworkState,
    onRequestPhonePermission: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val profileStore = remember { VpnProfileStore(context) }
    var skinIndex by remember { mutableIntStateOf(profileStore.themeIndex()) }
    val skin = skins[skinIndex]
    var tab by remember { mutableIntStateOf(0) }
    var link by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var manualProtocol by remember { mutableStateOf("vless") }
    var manualName by remember { mutableStateOf("") }
    var manualHost by remember { mutableStateOf("") }
    var manualPort by remember { mutableStateOf("") }
    var manualCredential by remember { mutableStateOf("") }
    var manualTls by remember { mutableStateOf(true) }
    var showProtocolPicker by remember { mutableStateOf(false) }
    var showThemes by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var favoritesOnly by remember { mutableStateOf(false) }
    var groupFilter by remember { mutableStateOf<String?>(null) }
    var showGroupMenu by remember { mutableStateOf(false) }
    var editingProfile by remember { mutableStateOf<ServerProfile?>(null) }
    var editingName by remember { mutableStateOf("") }
    var editingGroup by remember { mutableStateOf("") }
    var editingConfig by remember { mutableStateOf("") }
    var profilePendingDeletion by remember { mutableStateOf<ServerProfile?>(null) }
    var message by remember { mutableStateOf("برای شروع، یک کانفیگ معتبر وارد کنید.") }
    var tcpTestRunning by remember { mutableStateOf(false) }
    var tcpTestProfileId by remember { mutableStateOf<String?>(null) }
    var tcpTestLatencyMillis by remember { mutableStateOf<Long?>(null) }
    var tcpTestError by remember { mutableStateOf<String?>(null) }
    val qrImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { imageUri ->
        if (imageUri != null) {
            importing = true
            scope.launch {
                try {
                    link = withContext(Dispatchers.IO) { decodeQrFromImage(context, imageUri) }
                    message = "متن QR خوانده شد؛ برای افزودن، آن را اعتبارسنجی کنید."
                } catch (_: Exception) {
                    message = "از تصویر انتخاب‌شده QR معتبر خوانده نشد."
                } finally {
                    importing = false
                }
            }
        }
    }
    var profiles by remember { mutableStateOf<List<ServerProfile>>(emptyList()) }
    var selectedProfileId by remember { mutableStateOf<String?>(null) }
    val vpnState by VpnState.state.collectAsState()
    var elapsedRealtime by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(vpnState.connectedAt) {
        while (vpnState.connectedAt != null) {
            elapsedRealtime = SystemClock.elapsedRealtime()
            delay(1_000)
        }
        elapsedRealtime = SystemClock.elapsedRealtime()
    }
    LaunchedEffect(profileStore) {
        try {
            val saved = withContext(Dispatchers.IO) {
                profileStore.load() to profileStore.selectedId()
            }
            profiles = saved.first
            selectedProfileId = saved.second?.takeIf { id -> profiles.any { it.id == id } }
                ?: profiles.firstOrNull()?.id
            withContext(Dispatchers.IO) { profileStore.setSelectedId(selectedProfileId) }
        } catch (_: Exception) {
            message = "ذخیرهٔ سرورها خوانده نشد. داده‌های برنامه را بررسی کنید."
        }
    }
    val selectedProfile = profiles.firstOrNull { it.id == selectedProfileId } ?: profiles.firstOrNull()
    LaunchedEffect(selectedProfileId, networkState.transport, vpnState.status) {
        tcpTestProfileId = null
        tcpTestLatencyMillis = null
        tcpTestError = null
    }
    val visibleProfiles = remember(profiles, searchQuery, favoritesOnly, groupFilter) {
        ServerProfileQuery.filter(profiles, searchQuery, favoritesOnly, groupFilter)
    }
    val profileGroups = remember(profiles) {
        profiles.map { it.group.trim() }.filter(String::isNotEmpty).distinct().sorted()
    }
    val transition = rememberInfiniteTransition(label = "connect")
    val pulse by transition.animateFloat(
        initialValue = 1f, targetValue = 1.045f,
        animationSpec = infiniteRepeatable(tween(1300, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse"
    )
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    MaterialTheme(colorScheme = if (skin.dark) darkColorScheme(primary = skin.accent, background = skin.bg, surface = skin.panel) else lightColorScheme(primary = skin.accent, background = skin.bg, surface = skin.panel)) {
        Scaffold(containerColor = skin.bg, bottomBar = {
            NavigationBar(containerColor = skin.panel) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Home, null) }, label = { Text("اتصال") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Speed, null) }, label = { Text("تأخیر سرور") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.ContentPaste, null) }, label = { Text("تغییر لینک") })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Palette, null) }, label = { Text("تم‌ها") })
            }
        }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 18.dp)) {
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("پرشین وی‌تو‌ری", color = if (skin.dark) Color.White else Color(0xFF17251F), fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
                        Text("اتصال امن، ساده و هوشمند", color = if (skin.dark) Color.LightGray else Color(0xFF62736A), fontSize = 12.sp)
                    }
                    Surface(shape = CircleShape, color = skin.panel, border = BorderStroke(1.dp, skin.accent.copy(alpha = .35f))) {
                        Icon(Icons.Default.Tune, null, tint = skin.accent, modifier = Modifier.padding(12.dp).clickable { showThemes = true })
                    }
                }
                Spacer(Modifier.height(18.dp))
                when (tab) {
                    0 -> {
                        val connected = vpnState.status == VpnStatus.CONNECTED
                        val connecting = vpnState.status == VpnStatus.CONNECTING || vpnState.status == VpnStatus.DISCONNECTING
                        Card(colors = CardDefaults.cardColors(containerColor = skin.panel), shape = RoundedCornerShape(28.dp), border = BorderStroke(1.dp, skin.accent.copy(alpha = .25f)), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    when (vpnState.status) {
                                        VpnStatus.CONNECTED -> "اتصال برقرار است"
                                        VpnStatus.CONNECTING -> "در حال اتصال"
                                        VpnStatus.DISCONNECTING -> "در حال قطع اتصال"
                                        VpnStatus.ERROR -> "اتصال برقرار نشد"
                                        VpnStatus.DISCONNECTED -> "آمادهٔ اتصال"
                                    },
                                    color = skin.accent,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Spacer(Modifier.height(17.dp))
                                Box(Modifier.size(176.dp).scale(if (connecting) pulse else 1f), contentAlignment = Alignment.Center) {
                                    Surface(shape = CircleShape, color = skin.accent.copy(alpha = .10f), border = BorderStroke(1.dp, skin.accent.copy(alpha = .45f)), modifier = Modifier.fillMaxSize()) {}
                                    Surface(shape = CircleShape, color = skin.accent.copy(alpha = .18f), modifier = Modifier.size(142.dp)) {}
                                    Button(
                                        enabled = !connecting && (connected || selectedProfile != null),
                                        onClick = {
                                            if (connected) onStopVpn()
                                            else selectedProfile?.let { onAskVpn(it.config) }
                                        },
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = skin.accent,
                                            contentColor = if (skin.dark) Color(0xFF171717) else Color.White
                                        ),
                                        modifier = Modifier.size(112.dp),
                                        elevation = ButtonDefaults.buttonElevation(defaultElevation = 12.dp)
                                    ) {
                                        Text(if (connected) "قطع اتصال" else "اتصال", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    if (vpnState.status == VpnStatus.ERROR) vpnState.message else message,
                                    color = if (skin.dark) Color.LightGray else Color(0xFF52645A),
                                    fontSize = 11.sp,
                                    textAlign = TextAlign.Center
                                )
                                if (selectedProfile != null) {
                                    Text(
                                        "سرور انتخاب‌شده: ${selectedProfile.name}",
                                        color = if (skin.dark) Color.LightGray else Color(0xFF52645A),
                                        fontSize = 11.sp
                                    )
                                }
                                vpnState.connectedAt?.let { startedAt ->
                                    if (connected) {
                                        Text(
                                            "مدت اتصال: ${formatConnectionDuration(startedAt, elapsedRealtime)}",
                                            color = if (skin.dark) Color.LightGray else Color(0xFF52645A),
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            StatCard("دانلود", "—", "مگابیت/ثانیه", skin, Modifier.weight(1f))
                            StatCard("آپلود", "—", "مگابیت/ثانیه", skin, Modifier.weight(1f))
                            StatCard("پینگ", "—", "میلی‌ثانیه", skin, Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(10.dp))
                        NetworkStatusCard(networkState, skin, onRequestPhonePermission)
                        Spacer(Modifier.height(15.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("سرورهای من", color = if (skin.dark) Color.White else Color(0xFF17251F), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text("${profiles.size} کانفیگ", color = skin.accent, fontSize = 12.sp)
                        }
                        if (profiles.isNotEmpty()) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("جست‌وجوی سرور") },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }
                            )
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                FilterChip(
                                    selected = favoritesOnly,
                                    onClick = { favoritesOnly = !favoritesOnly },
                                    label = { Text("علاقه‌مندی‌ها") },
                                    leadingIcon = { Icon(Icons.Default.Star, contentDescription = null) }
                                )
                                Box {
                                    TextButton(onClick = { showGroupMenu = true }) {
                                        Icon(Icons.Default.Folder, contentDescription = null)
                                        Spacer(Modifier.width(4.dp))
                                        Text(groupFilter ?: "همهٔ گروه‌ها")
                                    }
                                    DropdownMenu(
                                        expanded = showGroupMenu,
                                        onDismissRequest = { showGroupMenu = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("همهٔ گروه‌ها") },
                                            onClick = {
                                                groupFilter = null
                                                showGroupMenu = false
                                            }
                                        )
                                        profileGroups.forEach { group ->
                                            DropdownMenuItem(
                                                text = { Text(group) },
                                                onClick = {
                                                    groupFilter = group
                                                    showGroupMenu = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (profiles.isEmpty()) {
                            Card(colors = CardDefaults.cardColors(containerColor = skin.panel), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Default.Cloud, null, tint = skin.accent, modifier = Modifier.size(30.dp))
                                    Text("هنوز لینکی اضافه نشده", color = if (skin.dark) Color.White else Color.DarkGray, fontWeight = FontWeight.SemiBold)
                                    Text("از بخش «تغییر لینک» لینک سرور را وارد کنید", color = if (skin.dark) Color.LightGray else Color.Gray, fontSize = 11.sp)
                                }
                            }
                        } else if (visibleProfiles.isEmpty()) {
                            InfoCard(skin, "سروری با این عبارت یا فیلتر پیدا نشد.")
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f, fill = false)) {
                                items(visibleProfiles, key = { it.id }) { profile ->
                                    ServerRow(
                                        profile = profile,
                                        skin = skin,
                                        selected = profile.id == selectedProfile?.id,
                                        connected = connected && profile.id == selectedProfile?.id,
                                        profileInUse = profile.id == selectedProfile?.id &&
                                            vpnState.status !in setOf(VpnStatus.DISCONNECTED, VpnStatus.ERROR),
                                        operationPending = importing,
                                        onSelect = {
                                            if (profile.id != selectedProfileId &&
                                                vpnState.status !in setOf(VpnStatus.DISCONNECTED, VpnStatus.ERROR)
                                            ) {
                                                message = "برای تغییر سرور، ابتدا اتصال فعلی را قطع کنید."
                                            } else {
                                                selectedProfileId = profile.id
                                                profileStore.setSelectedId(profile.id)
                                            }
                                        },
                                        onToggleFavorite = {
                                            importing = true
                                            scope.launch {
                                                try {
                                                    profiles = withContext(Dispatchers.IO) {
                                                        profileStore.update(profile.copy(favorite = !profile.favorite))
                                                        profileStore.load()
                                                    }
                                                } catch (_: Exception) {
                                                    message = "به‌روزرسانی علاقه‌مندی انجام نشد."
                                                } finally {
                                                    importing = false
                                                }
                                            }
                                        },
                                        onEdit = {
                                            editingProfile = profile
                                            editingName = profile.name
                                            editingGroup = profile.group
                                            editingConfig = profile.config
                                        },
                                        onCopy = {
                                            try {
                                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                clipboard.setPrimaryClip(ClipData.newPlainText("کانفیگ VPN", profile.config))
                                                message = "JSON کانفیگ کپی شد."
                                            } catch (_: Exception) {
                                                message = "کپی کانفیگ انجام نشد."
                                            }
                                        },
                                        onShare = {
                                            try {
                                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_TEXT, profile.config)
                                                }
                                                context.startActivity(Intent.createChooser(shareIntent, "اشتراک‌گذاری کانفیگ"))
                                            } catch (_: Exception) {
                                                message = "اشتراک‌گذاری کانفیگ انجام نشد."
                                            }
                                        },
                                        onDelete = {
                                            profilePendingDeletion = profile
                                        }
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Spacer(Modifier.height(8.dp))
                    }
                    1 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        Text("اندازه‌گیری تأخیر سرور", color = if (skin.dark) Color.White else Color.DarkGray, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        InfoCard(
                            skin,
                            "این آزمون فقط برقراری اتصال TCP به نشانی و درگاه سرور را می‌سنجد؛ اعتبار کانفیگ، ورود پروتکل یا دسترسی اینترنت از تونل را تأیید نمی‌کند."
                        )
                        Spacer(Modifier.height(12.dp))
                        if (selectedProfile == null) {
                            InfoCard(skin, "برای آزمون، ابتدا یک سرور انتخاب یا اضافه کنید.")
                        } else {
                            Text(
                                "سرور: ${selectedProfile.name} (${selectedProfile.host}:${selectedProfile.port})",
                                color = if (skin.dark) Color.LightGray else Color.DarkGray,
                                fontSize = 13.sp
                            )
                            Spacer(Modifier.height(8.dp))
                            val vpnBusy = vpnState.status !in setOf(VpnStatus.DISCONNECTED, VpnStatus.ERROR)
                            val endpointAvailable = selectedProfile.host.isNotBlank() &&
                                selectedProfile.port in 1..65535
                            if (!endpointAvailable) {
                                InfoCard(skin, "این JSON نشانی و درگاه معتبر برای آزمون TCP ندارد.")
                            } else if (vpnBusy) {
                                InfoCard(skin, "برای جلوگیری از عبور آزمون از تونل، ابتدا VPN را قطع کنید.")
                            }
                            Button(
                                enabled = !tcpTestRunning && !vpnBusy && endpointAvailable,
                                onClick = {
                                    val testedProfile = selectedProfile
                                    tcpTestRunning = true
                                    tcpTestProfileId = testedProfile.id
                                    tcpTestLatencyMillis = null
                                    tcpTestError = null
                                    scope.launch {
                                        try {
                                            tcpTestLatencyMillis = withContext(Dispatchers.IO) {
                                                ServerConnectivityTester.measureTcpConnectMillis(
                                                    testedProfile.host,
                                                    testedProfile.port
                                                )
                                            }
                                        } catch (_: java.net.SocketTimeoutException) {
                                            tcpTestError = "در مهلت ۵ ثانیه‌ای پاسخی از درگاه سرور دریافت نشد."
                                        } catch (_: Exception) {
                                            tcpTestError = "اتصال TCP برقرار نشد. نشانی، درگاه و وضعیت شبکه را بررسی کنید."
                                        } finally {
                                            tcpTestRunning = false
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = skin.accent)
                            ) {
                                Text(if (tcpTestRunning) "در حال آزمون…" else "آزمون اتصال TCP")
                            }
                            if (tcpTestProfileId == selectedProfile.id) {
                                when {
                                    tcpTestLatencyMillis != null -> StatCard(
                                        "زمان برقراری TCP",
                                        tcpTestLatencyMillis?.toString().orEmpty(),
                                        "میلی‌ثانیه",
                                        skin,
                                        Modifier.fillMaxWidth()
                                    )
                                    tcpTestError != null -> InfoCard(skin, tcpTestError.orEmpty())
                                }
                            }
                        }
                    }
                    2 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        Text("افزودن یا تغییر لینک", color = if (skin.dark) Color.White else Color.DarkGray, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = link,
                            onValueChange = { link = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("لینک، اشتراک یا JSON کانفیگ") },
                            placeholder = { Text("vless:// ... یا https:// ...") },
                            minLines = 3,
                            maxLines = 6
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            enabled = !importing,
                            onClick = {
                                val input = link
                                importing = true
                                scope.launch {
                                    try {
                                        val parsed = withContext(Dispatchers.IO) { ConfigParser.parseImport(input) }
                                        val addedCount = withContext(Dispatchers.IO) { profileStore.add(parsed) }
                                        profiles = withContext(Dispatchers.IO) { profileStore.load() }
                                        if (selectedProfileId == null) selectedProfileId = profiles.firstOrNull()?.id
                                        if (selectedProfileId != null) profileStore.setSelectedId(selectedProfileId)
                                        message = when {
                                            addedCount == 0 -> "این کانفیگ قبلاً اضافه شده است."
                                            addedCount == 1 -> "کانفیگ ${parsed.first().protocol} اضافه شد."
                                            else -> "$addedCount کانفیگ از اشتراک اضافه شد."
                                        }
                                        link = ""
                                        tab = 0
                                    } catch (exception: IllegalArgumentException) {
                                        message = exception.message ?: "فرمت کانفیگ معتبر نیست."
                                    } catch (_: Exception) {
                                        message = "واردکردن کانفیگ انجام نشد. پیوند اشتراک یا اینترنت را بررسی کنید."
                                    } finally {
                                        importing = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = skin.accent),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Default.Add, null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (importing) "در حال بررسی و واردکردن…" else "اعتبارسنجی و افزودن")
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val copied = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                                if (!copied.isNullOrBlank()) link = copied else message = "متنی در کلیپ‌بورد پیدا نشد."
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.ContentPaste, null)
                            Spacer(Modifier.width(6.dp))
                            Text("واردکردن از کلیپ‌بورد")
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            enabled = !importing,
                            onClick = { qrImagePicker.launch("image/*") },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("خواندن QR از تصویر")
                        }
                        Spacer(Modifier.height(18.dp))
                        Text("افزودن دستی سرور", color = if (skin.dark) Color.White else Color.DarkGray, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Box {
                            OutlinedButton(onClick = { showProtocolPicker = true }) {
                                Text(
                                    when (manualProtocol) {
                                        "vless" -> "VLESS"
                                        "vmess" -> "VMess"
                                        "trojan" -> "Trojan"
                                        else -> "Shadowsocks"
                                    }
                                )
                            }
                            DropdownMenu(
                                expanded = showProtocolPicker,
                                onDismissRequest = { showProtocolPicker = false }
                            ) {
                                listOf("vless" to "VLESS", "vmess" to "VMess", "trojan" to "Trojan", "shadowsocks" to "Shadowsocks")
                                    .forEach { (value, label) ->
                                        DropdownMenuItem(
                                            text = { Text(label) },
                                            onClick = {
                                                manualProtocol = value
                                                showProtocolPicker = false
                                            }
                                        )
                                    }
                            }
                        }
                        OutlinedTextField(
                            value = manualName,
                            onValueChange = { manualName = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("نام سرور (اختیاری)") },
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = manualHost,
                            onValueChange = { manualHost = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("نشانی سرور") },
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = manualPort,
                            onValueChange = { manualPort = it.filter(Char::isDigit).take(5) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("درگاه") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = manualCredential,
                            onValueChange = { manualCredential = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = {
                                Text(
                                    when (manualProtocol) {
                                        "vless", "vmess" -> "شناسه UUID"
                                        "trojan" -> "گذرواژه"
                                        else -> "روش رمزگذاری:گذرواژه"
                                    }
                                )
                            },
                            singleLine = true
                        )
                        if (manualProtocol != "trojan" && manualProtocol != "shadowsocks") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = manualTls, onCheckedChange = { manualTls = it })
                                Text("استفاده از TLS")
                            }
                        }
                        Button(
                            enabled = !importing,
                            onClick = {
                                importing = true
                                scope.launch {
                                    try {
                                        val profile = withContext(Dispatchers.IO) {
                                            ConfigParser.parseManual(
                                                manualProtocol,
                                                manualHost,
                                                manualPort,
                                                manualCredential,
                                                manualName,
                                                manualTls
                                            )
                                        }
                                        withContext(Dispatchers.IO) { profileStore.add(listOf(profile)) }
                                        profiles = withContext(Dispatchers.IO) { profileStore.load() }
                                        selectedProfileId = profiles.firstOrNull { it.config == profile.config }?.id
                                        profileStore.setSelectedId(selectedProfileId)
                                        message = "سرور دستی ذخیره شد."
                                        manualName = ""
                                        manualHost = ""
                                        manualPort = ""
                                        manualCredential = ""
                                        tab = 0
                                    } catch (exception: IllegalArgumentException) {
                                        message = exception.message ?: "اطلاعات سرور معتبر نیست."
                                    } catch (_: Exception) {
                                        message = "ذخیرهٔ سرور انجام نشد."
                                    } finally {
                                        importing = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = skin.accent),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("اعتبارسنجی و ذخیرهٔ سرور")
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "پشتیبانی لینک: VLESS، VMess، Trojan و Shadowsocks؛ اشتراک HTTPS و کانفیگ sing-box JSON.",
                            color = if (skin.dark) Color.LightGray else Color.Gray,
                            fontSize = 11.sp
                        )
                        Spacer(Modifier.height(12.dp))
                        InfoCard(
                            skin,
                            "اطلاعات حساس کانفیگ فقط در فضای خصوصی برنامه ذخیره می‌شود. QR از تصویر خوانده می‌شود؛ اسکن زنده با دوربین و تازه‌سازی خودکار اشتراک هنوز در دسترس نیست."
                        )
                        Spacer(Modifier.height(20.dp))
                    }
                    3 -> {
                        Text("انتخاب ظاهر برنامه", color = if (skin.dark) Color.White else Color.DarkGray, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(12.dp))
                        skins.forEachIndexed { index, item ->
                            Card(colors = CardDefaults.cardColors(containerColor = item.panel), border = BorderStroke(if (index == skinIndex) 2.dp else 1.dp, item.accent), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 9.dp).clickable {
                                skinIndex = index
                                profileStore.setThemeIndex(index)
                            }) {
                                Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Surface(color = item.accent, shape = CircleShape, modifier = Modifier.size(30.dp)) {}
                                    Spacer(Modifier.width(12.dp))
                                    Text(item.name, color = if (item.dark) Color.White else Color(0xFF26352E), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    if (index == skinIndex) Icon(Icons.Default.CheckCircle, null, tint = item.accent)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (showThemes) {
            AlertDialog(
                onDismissRequest = { showThemes = false },
                title = { Text("انتخاب تم") },
                text = {
                    Column {
                        skins.forEachIndexed { index, item ->
                            Text(
                                item.name,
                                Modifier.fillMaxWidth().clickable {
                                    skinIndex = index
                                    profileStore.setThemeIndex(index)
                                    showThemes = false
                                }.padding(10.dp)
                            )
                        }
                        editingProfile?.let { profile ->
                            AlertDialog(
                                onDismissRequest = { editingProfile = null },
                                title = { Text("ویرایش مشخصات سرور") },
                                text = {
                                    Column(
                                        Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = editingName,
                                            onValueChange = { editingName = it },
                                            label = { Text("نام سرور") },
                                            singleLine = true
                                        )
                                        OutlinedTextField(
                                            value = editingGroup,
                                            onValueChange = { editingGroup = it },
                                            label = { Text("گروه (اختیاری)") },
                                            singleLine = true
                                        )
                                        OutlinedTextField(
                                            value = editingConfig,
                                            onValueChange = { editingConfig = it },
                                            label = { Text("کانفیگ JSON sing-box") },
                                            minLines = 4,
                                            maxLines = 10
                                        )
                                    }
                                },
                                confirmButton = {
                                    TextButton(
                                        enabled = !importing,
                                        onClick = {
                                            importing = true
                                            scope.launch {
                                                try {
                                                    val parsed = withContext(Dispatchers.IO) {
                                                        ConfigParser.parseImport(editingConfig).single()
                                                    }
                                                    profiles = withContext(Dispatchers.IO) {
                                                        profileStore.update(
                                                            profile.copy(
                                                                name = editingName,
                                                                group = editingGroup,
                                                                protocol = parsed.protocol,
                                                                host = parsed.host,
                                                                port = parsed.port,
                                                                config = parsed.config
                                                            )
                                                        )
                                                        profileStore.load()
                                                    }
                                                    message = "مشخصات و کانفیگ سرور ذخیره شد."
                                                    editingProfile = null
                                                } catch (exception: IllegalArgumentException) {
                                                    message = exception.message ?: "مشخصات سرور معتبر نیست."
                                                } catch (_: Exception) {
                                                    message = "ذخیرهٔ مشخصات سرور انجام نشد."
                                                } finally {
                                                    importing = false
                                                }
                                            }
                                        }
                                    ) { Text(if (importing) "در حال اعتبارسنجی…" else "ذخیره") }
                                },
                                dismissButton = {
                                    TextButton(onClick = { editingProfile = null }) { Text("انصراف") }
                                }
                            )
                        }
                        profilePendingDeletion?.let { profile ->
                            AlertDialog(
                                onDismissRequest = { profilePendingDeletion = null },
                                title = { Text("حذف سرور") },
                                text = { Text("«${profile.name}» از فهرست حذف شود؟") },
                                confirmButton = {
                                    TextButton(
                                        enabled = !importing,
                                        onClick = {
                                            if (profile.id == selectedProfile?.id &&
                                                vpnState.status !in setOf(VpnStatus.DISCONNECTED, VpnStatus.ERROR)
                                            ) {
                                                message = "ابتدا اتصال این سرور را قطع کنید."
                                            } else {
                                                importing = true
                                                scope.launch {
                                                    try {
                                                        val updated = withContext(Dispatchers.IO) {
                                                            profileStore.remove(profile.id)
                                                            profileStore.load()
                                                        }
                                                        profiles = updated
                                                        if (selectedProfileId == profile.id) {
                                                            selectedProfileId = profiles.firstOrNull()?.id
                                                            withContext(Dispatchers.IO) {
                                                                profileStore.setSelectedId(selectedProfileId)
                                                            }
                                                        }
                                                        message = "سرور حذف شد."
                                                        profilePendingDeletion = null
                                                    } catch (_: Exception) {
                                                        message = "حذف سرور انجام نشد."
                                                    } finally {
                                                        importing = false
                                                    }
                                                }
                                            }
                                        }
                                    ) { Text(if (importing) "در حال ذخیره…" else "حذف") }
                                },
                                dismissButton = {
                                    TextButton(onClick = { profilePendingDeletion = null }) { Text("انصراف") }
                                }
                            )
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showThemes = false }) { Text("بستن") } }
            )
        }
    }
    }
}

@Composable
private fun StatCard(title: String, value: String, unit: String, skin: Skin, modifier: Modifier = Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = skin.panel), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(title, color = if (skin.dark) Color.LightGray else Color.Gray, fontSize = 11.sp)
            Spacer(Modifier.height(5.dp))
            Text(value, color = if (skin.dark) Color.White else Color(0xFF1E3027), fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(unit, color = skin.accent, fontSize = 10.sp)
        }
    }
}
@Composable
private fun InfoCard(skin: Skin, text: String) {
    Card(colors = CardDefaults.cardColors(containerColor = skin.panel), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Text(text, color = if (skin.dark) Color.LightGray else Color(0xFF53645A), fontSize = 12.sp, modifier = Modifier.padding(16.dp))
    }
}
@Composable
private fun ServerRow(
    profile: ServerProfile,
    skin: Skin,
    selected: Boolean,
    connected: Boolean,
    profileInUse: Boolean,
    operationPending: Boolean,
    onSelect: () -> Unit,
    onToggleFavorite: () -> Unit,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember(profile.id) { mutableStateOf(false) }
    Card(
        colors = CardDefaults.cardColors(containerColor = skin.panel),
        border = if (selected) BorderStroke(1.dp, skin.accent) else null,
        shape = RoundedCornerShape(15.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onSelect)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (profile.favorite) Icons.Default.Star else Icons.Default.Bolt,
                contentDescription = if (profile.favorite) "سرور محبوب" else null,
                tint = skin.accent
            )
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(profile.name, color = if (skin.dark) Color.White else Color.DarkGray, fontWeight = FontWeight.Bold)
                Text(
                    if (profile.port > 0) "${profile.protocol} • ${profile.host}:${profile.port}" else "${profile.protocol} • sing-box",
                    color = if (skin.dark) Color.LightGray else Color.Gray,
                    fontSize = 10.sp
                )
                if (profile.group.isNotBlank()) {
                    Text(
                        "گروه: ${profile.group}",
                        color = if (skin.dark) Color.LightGray else Color.Gray,
                        fontSize = 10.sp
                    )
                }
            }
            if (connected) {
                Text("متصل", color = skin.accent, fontSize = 10.sp)
            } else if (selected) {
                Text("انتخاب‌شده", color = skin.accent, fontSize = 10.sp)
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, "گزینه‌های ${profile.name}", tint = skin.accent)
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(if (profile.favorite) "حذف از علاقه‌مندی‌ها" else "افزودن به علاقه‌مندی‌ها") },
                        leadingIcon = {
                            Icon(if (profile.favorite) Icons.Default.StarBorder else Icons.Default.Star, null)
                        },
                        enabled = !operationPending,
                        onClick = {
                            menuExpanded = false
                            onToggleFavorite()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("ویرایش مشخصات و کانفیگ") },
                        leadingIcon = { Icon(Icons.Default.Edit, null) },
                        enabled = !profileInUse && !operationPending,
                        onClick = {
                            menuExpanded = false
                            onEdit()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("کپی JSON کانفیگ") },
                        leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                        onClick = {
                            menuExpanded = false
                            onCopy()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("اشتراک‌گذاری JSON") },
                        leadingIcon = { Icon(Icons.Default.Share, null) },
                        onClick = {
                            menuExpanded = false
                            onShare()
                        }
                    )
                    if (!profileInUse) {
                        DropdownMenuItem(
                            text = { Text("حذف سرور") },
                            leadingIcon = { Icon(Icons.Default.Delete, null) },
                            enabled = !operationPending,
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}


@Composable
private fun NetworkStatusCard(state: PhoneNetworkState, skin: Skin, onRequestPermission: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = skin.panel), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(13.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("وضعیت شبکه و آنتن گوشی", color = if (skin.dark) Color.White else Color(0xFF1E3027), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(state.technology, color = skin.accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("قدرت سیگنال موبایل: ${state.signal}", color = if (skin.dark) Color.LightGray else Color(0xFF52645A), fontSize = 11.sp, modifier = Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
                    (1..4).forEach { i ->
                        Box(Modifier.width(6.dp).height((5 + i * 4).dp).background(if (i <= state.level) skin.accent else skin.accent.copy(alpha = .18f), RoundedCornerShape(2.dp)))
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("مسیر اینترنت: ${state.transport}", color = if (skin.dark) Color.LightGray else Color(0xFF52645A), fontSize = 11.sp)
            if (state.signal == PHONE_PERMISSION_REQUIRED) {
                TextButton(onClick = onRequestPermission) { Text("اجازه نمایش قدرت آنتن", color = skin.accent, fontSize = 11.sp) }
            }
            Text("این شاخص قدرت سیگنال رادیویی موبایل است؛ در وای‌فای معیار کیفیت، وضعیت اتصال وای‌فای است.", color = if (skin.dark) Color.Gray else Color(0xFF78877F), fontSize = 9.sp)
        }
    }
}
