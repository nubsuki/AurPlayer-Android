// Remembers whether the app opens YouTube Music or the Library.
package dev.nubsuki.aurplayer

import android.content.Context

private fun preferences(context: Context) = context.getSharedPreferences("mode", Context.MODE_PRIVATE)

fun isOffline(context: Context) = preferences(context).getBoolean("offline", false)

fun setOffline(context: Context, offline: Boolean) =
    preferences(context).edit().putBoolean("offline", offline).apply()
