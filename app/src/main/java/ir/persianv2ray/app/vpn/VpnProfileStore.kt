package ir.persianv2ray.app.vpn

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class VpnProfileStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val cipher = ProfileCipher(AndroidKeystoreProfileKeyProvider())

    fun load(): List<ServerProfile> {
        val saved = preferences.getString(PROFILES_KEY, null) ?: return emptyList()
        val isEncrypted = saved.startsWith(ProfileCipher.PREFIX)
        val profilesJson = if (isEncrypted) cipher.decrypt(saved) else saved
        val profiles = JSONArray(profilesJson)
        val loaded = (0 until profiles.length()).map { index ->
            val profile = profiles.getJSONObject(index)
            ServerProfile(
                id = profile.getString("id"),
                name = profile.getString("name"),
                protocol = profile.getString("protocol"),
                host = profile.getString("host"),
                port = profile.getInt("port"),
                config = profile.getString("config"),
                source = profile.getString("source"),
                favorite = profile.optBoolean("favorite", false),
                group = profile.optString("group", "")
            )
        }
        if (!isEncrypted) writeEncrypted(profilesJson)
        return loaded
    }

    fun add(profiles: List<ServerProfile>): Int {
        val current = load().toMutableList()
        val knownConfigurations = current.mapTo(mutableSetOf()) { it.config }
        val unique = profiles.filter { knownConfigurations.add(it.config) }
        if (unique.isNotEmpty()) {
            save(current + unique)
        }
        return unique.size
    }

    fun remove(id: String) {
        save(load().filterNot { it.id == id })
        if (selectedId() == id) setSelectedId(null)
    }

    fun update(profile: ServerProfile) {
        val normalized = profile.copy(name = profile.name.trim(), group = profile.group.trim())
        require(normalized.name.isNotEmpty()) { "نام سرور نمی‌تواند خالی باشد." }
        require(normalized.name.length <= MAX_NAME_LENGTH) { "نام سرور بیش از حد طولانی است." }
        require(normalized.group.length <= MAX_GROUP_LENGTH) { "نام گروه بیش از حد طولانی است." }
        val profiles = load().toMutableList()
        val index = profiles.indexOfFirst { it.id == normalized.id }
        require(index >= 0) { "سرور موردنظر پیدا نشد." }
        require(profiles.none { it.id != normalized.id && it.config == normalized.config }) {
            "این کانفیگ قبلاً برای سرور دیگری ذخیره شده است."
        }
        profiles[index] = normalized
        save(profiles)
    }

    fun selectedId(): String? = preferences.getString(SELECTED_PROFILE_KEY, null)

    fun setSelectedId(id: String?) {
        check(preferences.edit().putString(SELECTED_PROFILE_KEY, id).commit()) {
            "ذخیرهٔ سرور انتخاب‌شده انجام نشد."
        }
    }

    fun themeIndex(): Int = preferences.getInt(THEME_INDEX_KEY, 1).coerceIn(0, 4)

    fun setThemeIndex(index: Int) {
        require(index in 0..4)
        check(preferences.edit().putInt(THEME_INDEX_KEY, index).commit()) {
            "ذخیرهٔ تم برنامه انجام نشد."
        }
    }

    private fun save(profiles: List<ServerProfile>) {
        val values = JSONArray()
        profiles.forEach { profile ->
            values.put(
                JSONObject()
                    .put("id", profile.id)
                    .put("name", profile.name)
                    .put("protocol", profile.protocol)
                    .put("host", profile.host)
                    .put("port", profile.port)
                    .put("config", profile.config)
                    .put("source", profile.source)
                    .put("favorite", profile.favorite)
                    .put("group", profile.group)
            )
        }
        writeEncrypted(values.toString())
    }

    private fun writeEncrypted(plaintext: String) {
        val encrypted = cipher.encrypt(plaintext)
        check(preferences.edit().putString(PROFILES_KEY, encrypted).commit()) {
            "ذخیره‌سازی رمزگذاری‌شدهٔ سرورها انجام نشد."
        }
    }

    private companion object {
        const val PREFERENCES = "private_vpn_profiles"
        const val PROFILES_KEY = "profiles"
        const val SELECTED_PROFILE_KEY = "selected_profile"
        const val THEME_INDEX_KEY = "theme_index"
        const val MAX_NAME_LENGTH = 80
        const val MAX_GROUP_LENGTH = 48
    }
}

internal object ServerProfileQuery {
    fun filter(
        profiles: List<ServerProfile>,
        query: String,
        favoritesOnly: Boolean,
        group: String?
    ): List<ServerProfile> {
        val normalizedQuery = query.trim()
        return profiles.asSequence()
            .filter { !favoritesOnly || it.favorite }
            .filter { group.isNullOrBlank() || it.group == group }
            .filter { profile ->
                normalizedQuery.isEmpty() ||
                    profile.name.contains(normalizedQuery, ignoreCase = true) ||
                    profile.host.contains(normalizedQuery, ignoreCase = true) ||
                    profile.protocol.contains(normalizedQuery, ignoreCase = true) ||
                    profile.group.contains(normalizedQuery, ignoreCase = true)
            }
            .sortedWith(compareByDescending<ServerProfile> { it.favorite }.thenBy { it.name.lowercase(Locale.ROOT) })
            .toList()
    }
}
