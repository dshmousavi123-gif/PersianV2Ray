package ir.persianv2ray.app.vpn

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class VpnProfileStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun load(): List<ServerProfile> {
        val saved = preferences.getString(PROFILES_KEY, null) ?: return emptyList()
        val profiles = JSONArray(saved)
        return (0 until profiles.length()).map { index ->
            val profile = profiles.getJSONObject(index)
            ServerProfile(
                id = profile.getString("id"),
                name = profile.getString("name"),
                protocol = profile.getString("protocol"),
                host = profile.getString("host"),
                port = profile.getInt("port"),
                config = profile.getString("config"),
                source = profile.getString("source")
            )
        }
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
            )
        }
        check(preferences.edit().putString(PROFILES_KEY, values.toString()).commit()) {
            "ذخیره‌سازی فهرست سرورها انجام نشد."
        }
    }

    private companion object {
        const val PREFERENCES = "private_vpn_profiles"
        const val PROFILES_KEY = "profiles"
        const val SELECTED_PROFILE_KEY = "selected_profile"
        const val THEME_INDEX_KEY = "theme_index"
    }
}
