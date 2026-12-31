package ir.persianv2ray.app.vpn

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ConfigParserTest {
    @Test
    fun vlessRealityWebSocketGeneratesDnsSafeTunConfiguration() {
        val profile = ConfigParser.parseLink(
            "vless://123e4567-e89b-12d3-a456-426614174000@example.com:443" +
                "?type=ws&security=reality&sni=front.example&pbk=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA&sid=abcd&path=%2Fedge&host=cdn.example&fp=chrome#نمونه"
        )
        val config = JSONObject(profile.config)
        val outbound = config.getJSONArray("outbounds").getJSONObject(0)

        assertEquals("VLESS", profile.protocol)
        assertEquals("نمونه", profile.name)
        assertEquals("vless", outbound.getString("type"))
        assertEquals("123e4567-e89b-12d3-a456-426614174000", outbound.getString("uuid"))
        assertEquals("ws", outbound.getJSONObject("transport").getString("type"))
        assertEquals("/edge", outbound.getJSONObject("transport").getString("path"))
        assertEquals("front.example", outbound.getJSONObject("tls").getString("server_name"))
        assertTrue(outbound.getJSONObject("tls").getJSONObject("reality").getBoolean("enabled"))
        assertTrue(config.getJSONArray("inbounds").length() > 0)
    }

    @Test
    fun vmessBase64LinkIsConverted() {
        val payload = JSONObject()
            .put("add", "vmess.example")
            .put("port", "8443")
            .put("id", "123e4567-e89b-12d3-a456-426614174000")
            .put("aid", "0")
            .put("net", "ws")
            .put("path", "/vmess")
            .put("host", "cdn.example")
            .put("tls", "tls")
            .put("ps", "آزمایش")
            .toString()
        val link = "vmess://${Base64.getEncoder().encodeToString(payload.toByteArray())}"
        val profile = ConfigParser.parseLink(link)
        val config = JSONObject(profile.config)

        assertEquals("VMESS", profile.protocol)
        assertEquals("vmess.example", profile.host)
        assertEquals("vmess", config.getJSONArray("outbounds").getJSONObject(0).getString("type"))
    }

    @Test
    fun trojanAndShadowsocksLinksAreAccepted() {
        val trojan = ConfigParser.parseLink("trojan://secret%3Aword@example.org:443?sni=example.org#تروا")
        val shadowsocks = ConfigParser.parseLink("ss://aes-256-gcm:secret@example.net:8388#سایه")

        assertEquals("trojan", JSONObject(trojan.config).getJSONArray("outbounds").getJSONObject(0).getString("type"))
        assertEquals("secret:word", JSONObject(trojan.config).getJSONArray("outbounds").getJSONObject(0).getString("password"))
        assertEquals(
            "aes-256-gcm",
            JSONObject(shadowsocks.config).getJSONArray("outbounds").getJSONObject(0).getString("method")
        )
    }

    @Test
    fun importAcceptsSubscriptionTextAndRemovesDuplicateEntries() {
        val link = "vless://123e4567-e89b-12d3-a456-426614174000@example.com:443#سرور"
        val profiles = ConfigParser.parseImport("$link\n$link")

        assertEquals(1, profiles.size)
    }

    @Test
    fun malformedAndUnsupportedLinksAreRejected() {
        assertFalse(runCatching { ConfigParser.parseLink("") }.isSuccess)
        assertFalse(runCatching { ConfigParser.parseLink("http://example.org") }.isSuccess)
        assertFalse(runCatching { ConfigParser.parseLink("vless://not-a-uuid@example.org:443") }.isSuccess)
        assertFalse(runCatching { ConfigParser.parseLink("trojan://password@example.org:99999") }.isSuccess)
        assertFalse(runCatching { ConfigParser.parseLink("ss://aes-256-not-real:secret@example.org:443") }.isSuccess)
    }

    @Test
    fun manualProfilesAndSingBoxJsonRequireATunInbound() {
        val manual = ConfigParser.parseManual(
            protocol = "vless",
            host = "manual.example",
            port = "443",
            credential = "123e4567-e89b-12d3-a456-426614174000",
            name = "دستی",
            tlsEnabled = true
        )
        assertEquals("manual.example", manual.host)

        assertFalse(
            runCatching {
                ConfigParser.parseImport(
                    """{"outbounds":[{"type":"vless","tag":"proxy","server":"example.org","server_port":443,"uuid":"123e4567-e89b-12d3-a456-426614174000"}]}"""
                )
            }.isSuccess
        )

        val safeJson = JSONObject()
            .put(
                "dns",
                JSONObject().put(
                    "servers",
                    org.json.JSONArray().put(JSONObject().put("type", "tls").put("tag", "dns").put("server", "1.1.1.1"))
                )
            )
            .put(
                "inbounds",
                org.json.JSONArray().put(
                    JSONObject()
                        .put("type", "tun")
                        .put("auto_route", true)
                        .put("strict_route", true)
                        .put("dns_mode", "hijack")
                )
            )
            .put(
                "outbounds",
                org.json.JSONArray()
                    .put(
                        JSONObject()
                            .put("type", "vless")
                            .put("tag", "proxy")
                            .put("server", "example.org")
                            .put("server_port", 443)
                            .put("uuid", "123e4567-e89b-12d3-a456-426614174000")
                    )
                    .put(JSONObject().put("type", "direct").put("tag", "direct"))
            )
            .put(
                "route",
                JSONObject()
                    .put("final", "proxy")
                    .put(
                        "rules",
                        org.json.JSONArray().put(
                            JSONObject().put("protocol", "dns").put("action", "hijack-dns")
                        )
                    )
            )
        val imported = ConfigParser.parseImport(safeJson.toString()).single()
        assertTrue(JSONObject(imported.config).getJSONObject("log").getBoolean("disabled"))
        assertEquals("example.org", imported.host)
        assertEquals(443, imported.port)
    }
}
