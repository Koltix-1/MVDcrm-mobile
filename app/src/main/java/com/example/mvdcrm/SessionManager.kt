package com.example.mvdcrm

import android.content.Context

class SessionManager(context: Context) {

    private val prefs = context.getSharedPreferences("mvdcrm_session_prefs", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_MODE = "session_mode" // "guest" | "auth" | null
        private const val KEY_TOKEN = "auth_token"
        private const val KEY_USERNAME = "username"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_ROLE = "role"
        private const val KEY_POSITION = "position_title"

        const val MODE_GUEST = "guest"
        const val MODE_AUTH = "auth"
    }

    fun getMode(): String? = prefs.getString(KEY_MODE, null)

    fun setGuestMode() {
        prefs.edit()
            .putString(KEY_MODE, MODE_GUEST)
            .remove(KEY_TOKEN)
            .apply()
    }

    fun saveAuthSession(
        token: String,
        username: String,
        displayName: String,
        role: String,
        positionTitle: String,
    ) {
        prefs.edit()
            .putString(KEY_MODE, MODE_AUTH)
            .putString(KEY_TOKEN, token)
            .putString(KEY_USERNAME, username)
            .putString(KEY_DISPLAY_NAME, displayName)
            .putString(KEY_ROLE, role)
            .putString(KEY_POSITION, positionTitle)
            .apply()
    }

    fun getToken(): String? = prefs.getString(KEY_TOKEN, null)

    fun getDisplayName(): String? = prefs.getString(KEY_DISPLAY_NAME, null)

    fun getRole(): String? = prefs.getString(KEY_ROLE, null)

    fun clearSession() {
        prefs.edit().clear().apply()
    }
}