package com.example.mvdcrm

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import com.example.mvdcrm.databinding.ActivityMainBinding
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private enum class SearchMode { NICK, REPORT }

    private var _binding: ActivityMainBinding? = null
    private val binding
        get() = _binding ?: throw IllegalStateException("Binding for ActivityMainBinding must not be null")

    private var currentSearchMode: SearchMode = SearchMode.NICK

    private val bannerHandler = Handler(Looper.getMainLooper())
    private var loadingBannerRunnable: Runnable? = null

    // Инициализация гостевого экрана
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        _binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.mainRoot) { view, insets ->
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

        switchSearchMode(SearchMode.NICK)
        setupListeners()
        loadHomeData()
    }

    // Обновление данных при возврате на экран
    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            loadHomeData()
            if (binding.layoutSearchResults.isVisible && hasSearchInput()) {
                performSearch()
            }
        }
    }

    // Очистка таймера баннера и биндинга
    override fun onDestroy() {
        cancelLoadingBanner()
        super.onDestroy()
        _binding = null
    }

    // Автопрокрутка к активному полю ввода
    private fun attachScrollOnFocus(scrollView: ScrollView, vararg fields: View) {
        fields.forEach { field ->
            field.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.postDelayed({
                        scrollView.smoothScrollTo(0, v.bottom)
                    }, 180)
                }
            }
        }
    }

    // Переключение режима поиска
    private fun switchSearchMode(mode: SearchMode) {
        currentSearchMode = mode
        with(binding) {
            val isNick = mode == SearchMode.NICK
            layoutSearchNick.isVisible = isNick
            layoutSearchReport.isVisible = !isNick

            tvSearchDescription.text = getString(
                if (isNick) R.string.search_desc_nick else R.string.search_desc_report,
            )

            btnModeNick.setBackgroundResource(
                if (isNick) R.drawable.bg_card_rounded else android.R.color.transparent,
            )
            btnModeNick.setTextColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (isNick) R.color.text_primary else R.color.text_secondary,
                ),
            )

            btnModeReport.setBackgroundResource(
                if (!isNick) R.drawable.bg_card_rounded else android.R.color.transparent,
            )
            btnModeReport.setTextColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (!isNick) R.color.text_primary else R.color.text_secondary,
                ),
            )
        }
    }

    // Проверка заполненности полей поиска
    private fun hasSearchInput(): Boolean {
        return when (currentSearchMode) {
            SearchMode.NICK -> binding.etSearchNick.text?.toString()?.trim()?.isNotEmpty() == true
            SearchMode.REPORT -> {
                val dept = binding.etSearchDept.text?.toString()?.trim().orEmpty()
                val num = binding.etSearchReportNum.text?.toString()?.trim().orEmpty()
                dept.isNotEmpty() || num.isNotEmpty()
            }
        }
    }

    // Настройка обработчиков кнопок и свайпа
    private fun setupListeners() {
        with(binding) {
            swipeRefreshMain.setOnRefreshListener {
                loadHomeData()
                if (layoutSearchResults.isVisible && hasSearchInput()) {
                    performSearch()
                }
            }

            btnModeNick.setOnClickListener { switchSearchMode(SearchMode.NICK) }
            btnModeReport.setOnClickListener { switchSearchMode(SearchMode.REPORT) }

            btnSearch.setOnClickListener {
                if (hasSearchInput()) {
                    performSearch()
                }
            }

            btnClearSearch.setOnClickListener {
                etSearchNick.text?.clear()
                etSearchDept.text?.clear()
                etSearchReportNum.text?.clear()
                layoutSearchResults.isVisible = false
                btnClearSearch.isVisible = false
                containerSearchItems.removeAllViews()
            }

            btnLogin.setOnClickListener {
                val intent = Intent(this@MainActivity, LoginActivity::class.java).apply {
                    putExtra("from_guest", true)
                }
                startActivity(intent)
            }

            btnInfo.setOnClickListener {
                startActivity(Intent(this@MainActivity, AboutActivity::class.java))
            }

            attachScrollOnFocus(mainScroll, etSearchNick, etSearchDept, etSearchReportNum)
        }
    }

    // Загрузка статистики и списка проверяющих
    private fun loadHomeData() {
        scheduleLoadingBanner()

        thread {
            val responseText = httpGet(ApiConfig.HOME_ENDPOINT)
            runOnUiThread {
                if (_binding == null) return@runOnUiThread
                binding.swipeRefreshMain.isRefreshing = false

                if (responseText == null) {
                    cancelLoadingBanner()
                    showBanner(getString(R.string.msg_network_error))
                    return@runOnUiThread
                }

                try {
                    val json = JSONObject(responseText)
                    val stats = json.optJSONObject("stats")
                    val verifiedToday = stats?.optInt("verified_today", 0) ?: 0
                    val addedToday = stats?.optInt("added_today", 0) ?: 0

                    val currentVersion = json.optJSONObject("current_version")
                    val rawTag = currentVersion?.optString("version_tag", "").orEmpty().trim()
                    val versionLabel = if (rawTag.isNotEmpty()) {
                        if (rawTag.endsWith("-mobile", ignoreCase = true)) rawTag else "$rawTag-mobile"
                    } else {
                        ""
                    }

                    binding.tvVerifiedToday.text = verifiedToday.toString()
                    binding.tvAddedToday.text = addedToday.toString()
                    binding.tvVersionTag.text = versionLabel
                    binding.tvVersionTag.isVisible = versionLabel.isNotEmpty()

                    renderActiveLeaders(json.optJSONArray("active_leaders") ?: JSONArray())
                    cancelLoadingBanner()
                } catch (_: Exception) {
                    cancelLoadingBanner()
                    showBanner(getString(R.string.msg_network_error))
                }
            }
        }
    }

    // Отрисовка списка активных проверяющих
    private fun renderActiveLeaders(array: JSONArray) {
        binding.containerActiveLeaders.removeAllViews()

        if (array.length() == 0) {
            val emptyView = TextView(this).apply {
                text = getString(R.string.no_online_checkers)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                textSize = 14f
            }
            binding.containerActiveLeaders.addView(emptyView)
            return
        }

        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val name = item.optString("display_name", "-")
            val position = item.optString("position_title", "").trim()
            val statusColor = item.optString("status_color", "gray").lowercase()

            val isOnline = statusColor == "emerald" || statusColor == "yellow"
            val dotColorRes = when (statusColor) {
                "emerald" -> R.color.status_emerald
                "yellow" -> R.color.status_yellow
                else -> R.color.text_secondary
            }

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_card_rounded)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                alpha = if (isOnline) 1f else 0.55f
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = dp(6)
                }
            }

            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                    rightMargin = dp(10)
                }
                background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_card_rounded)?.mutate()?.apply {
                    setTint(ContextCompat.getColor(this@MainActivity, dotColorRes))
                }
            }

            val nameTv = TextView(this).apply {
                text = name
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (isOnline) R.color.text_primary else R.color.text_secondary,
                    ),
                )
                textSize = 13f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

            card.addView(dot)
            card.addView(nameTv)

            if (position.isNotEmpty()) {
                val roleTv = TextView(this).apply {
                    text = position.uppercase()
                    setTextColor(ContextCompat.getColor(this@MainActivity, dotColorRes))
                    textSize = 11f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }
                card.addView(roleTv)
            }

            binding.containerActiveLeaders.addView(card)
        }

        val noteTv = TextView(this).apply {
            text = getString(R.string.online_checkers_note)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            textSize = 11f
            setPadding(dp(2), dp(4), 0, 0)
        }
        binding.containerActiveLeaders.addView(noteTv)
    }

    // Формирование URL для поискового запроса
    private fun buildSearchUrl(): String {
        return when (currentSearchMode) {
            SearchMode.NICK -> {
                val nick = URLEncoder.encode(binding.etSearchNick.text?.toString()?.trim().orEmpty(), "UTF-8")
                "${ApiConfig.SEARCH_ENDPOINT}?search_nick=$nick"
            }
            SearchMode.REPORT -> {
                val dept = URLEncoder.encode(binding.etSearchDept.text?.toString()?.trim().orEmpty(), "UTF-8")
                val reportNum = URLEncoder.encode(binding.etSearchReportNum.text?.toString()?.trim().orEmpty(), "UTF-8")
                "${ApiConfig.SEARCH_ENDPOINT}?search_dept=$dept&search_report=$reportNum"
            }
        }
    }

    // Поиск вердиктов и отображение результатов
    private fun performSearch() {
        val url = buildSearchUrl()
        scheduleLoadingBanner()

        thread {
            val responseText = httpGet(url)
            runOnUiThread {
                if (_binding == null) return@runOnUiThread
                binding.swipeRefreshMain.isRefreshing = false
                cancelLoadingBanner()

                if (responseText == null) {
                    showBanner(getString(R.string.msg_network_error))
                    return@runOnUiThread
                }

                try {
                    val json = JSONObject(responseText)
                    val results = json.optJSONArray("results")
                    val count = json.optInt("count", results?.length() ?: 0)

                    binding.layoutSearchResults.isVisible = true
                    binding.btnClearSearch.isVisible = true
                    binding.tvSearchResultsTitle.text = "${getString(R.string.title_search_results)} ($count)"
                    binding.containerSearchItems.removeAllViews()

                    if (results == null || results.length() == 0) {
                        val emptyBox = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER
                            setPadding(dp(12), dp(20), dp(12), dp(20))
                        }
                        val emptyTitle = TextView(this).apply {
                            text = getString(R.string.search_empty_title)
                            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                            textSize = 14f
                            gravity = Gravity.CENTER
                        }
                        val emptyHint = TextView(this).apply {
                            text = getString(R.string.search_empty_hint)
                            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                            textSize = 12f
                            gravity = Gravity.CENTER
                            setPadding(0, dp(4), 0, 0)
                        }
                        emptyBox.addView(emptyTitle)
                        emptyBox.addView(emptyHint)
                        binding.containerSearchItems.addView(emptyBox)
                        return@runOnUiThread
                    }

                    for (i in 0 until results.length()) {
                        val row = results.optJSONObject(i) ?: continue
                        val id = row.optString("id", "-")
                        val nick = row.optString("rp_name", "-")
                        val postNum = row.optString("post_number", "-")
                        val section = row.optString("title", "-")
                        val status = row.optString("status", "").lowercase()
                        val checker = row.optString("checker_name", "-")
                        val reason = row.optString("reason", "").ifBlank { "-" }
                        val checkedAt = row.optString("checked_at", "-")

                        val (statusText, statusColorRes) = when (status) {
                            "approved" -> getString(R.string.status_approved) to R.color.status_ok
                            "review" -> getString(R.string.status_review) to R.color.status_yellow
                            else -> getString(R.string.status_rejected) to R.color.status_red
                        }

                        val itemCard = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            setBackgroundResource(R.drawable.bg_card_rounded)
                            setPadding(dp(12), dp(10), dp(12), dp(10))
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply {
                                bottomMargin = dp(8)
                            }
                        }

                        val topRow = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                        }

                        val nickTv = TextView(this).apply {
                            text = "#$id • $nick"
                            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                            textSize = 14f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        }

                        val statusTv = TextView(this).apply {
                            text = statusText
                            setTextColor(ContextCompat.getColor(this@MainActivity, statusColorRes))
                            textSize = 11f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                        }

                        topRow.addView(nickTv)
                        topRow.addView(statusTv)

                        val metaTv = TextView(this).apply {
                            text = "Отчёт: $postNum • Раздел: #$section"
                            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                            textSize = 12f
                            setPadding(0, dp(4), 0, 0)
                        }

                        val checkerTv = TextView(this).apply {
                            text = "Проверил: $checker • $checkedAt"
                            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                            textSize = 12f
                            setPadding(0, dp(2), 0, 0)
                        }

                        val reasonTv = TextView(this).apply {
                            text = "Комментарий: $reason"
                            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                            textSize = 12f
                            setPadding(0, dp(4), 0, 0)
                        }

                        itemCard.addView(topRow)
                        itemCard.addView(metaTv)
                        itemCard.addView(checkerTv)
                        itemCard.addView(reasonTv)
                        binding.containerSearchItems.addView(itemCard)
                    }
                } catch (_: Exception) {
                    showBanner(getString(R.string.msg_network_error))
                }
            }
        }
    }

    // Отложенный показ баннера загрузки
    private fun scheduleLoadingBanner() {
        cancelLoadingBanner()
        val runnable = Runnable {
            if (_binding != null) {
                showBanner(getString(R.string.msg_loading))
            }
        }
        loadingBannerRunnable = runnable
        bannerHandler.postDelayed(runnable, 250L)
    }

    // Скрытие баннера загрузки
    private fun cancelLoadingBanner() {
        loadingBannerRunnable?.let { bannerHandler.removeCallbacks(it) }
        loadingBannerRunnable = null
        if (_binding != null) {
            binding.tvStatusBanner.isVisible = false
        }
    }

    // Показ текста в баннере
    private fun showBanner(message: String) {
        binding.tvStatusBanner.text = message
        binding.tvStatusBanner.isVisible = true
    }

    // Перевод dp в пиксели
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // Выполнение GET-запроса
    private fun httpGet(urlString: String): String? {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 5000
            }
            if (connection.responseCode in 200..299) {
                connection.inputStream.bufferedReader().use { it.readText() }
            } else {
                android.util.Log.e("MVDcrm_HTTP", "HTTP ${connection.responseCode} for$urlString")
                null
            }
        } catch (e: Exception) {
            android.util.Log.e("MVDcrm_HTTP", "Error for $urlString", e)
            null
        } finally {
            connection?.disconnect()
        }
    }
}