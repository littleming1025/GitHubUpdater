package com.github.updater.data

import android.content.Context
import com.github.updater.model.TrackedApp
import org.json.JSONArray
import org.json.JSONObject

/** 用 SharedPreferences + JSON 持久化被跟踪的应用列表。 */
object Store {
    private const val PREF = "github_updater"
    private const val KEY_APPS = "tracked_apps"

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
}
