package com.github.updater.data

import android.content.Context
import com.github.updater.model.FavoriteProject
import com.github.updater.model.TrackedApp
import org.json.JSONArray
import org.json.JSONObject

/** 用 SharedPreferences + JSON 持久化被跟踪的应用列表与收藏项目。 */
object Store {
    private const val PREF = "github_updater"
    private const val KEY_APPS = "tracked_apps"
    private const val KEY_FAVORITES = "favorite_projects"
    private const val KEY_TOKEN = "github_token"
    private const val KEY_CLIENT_ID = "github_client_id"

    // ---------- GitHub Token ----------

    fun loadToken(context: Context): String {
        return context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY_TOKEN, "") ?: ""
    }

    fun saveToken(context: Context, token: String) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY_TOKEN, token.trim()).apply()
    }

    // ---------- GitHub OAuth Client ID ----------

    fun loadClientId(context: Context): String {
        return context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY_CLIENT_ID, "") ?: ""
    }

    fun saveClientId(context: Context, clientId: String) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY_CLIENT_ID, clientId.trim()).apply()
    }

    fun load(context: Context): MutableList<TrackedApp> {
        val sp = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_APPS, "[]") ?: "[]"
        val list = mutableListOf<TrackedApp>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    TrackedApp(
                        packageName = o.optString("packageName"),
                        appName = o.optString("appName"),
                        currentVersion = o.optString("currentVersion"),
                        currentVersionCode = o.optLong("currentVersionCode"),
                        repo = o.optString("repo"),
                        assetPattern = o.optString("assetPattern"),
                        enabled = o.optBoolean("enabled", true),
                        ignored = o.optBoolean("ignored", false)
                    )
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun save(context: Context, apps: List<TrackedApp>) {
        val arr = JSONArray()
        apps.forEach { app ->
            val o = JSONObject()
            o.put("packageName", app.packageName)
            o.put("appName", app.appName)
            o.put("currentVersion", app.currentVersion)
            o.put("currentVersionCode", app.currentVersionCode)
            o.put("repo", app.repo)
            o.put("assetPattern", app.assetPattern)
            o.put("enabled", app.enabled)
            o.put("ignored", app.ignored)
            arr.put(o)
        }
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY_APPS, arr.toString()).apply()
    }

    // ---------- 收藏项目 ----------

    fun loadFavorites(context: Context): MutableList<FavoriteProject> {
        val sp = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_FAVORITES, "[]") ?: "[]"
        val list = mutableListOf<FavoriteProject>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    FavoriteProject(
                        owner = o.optString("owner"),
                        repo = o.optString("repo"),
                        name = o.optString("name"),
                        description = o.optString("description"),
                        stars = o.optInt("stars"),
                        language = o.optString("language"),
                        installed = o.optBoolean("installed", false),
                        packageName = o.optString("packageName"),
                        currentVersion = o.optString("currentVersion"),
                        assetPattern = o.optString("assetPattern"),
                        ignored = o.optBoolean("ignored", false),
                        addedAt = o.optLong("addedAt")
                    )
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun saveFavorites(context: Context, favorites: List<FavoriteProject>) {
        val arr = JSONArray()
        favorites.forEach { f ->
            val o = JSONObject()
            o.put("owner", f.owner)
            o.put("repo", f.repo)
            o.put("name", f.name)
            o.put("description", f.description)
            o.put("stars", f.stars)
            o.put("language", f.language)
            o.put("installed", f.installed)
            o.put("packageName", f.packageName)
            o.put("currentVersion", f.currentVersion)
            o.put("assetPattern", f.assetPattern)
            o.put("ignored", f.ignored)
            o.put("addedAt", f.addedAt)
            arr.put(o)
        }
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY_FAVORITES, arr.toString()).apply()
    }
}
