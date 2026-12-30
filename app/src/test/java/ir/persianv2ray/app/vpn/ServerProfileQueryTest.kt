package ir.persianv2ray.app.vpn

import org.junit.Assert.assertEquals
import org.junit.Test

class ServerProfileQueryTest {
    @Test
    fun searchMatchesNameHostProtocolAndGroupAndSortsFavoritesFirst() {
        val profiles = listOf(
            profile("z", "عادی", "vmess", "vmess.example", favorite = false, group = "خانه"),
            profile("a", "موردعلاقه", "vless", "vless.example", favorite = true, group = "کار")
        )

        val favoriteResults = ServerProfileQuery.filter(profiles, "example", favoritesOnly = true, group = null)
        val protocolResults = ServerProfileQuery.filter(profiles, "VMESS", favoritesOnly = false, group = null)
        val groupResults = ServerProfileQuery.filter(profiles, "کار", favoritesOnly = false, group = "کار")

        assertEquals(listOf("a"), favoriteResults.map { it.id })
        assertEquals(listOf("z"), protocolResults.map { it.id })
        assertEquals(listOf("a"), groupResults.map { it.id })
        assertEquals(listOf("a", "z"), ServerProfileQuery.filter(profiles, "", false, null).map { it.id })
    }

    private fun profile(
        id: String,
        name: String,
        protocol: String,
        host: String,
        favorite: Boolean,
        group: String
    ) = ServerProfile(id, name, protocol, host, 443, "{}", "test", favorite, group)
}
