package com.example.mvdcrm

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import com.example.mvdcrm.databinding.ActivityLoginBinding
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class LoginActivity : AppCompatActivity() {

    private var _binding: ActivityLoginBinding? = null
    private val binding
        get() = _binding ?: throw IllegalStateException("Binding for ActivityLoginBinding must not be null")

    private lateinit var sessionManager: SessionManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingNavigateRunnable: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        sessionManager = SessionManager(this)

        val switchAccount = intent.getBooleanExtra("switch_account", false)
        val openFromGuestButton = intent.getBooleanExtra("from_guest", false)

        if (!switchAccount && sessionManager.getMode() == SessionManager.MODE_AUTH && !sessionManager.getToken().isNullOrBlank()) {
            openDashboard()
            return
        }

        if (!switchAccount && !openFromGuestButton && sessionManager.getMode() == SessionManager.MODE_GUEST) {
            openGuestMain()
            return
        }

        _binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.updatePadding(
                left = maxOf(systemBars.left, cutout.left, ime.left),
                top = maxOf(systemBars.top, cutout.top),
                right = maxOf(systemBars.right, cutout.right, ime.right),
                bottom = maxOf(systemBars.bottom, cutout.bottom, ime.bottom),
            )
            insets
        }

        setupListeners()
        attachScrollOnFocus(binding.loginScroll, binding.etUsername, binding.etAccessKey)
    }

    override fun onDestroy() {
        pendingNavigateRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingNavigateRunnable = null
        super.onDestroy()
        _binding = null
    }

    private fun attachScrollOnFocus(scrollView: ScrollView, vararg fields: View) {
        fields.forEach { field ->
            field.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.postDelayed({
                        scrollView.smoothScrollTo(0, maxOf(0, v.top - dp(24)))
                    }, 180)
                }
            }
        }
    }

    private fun setupListeners() {
        with(binding) {
            tvForgotKey.setOnClickListener {
                tvForgotKeyHint.isVisible = !tvForgotKeyHint.isVisible
            }

            btnSkipLogin.setOnClickListener {
                pendingNavigateRunnable?.let { mainHandler.removeCallbacks(it) }
                sessionManager.setGuestMode()
                openGuestMain()
            }

            btnAuthorize.setOnClickListener {
                val username = etUsername.text?.toString()?.trim().orEmpty()
                val key = etAccessKey.text?.toString()?.trim().orEmpty()

                if (username.isEmpty() || key.isEmpty()) {
                    showError(getString(R.string.msg_fill_login_fields))
                    return@setOnClickListener
                }

                performLogin(username, key)
            }
        }
    }

    private fun performLogin(username: String, key: String) {
        setFormEnabled(false)
        showLoading(getString(R.string.msg_login_loading))

        thread {
            val result = httpPostJson(ApiConfig.LOGIN_ENDPOINT, username, key)
            runOnUiThread {
                if (_binding == null) return@runOnUiThread

                if (result.httpCode in 200..299 && result.body != null) {
                    try {
                        val json = JSONObject(result.body)
                        val token = json.optString("token", "")
                            .ifBlank { json.optString("access_token", "") }
                            .ifBlank { "session_$username" }

                        val userObj = json.optJSONObject("user") ?: json
                        val displayName = userObj.optString("display_name", "")
                            .ifBlank { json.optString("display_name", username) }
                        val role = userObj.optString("role", "")
                        val positionTitle = userObj.optString("position_title", "")

                        sessionManager.saveAuthSession(
                            token = token,
                            username = username,
                            displayName = displayName,
                            role = role,
                            positionTitle = positionTitle,
                        )

                        showLoading(getString(R.string.msg_login_redirecting))
                        Toast.makeText(
                            this,
                            getString(R.string.msg_login_success, displayName),
                            Toast.LENGTH_SHORT,
                        ).show()

                        val navRunnable = Runnable {
                            if (_binding != null) {
                                openDashboard()
                            }
                        }
                        pendingNavigateRunnable = navRunnable
                        mainHandler.postDelayed(navRunnable, 350)
                    } catch (_: Exception) {
                        setFormEnabled(true)
                        showError(getString(R.string.msg_network_error))
                    }
                } else if (result.httpCode == 401 || result.httpCode == 400 || result.httpCode == 403 || result.httpCode == 404) {
                    setFormEnabled(true)
                    showError(getString(R.string.msg_login_invalid))
                } else {
                    setFormEnabled(true)
                    showError(getString(R.string.msg_network_error))
                }
            }
        }
    }

    private fun openGuestMain() {
        val intent = Intent(this, MainActivity::class.java)
        startActivity(intent)
        finish()
    }

    private fun openDashboard() {
        val intent = Intent(this, DashboardActivity::class.java)
        startActivity(intent)
        finish()
    }

    private fun setFormEnabled(enabled: Boolean) {
        with(binding) {
            etUsername.isEnabled = enabled
            etAccessKey.isEnabled = enabled
            btnAuthorize.isEnabled = enabled
            btnSkipLogin.isEnabled = enabled
            tvForgotKey.isEnabled = enabled
        }
    }

    private fun showLoading(message: String) {
        with(binding) {
            tvLoginError.isVisible = false
            layoutLoginProgress.isVisible = true
            pbLoginLoading.isVisible = true
            tvLoginLoadingText.text = message
        }
    }

    private fun showError(message: String) {
        with(binding) {
            layoutLoginProgress.isVisible = false
            tvLoginError.text = message
            tvLoginError.isVisible = true
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private data class HttpResult(val httpCode: Int, val body: String?)

    private fun httpPostJson(urlString: String, username: String, key: String): HttpResult {
        var connection: HttpURLConnection? = null
        return try {
            val payload = JSONObject().apply {
                put("username", username)
                put("key", key)
            }.toString()

            val url = URL(urlString)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5000
                readTimeout = 5000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
            }

            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload)
                writer.flush()
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }
            HttpResult(code, text)
        } catch (_: Exception) {
            HttpResult(-1, null)
        } finally {
            connection?.disconnect()
        }
    }
}