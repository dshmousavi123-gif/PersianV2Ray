package ir.persianv2ray.app.vpn

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import java.util.UUID

data class ServerProfile(
    val id: String,
    val name: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val config: String,
    val source: String,
    val favorite: Boolean = false,
    val group: String = ""
)

object ConfigParser {
    private val supportedProtocols = setOf("vless", "vmess", "trojan", "ss", "shadowsocks")
    private val shadowsocksMethods = setOf(
        "none",
        "aes-128-gcm",
        "aes-192-gcm",
        "aes-256-gcm",
        "chacha20-ietf-poly1305",
        "xchacha20-ietf-poly1305",
        "2022-blake3-aes-128-gcm",
        "2022-blake3-aes-256-gcm",
        "2022-blake3-chacha20-poly1305",
        "aes-128-ctr",
        "aes-192-ctr",
        "aes-256-ctr",
        "aes-128-cfb",
        "aes-192-cfb",
        "aes-256-cfb",
        "rc4-md5",
        "chacha20-ietf",
        "xchacha20"
    )

    fun parseImport(input: String): List<ServerProfile> {
        val value = input.trim()
        require(value.isNotEmpty()) { "ورودی خالی است." }
        require(value.length <= MAX_SUBSCRIPTION_BYTES) { "حجم ورودی بیش از حد مجاز است." }
        if (value.startsWith("{")) return listOf(parseJsonConfig(value))
        val candidates = decodeSubscription(value)
        val profiles = candidates.mapNotNull { line ->
            val candidate = line.trim()
            if (candidate.isEmpty() || candidate.startsWith("#")) null else parseLink(candidate)
        }
        require(profiles.isNotEmpty()) { "کانفیگ پشتیبانی‌شده‌ای در ورودی پیدا نشد." }
        return profiles.distinctBy { it.config }
    }

    fun parseLink(rawLink: String): ServerProfile {
        val value = rawLink.trim()
        require(value.isNotEmpty()) { "لینک خالی است." }
        val scheme = value.substringBefore("://", "").lowercase(Locale.ROOT)
        require(scheme in supportedProtocols) { "پروتکل این لینک پشتیبانی نمی‌شود." }
        return when (scheme) {
            "vmess" -> parseVmess(value)
            "ss", "shadowsocks" -> parseShadowsocks(value)
            else -> parseUriProtocol(value, scheme)
        }
    }

    fun parseManual(
        protocol: String,
        host: String,
        port: String,
        credential: String,
        name: String,
        tlsEnabled: Boolean
    ): ServerProfile {
        val normalizedProtocol = protocol.lowercase(Locale.ROOT)
        require(normalizedProtocol in setOf("vless", "vmess", "trojan", "shadowsocks")) {
            "پروتکل انتخاب‌شده پشتیبانی نمی‌شود."
        }
        val serverHost = host.trim().removePrefix("[").removeSuffix("]")
        require(serverHost.isNotBlank() && serverHost.length <= 253 && !serverHost.any(Char::isWhitespace)) {
            "نشانی سرور معتبر نیست."
        }
        val serverPort = port.toIntOrNull()
        require(serverPort != null && serverPort in 1..65535) { "درگاه سرور باید بین ۱ تا ۶۵۵۳۵ باشد." }
        val outbound = JSONObject()
            .put("type", normalizedProtocol)
            .put("tag", "proxy")
            .put("server", serverHost)
            .put("server_port", serverPort)
        when (normalizedProtocol) {
            "vless", "vmess" -> {
                require(isUuid(credential.trim())) { "شناسه UUID معتبر نیست." }
                outbound.put("uuid", credential.trim())
                if (normalizedProtocol == "vless") {
                    outbound.put("packet_encoding", "xudp")
                } else {
                    outbound.put("security", "auto")
                    outbound.put("alter_id", 0)
                }
            }
            "trojan" -> {
                require(credential.isNotBlank()) { "گذرواژه وارد نشده است." }
                outbound.put("password", credential)
            }
            "shadowsocks" -> {
                val separator = credential.indexOf(':')
                require(separator > 0 && separator < credential.lastIndex) {
                    "روش رمزگذاری و گذرواژه را با قالب method:password وارد کنید."
                }
                val method = credential.substring(0, separator).trim()
                require(method in shadowsocksMethods) { "روش رمزگذاری Shadowsocks پشتیبانی نمی‌شود." }
                outbound.put("method", method)
                outbound.put("password", credential.substring(separator + 1))
            }
        }
        if (tlsEnabled && normalizedProtocol != "shadowsocks") {
            outbound.put("tls", JSONObject()
                .put("enabled", true)
                .put("server_name", serverHost))
        } else if (normalizedProtocol == "trojan") {
            outbound.put("tls", JSONObject()
                .put("enabled", true)
                .put("server_name", serverHost))
        }
        return profile(
            name.trim().ifBlank { serverHost },
            normalizedProtocol.uppercase(Locale.ROOT),
            serverHost,
            serverPort,
            outbound,
            "manual"
        )
    }

    private fun parseUriProtocol(value: String, scheme: String): ServerProfile {
        val uri = URI(value)
        val host = requireNotNull(uri.host) { "نشانی سرور معتبر نیست." }.removePrefix("[").removeSuffix("]")
        val port = uri.port
        require(port in 1..65535) { "درگاه سرور باید بین ۱ تا ۶۵۵۳۵ باشد." }
        val params = queryParameters(uri.rawQuery)
        val fragment = uri.rawFragment?.let(::decodeComponent).orEmpty()
        val rawUserInfo = uri.rawUserInfo.orEmpty()
        val user = if (scheme == "trojan") {
            decodeComponent(rawUserInfo)
        } else {
            rawUserInfo.substringBefore(':').let(::decodeComponent)
        }
        val profileName = fragment.ifBlank { host }
        val outbound = JSONObject()
            .put("type", if (scheme == "shadowsocks") "shadowsocks" else scheme)
            .put("tag", "proxy")
            .put("server", host)
            .put("server_port", port)

        when (scheme) {
            "vless" -> {
                require(isUuid(user)) { "شناسه VLESS معتبر نیست." }
                outbound.put("uuid", user)
                outbound.put("packet_encoding", "xudp")
                params["flow"]?.takeIf(String::isNotBlank)?.let { outbound.put("flow", it) }
                val encryption = params["encryption"] ?: "none"
                require(encryption == "none") { "رمزگذاری VLESS پشتیبانی‌نشده است." }
            }
            "trojan" -> {
                require(user.isNotBlank()) { "گذرواژه Trojan وارد نشده است." }
                require(params["security"] != "none") { "پروتکل Trojan به TLS نیاز دارد." }
                outbound.put("password", user)
            }
        }

        addTransport(outbound, params)
        addTls(outbound, params, host, scheme == "trojan")
        return profile(profileName, scheme.uppercase(Locale.ROOT), host, port, outbound, "link")
    }

    private fun parseVmess(value: String): ServerProfile {
        val encoded = value.substringAfter("://").substringBefore('#')
        val json = JSONObject(decodeBase64(encoded))
        val host = json.optString("add").trim()
        val port = json.optString("port").toIntOrNull()
        val uuid = json.optString("id")
        require(host.isNotBlank() && port != null && port in 1..65535) { "نشانی یا درگاه VMess معتبر نیست." }
        require(isUuid(uuid)) { "شناسه VMess معتبر نیست." }
        val outbound = JSONObject()
            .put("type", "vmess")
            .put("tag", "proxy")
            .put("server", host)
            .put("server_port", port)
            .put("uuid", uuid)
            .put("security", json.optString("scy").ifBlank { "auto" })
            .put("alter_id", json.optInt("aid", 0))
        require(outbound.getString("security") in vmessSecurities) { "روش رمزگذاری VMess پشتیبانی نمی‌شود." }
        val params = mutableMapOf(
            "type" to json.optString("net", "tcp"),
            "host" to json.optString("host"),
            "path" to json.optString("path"),
            "serviceName" to json.optString("path"),
            "security" to json.optString("tls"),
            "sni" to json.optString("sni")
        )
        addTransport(outbound, params)
        addTls(outbound, params, host, defaultEnabled = params["security"] == "tls")
        val name = json.optString("ps").ifBlank { host }
        return profile(name, "VMESS", host, port, outbound, "link")
    }

    private fun parseShadowsocks(value: String): ServerProfile {
        val uri = URI(value)
        val rawAuthority = uri.rawAuthority?.substringBefore('#')
            ?: throw IllegalArgumentException("لینک Shadowsocks معتبر نیست.")
        val userInfo = uri.rawUserInfo
        val host = uri.host
        val port = uri.port
        val methodAndPassword: String
        val serverHost: String
        val serverPort: Int
        if (userInfo != null && host != null) {
            methodAndPassword = if (userInfo.contains(':')) {
                userInfo.split(':', limit = 2).joinToString(":") { decodeComponent(it) }
            } else {
                decodeBase64(userInfo)
            }
            serverHost = host.removePrefix("[").removeSuffix("]")
            serverPort = port
        } else {
            val decoded = decodeBase64(rawAuthority.substringBefore('?'))
            val at = decoded.lastIndexOf('@')
            require(at > 0) { "فرمت رمزگذاری‌شده Shadowsocks معتبر نیست." }
            methodAndPassword = decoded.substring(0, at)
            val address = URI("ss://${decoded.substring(at + 1)}")
            serverHost = requireNotNull(address.host) { "نشانی Shadowsocks معتبر نیست." }.removePrefix("[").removeSuffix("]")
            serverPort = address.port
        }
        require(serverPort in 1..65535) { "درگاه سرور باید بین ۱ تا ۶۵۵۳۵ باشد." }
        val separator = methodAndPassword.indexOf(':')
        require(separator > 0 && separator < methodAndPassword.lastIndex) { "روش رمزگذاری یا گذرواژه وارد نشده است." }
        val method = methodAndPassword.substring(0, separator)
        val password = methodAndPassword.substring(separator + 1)
        require(method in shadowsocksMethods) { "روش رمزگذاری Shadowsocks پشتیبانی نمی‌شود." }
        require(password.isNotBlank()) { "گذرواژه Shadowsocks وارد نشده است." }
        val params = queryParameters(uri.rawQuery)
        require(params["plugin"].isNullOrBlank()) { "پلاگین‌های Shadowsocks در این نسخه پشتیبانی نمی‌شوند." }
        val name = uri.rawFragment?.let(::decodeComponent).orEmpty().ifBlank { serverHost }
        val outbound = JSONObject()
            .put("type", "shadowsocks")
            .put("tag", "proxy")
            .put("server", serverHost)
            .put("server_port", serverPort)
            .put("method", method)
            .put("password", password)
        return profile(name, "SHADOWSOCKS", serverHost, serverPort, outbound, "link")
    }

    private fun parseJsonConfig(value: String): ServerProfile {
        val root = JSONObject(value)
        val outbounds = root.optJSONArray("outbounds")
            ?: throw IllegalArgumentException("در کانفیگ JSON بخش outbounds پیدا نشد.")
        require(outbounds.length() > 0) { "فهرست outbounds خالی است." }
        val route = root.optJSONObject("route")
            ?: throw IllegalArgumentException("بخش route در کانفیگ JSON پیدا نشد.")
        val proxyTag = route.optString("final")
        require(proxyTag.isNotBlank()) { "مسیر نهایی کانفیگ JSON مشخص نیست." }
        val supportedOutbound = (0 until outbounds.length()).mapNotNull { index ->
            outbounds.optJSONObject(index)?.takeIf {
                it.optString("tag") == proxyTag &&
                    it.optString("type") in setOf("vless", "vmess", "trojan", "shadowsocks")
            }
        }.firstOrNull()
        requireNotNull(supportedOutbound) { "مسیر نهایی JSON باید به outbound پروتکل پشتیبانی‌شده برسد." }
        require(supportedOutbound.optJSONObject("tls")?.optBoolean("insecure") != true) {
            "اعتبارسنجی گواهی TLS برای outbound اصلی نباید غیرفعال باشد."
        }
        val inbounds = root.optJSONArray("inbounds")
        require(inbounds != null && (0 until inbounds.length()).any { index ->
            val inbound = inbounds.optJSONObject(index) ?: return@any false
            inbound.optString("type") == "tun" &&
                inbound.optBoolean("auto_route") &&
                inbound.optBoolean("strict_route") &&
                inbound.optString("dns_mode") == "hijack"
        }) { "کانفیگ JSON باید TUN با مسیریابی و رهگیری DNS فعال داشته باشد." }
        val dnsServers = root.optJSONObject("dns")?.optJSONArray("servers")
        require(dnsServers != null && dnsServers.length() > 0) { "کانفیگ JSON باید DNS رمزگذاری‌شده داشته باشد." }
        require((0 until dnsServers.length()).all { index ->
            val server = dnsServers.optJSONObject(index) ?: return@all false
            server.optString("type") in setOf("tls", "https", "quic", "h3") &&
                server.optJSONObject("tls")?.optBoolean("insecure") != true
        }) { "DNS بدون رمزگذاری در کانفیگ JSON پذیرفته نمی‌شود." }
        val routeRules = route.optJSONArray("rules")
        require(routeRules != null && routeRules.length() > 0 && routeRules.optJSONObject(0)?.let { rule ->
            rule.optString("protocol") == "dns" && rule.optString("action") == "hijack-dns"
        } == true) { "اولین قانون route کانفیگ JSON باید درخواست‌های DNS را در TUN رهگیری کند." }
        root.put("log", JSONObject().put("disabled", true))
        return ServerProfile(
            id = UUID.randomUUID().toString(),
            name = "کانفیگ sing-box",
            protocol = supportedOutbound.getString("type").uppercase(Locale.ROOT),
            host = supportedOutbound.optString("server", "—").ifBlank { "—" },
            port = supportedOutbound.optInt("server_port", 0).takeIf { it in 1..65535 } ?: 0,
            config = root.toString(),
            source = "JSON"
        )
    }

    private fun profile(
        name: String,
        protocol: String,
        host: String,
        port: Int,
        proxy: JSONObject,
        source: String
    ): ServerProfile {
        val dnsServer = JSONObject()
            .put("type", "tls")
            .put("tag", "remote-dns")
            .put("server", "1.1.1.1")
            .put("server_port", 853)
            .put("detour", "direct")
        val config = JSONObject()
            .put("log", JSONObject().put("disabled", true))
            .put("dns", JSONObject()
                .put("servers", JSONArray().put(dnsServer))
                .put("rules", JSONArray().put(JSONObject().put("action", "route").put("protocol", "dns").put("server", "remote-dns")))
                .put("final", "remote-dns")
                .put("strategy", "prefer_ipv4"))
            .put("inbounds", JSONArray().put(
                JSONObject()
                    .put("type", "tun")
                    .put("tag", "tun-in")
                    .put("interface_name", "tun0")
                    .put("address", JSONArray().put("172.19.0.1/30").put("fdfe:dcba:9876::1/126"))
                    .put("dns_mode", "hijack")
                    .put("mtu", 1500)
                    .put("auto_route", true)
                    .put("strict_route", true)
                    .put("stack", "system")
            ))
            .put("outbounds", JSONArray()
                .put(proxy)
                .put(JSONObject().put("type", "direct").put("tag", "direct")))
            .put("route", JSONObject()
                .put("rules", JSONArray().put(JSONObject().put("protocol", "dns").put("action", "hijack-dns")))
                .put("auto_detect_interface", true)
                .put("default_domain_resolver", "remote-dns")
                .put("final", "proxy"))
        return ServerProfile(UUID.randomUUID().toString(), name, protocol, host, port, config.toString(), source)
    }

    private fun addTransport(outbound: JSONObject, params: Map<String, String>) {
        when (params["type"]?.ifBlank { "tcp" } ?: "tcp") {
            "tcp", "none" -> Unit
            "quic" -> outbound.put("transport", JSONObject().put("type", "quic"))
            "ws" -> {
                val headers = JSONObject()
                params["host"]?.takeIf(String::isNotBlank)?.let { headers.put("Host", it) }
                outbound.put("transport", JSONObject()
                    .put("type", "ws")
                    .put("path", params["path"].orEmpty().ifBlank { "/" })
                    .put("headers", headers))
            }
            "grpc" -> outbound.put("transport", JSONObject()
                .put("type", "grpc")
                .put("service_name", params["serviceName"] ?: params["service-name"].orEmpty()))
            "http", "httpupgrade" -> outbound.put("transport", JSONObject()
                .put("type", params.getValue("type"))
                .put("host", params["host"].orEmpty())
                .put("path", params["path"].orEmpty().ifBlank { "/" }))
            else -> throw IllegalArgumentException("این نوع مسیر شبکه هنوز پشتیبانی نمی‌شود.")
        }
    }

    private fun addTls(outbound: JSONObject, params: Map<String, String>, host: String, defaultEnabled: Boolean) {
        val security = params["security"].orEmpty()
        if (security.isNotBlank() && security !in setOf("none", "tls", "reality")) {
            throw IllegalArgumentException("نوع امنیتی TLS پشتیبانی نمی‌شود.")
        }
        val enabled = security == "tls" || security == "reality" || (security.isBlank() && defaultEnabled)
        if (!enabled) return
        val tls = JSONObject()
            .put("enabled", true)
            .put("server_name", params["sni"].orEmpty().ifBlank { host })
        params["alpn"]?.takeIf(String::isNotBlank)?.split(',')?.let { tls.put("alpn", JSONArray(it)) }
        if (security == "reality") {
            val publicKey = params["pbk"] ?: params["public-key"]
            require(!publicKey.isNullOrBlank()) { "کلید عمومی Reality وارد نشده است." }
            val publicKeyBytes = runCatching { Base64.getDecoder().decode(
                publicKey.replace('-', '+').replace('_', '/') +
                    "=".repeat((4 - publicKey.length % 4) % 4)
            ) }.getOrNull()
            require(publicKeyBytes?.size == 32) { "کلید عمومی Reality باید Base64 معتبر ۳۲ بایتی باشد." }
            val shortId = params["sid"].orEmpty()
            require(shortId.length <= 16 && shortId.length % 2 == 0 && shortId.all { it in "0123456789abcdefABCDEF" }) {
                "شناسهٔ کوتاه Reality باید حداکثر ۱۶ رقم هگزادسیمال باشد."
            }
            tls.put("reality", JSONObject()
                .put("enabled", true)
                .put("public_key", publicKey)
                .put("short_id", shortId))
            params["fp"]?.takeIf(String::isNotBlank)?.let { fingerprint ->
                require(fingerprint in utlsFingerprints) { "اثر انگشت uTLS پشتیبانی نمی‌شود." }
                tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", fingerprint))
            }
        }
        outbound.put("tls", tls)
    }

    private fun decodeSubscription(value: String): List<String> {
        if (!value.startsWith("http://") && !value.startsWith("https://")) {
            return value.lines()
        }
        val uri = URI(value)
        require(uri.scheme.equals("https", true)) { "نشانی اشتراک باید با HTTPS آغاز شود." }
        val connection = java.net.URL(value).openConnection() as java.net.HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Accept", "text/plain, application/json")
        try {
            connection.connect()
            require(connection.url.protocol == "https") { "تغییرمسیر ناامن اشتراک رد شد." }
            require(connection.responseCode in 200..299) { "دریافت اشتراک ناموفق بود." }
            val bytes = connection.inputStream.use { stream ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_SUBSCRIPTION_BYTES) { "حجم اشتراک بیش از حد مجاز است." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val content = String(bytes, StandardCharsets.UTF_8).trim()
            if (content.contains("://")) return content.lines()
            return decodeBase64(content).lines()
        } finally {
            connection.disconnect()
        }
    }

    private fun queryParameters(query: String?): Map<String, String> =
        query.orEmpty().split('&')
            .filter(String::isNotBlank)
            .associate { entry ->
                val pair = entry.split('=', limit = 2)
                decodeComponent(pair[0]) to decodeComponent(pair.getOrElse(1) { "" })
            }

    private fun decodeBase64(value: String): String {
        val normalized = value.filterNot(Char::isWhitespace).replace('-', '+').replace('_', '/')
        val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
        return try {
            String(Base64.getDecoder().decode(padded), StandardCharsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("متن رمزگذاری‌شدهٔ Base64 معتبر نیست.")
        }
    }

    private fun decodeComponent(value: String): String = try {
        URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name())
    } catch (_: IllegalArgumentException) {
        throw IllegalArgumentException("لینک دارای نویسهٔ رمزگذاری‌شدهٔ نامعتبر است.")
    }

    private fun isUuid(value: String) =
        runCatching { UUID.fromString(value).toString().equals(value, ignoreCase = true) }.getOrDefault(false)

    private val vmessSecurities = setOf("auto", "none", "zero", "aes-128-cfb", "aes-128-gcm", "chacha20-poly1305")
    private val utlsFingerprints = setOf(
        "chrome", "chrome_psk", "chrome_psk_shuffle", "chrome_padding_psk_shuffle", "chrome_pq",
        "chrome_pq_psk", "firefox", "edge", "safari", "360", "qq", "ios", "android", "random", "randomized"
    )
    private const val MAX_SUBSCRIPTION_BYTES = 1_048_576
}
