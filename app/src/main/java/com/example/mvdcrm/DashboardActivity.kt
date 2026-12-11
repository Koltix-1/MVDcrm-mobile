package com.example.mvdcrm

import android.Manifest
import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import com.example.mvdcrm.databinding.ActivityDashboardBinding
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

class DashboardActivity : AppCompatActivity() {

    private var _binding: ActivityDashboardBinding? = null
    private val binding
        get() = _binding ?: throw IllegalStateException("Binding for ActivityDashboardBinding must not be null")

    private lateinit var sessionManager: SessionManager
    private var authToken: String = ""
    private var currentUserId: Int = -1
    private var selectedTabIndex = 0

    private val archiveSectionIds = mutableListOf<Int?>(null)
    private var archiveSectionSpinnerInitialized = false

    private val manualSectionIds = mutableListOf<Int>()
    private val manualDecreeIds = mutableListOf<Int?>()
    private var manualMetaLoaded = false
    private val manualStatusCodes = listOf("approved", "review", "denied")

    private val bannerHandler = Handler(Looper.getMainLooper())
    private var loadingBannerRunnable: Runnable? = null
    private var transitionLoadingDialog: AlertDialog? = null

    private var pendingSectionsForNotification: JSONArray = JSONArray()
    private var notificationPermissionRequested = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted && pendingSectionsForNotification.length() > 0) {
            dispatchStatusLocalNotifications(pendingSectionsForNotification)
        }
    }

    // Инициализация экрана дашборда
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        sessionManager = SessionManager(this)
        val token = sessionManager.getToken()
        if (sessionManager.getMode() != SessionManager.MODE_AUTH || token.isNullOrBlank()) {
            redirectToLogin(clearSession = false)
            return
        }
        authToken = token

        _binding = ActivityDashboardBinding.inflate(layoutInflater)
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

        createNotificationChannels()
        requestNotificationPermissionIfNeeded()
        setupBottomNav()
        setupActions()
        styleHomeCards()
        selectTab(0)
        loadDashboardData(authToken)
    }

    // Автопрокрутка к полю при фокусе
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

    // Обновление данных при возврате на экран
    override fun onResume() {
        super.onResume()
        hideSectionTransitionLoading()
        if (_binding != null && authToken.isNotBlank()) {
            loadDashboardData(authToken)
            if (selectedTabIndex == 1) {
                performArchiveSearch(authToken)
            }
        }
    }

    // Очистка ресурсов при закрытии
    override fun onDestroy() {
        hideSectionTransitionLoading()
        cancelLoadingBanner()
        super.onDestroy()
        _binding = null
    }

    // Создание каналов уведомлений
    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val redChannel = NotificationChannel(
            CHANNEL_RED_STATUS,
            "Критические статусы отчётов",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Уведомления о красном статусе (срочная проверка)"
            enableVibration(true)
        }

        val yellowChannel = NotificationChannel(
            CHANNEL_YELLOW_STATUS,
            "Предупреждения по отчётам",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Уведомления о жёлтом статусе (требуют внимания)"
        }

        manager.createNotificationChannel(redChannel)
        manager.createNotificationChannel(yellowChannel)
    }

    // Запрос разрешения на уведомления
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted && !notificationPermissionRequested) {
            notificationPermissionRequested = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Проверка разрешения на уведомления
    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    // Отправка локальных уведомлений о статусах
    private fun dispatchStatusLocalNotifications(sections: JSONArray) {
        if (sessionManager.getMode() != SessionManager.MODE_AUTH || authToken.isBlank()) return
        if (!hasNotificationPermission()) {
            pendingSectionsForNotification = sections
            return
        }

        val prefs = getSharedPreferences(NOTIF_PREFS_NAME, Context.MODE_PRIVATE)
        val managerCompat = NotificationManagerCompat.from(this)

        for (i in 0 until sections.length()) {
            val sec = sections.optJSONObject(i) ?: continue
            val sectionId = sec.optInt("id", -1)
            if (sectionId <= 0) continue

            val status = sec.optString("status", "").lowercase()
            if (status != "red" && status != "yellow") continue

            val title = sec.optString("title", "Раздел")
            val unread = sec.optInt("unread_count", 0)
            val timePassed = sec.optString("time_passed_str", "").trim()
            val lockedByOther = sec.optBoolean("is_locked_by_other", false)
            if (unread <= 0 || lockedByOther) continue

            val stateKey = "last_alert_$sectionId"
            val fingerprint = "$status|$unread|$timePassed"
            val previousFingerprint = prefs.getString(stateKey, null)
            if (previousFingerprint == fingerprint) continue

            prefs.edit().putString(stateKey, fingerprint).apply()

            val isRed = status == "red"
            val channelId = if (isRed) CHANNEL_RED_STATUS else CHANNEL_YELLOW_STATUS
            val notifTitle = if (isRed) {
                "Красный статус: $title"
            } else {
                "Жёлтый статус: $title"
            }
            val notifText = buildString {
                append("Непроверенных отчётов: $unread шт.")
                if (timePassed.isNotEmpty() && !timePassed.equals("null", true)) {
                    append(" • Прошло: $timePassed")
                }
            }

            val openIntent = Intent(this, ReportCheckActivity::class.java).apply {
                putExtra("section_id", sectionId)
                putExtra("section_name", title)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val pendingIntent = PendingIntent.getActivity(
                this,
                sectionId,
                openIntent,
                pendingFlags,
            )

            val notification = NotificationCompat.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(notifTitle)
                .setContentText(notifText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(notifText))
                .setPriority(
                    if (isRed) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT,
                )
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setColor(
                    ContextCompat.getColor(
                        this,
                        if (isRed) R.color.status_red else R.color.status_yellow,
                    ),
                )
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            try {
                managerCompat.notify(NOTIF_BASE_ID + sectionId, notification)
            } catch (_: SecurityException) {
            }
        }
    }

    // Показ окна загрузки перехода в раздел
    private fun showSectionTransitionLoading(sectionTitle: String) {
        if (transitionLoadingDialog?.isShowing == true) return

        val density = resources.displayMetrics.density
        val padH = (24 * density).toInt()
        val padV = (18 * density).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(ContextCompat.getColor(this@DashboardActivity, R.color.bg_card))
                setStroke((1f * density).toInt(), ContextCompat.getColor(this@DashboardActivity, R.color.accent_primary))
            }
        }

        val progress = ProgressBar(this).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(
                (28 * density).toInt(),
                (28 * density).toInt(),
            ).apply {
                rightMargin = (14 * density).toInt()
            }
        }

        val textView = TextView(this).apply {
            text = if (sectionTitle.isNotBlank()) "Загрузка: $sectionTitle..." else getString(R.string.msg_loading)
            setTextColor(ContextCompat.getColor(this@DashboardActivity, android.R.color.white))
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
        }

        container.addView(progress)
        container.addView(textView)

        transitionLoadingDialog = AlertDialog.Builder(this)
            .setView(container)
            .setCancelable(false)
            .create().apply {
                window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                show()
            }
    }

    // Скрытие окна загрузки перехода
    private fun hideSectionTransitionLoading() {
        transitionLoadingDialog?.dismiss()
        transitionLoadingDialog = null
    }

    // Оформление карточек главной вкладки
    private fun styleHomeCards() {
        val queueParent = binding.tvQueueCount.parent as? LinearLayout
        val checkedParent = binding.tvCheckedCount.parent as? LinearLayout
        val statsRow = queueParent?.parent as? LinearLayout
        val syncCard = binding.tvSyncTime.parent as? LinearLayout
        val alertsCard = binding.containerCriticalAlerts.parent as? LinearLayout

        statsRow?.apply {
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(0, 0, 0, 0)
        }

        queueParent?.apply {
            background = createStyledCardDrawable(R.color.status_warn, borderAlpha = 85)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            (layoutParams as? LinearLayout.LayoutParams)?.rightMargin = dp(6)
        }

        checkedParent?.apply {
            background = createStyledCardDrawable(R.color.status_ok, borderAlpha = 85)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            (layoutParams as? LinearLayout.LayoutParams)?.leftMargin = dp(6)
        }

        syncCard?.apply {
            background = createStyledCardDrawable(R.color.accent_primary, borderAlpha = 75)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        alertsCard?.apply {
            background = createStyledCardDrawable(R.color.status_red, borderAlpha = 75)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
    }

    // Создание фона карточки с рамкой
    private fun createStyledCardDrawable(accentColorRes: Int, borderAlpha: Int = 75): GradientDrawable {
        val cardBgColor = ContextCompat.getColor(this, R.color.bg_card)
        val accentColor = ContextCompat.getColor(this, accentColorRes)
        val strokeColor = Color.argb(
            borderAlpha,
            Color.red(accentColor),
            Color.green(accentColor),
            Color.blue(accentColor),
        )
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(cardBgColor)
            setStroke(dp(1), strokeColor)
        }
    }

    // Настройка нижней навигации
    private fun setupBottomNav() {
        with(binding) {
            navTabHome.setOnClickListener {
                selectTab(0)
                loadDashboardData(authToken)
            }
            navTabArchive.setOnClickListener {
                selectTab(1)
                performArchiveSearch(authToken)
            }
            navTabSections.setOnClickListener {
                selectTab(2)
                loadDashboardData(authToken)
            }
            navTabAdd.setOnClickListener {
                selectTab(3)
                loadManualMetaIfNeeded(authToken)
            }
            navTabInfo.setOnClickListener {
                selectTab(4)
            }
        }
    }

    // Настройка кнопок, списков и фильтров
    private fun setupActions() {
        val statusLabels = listOf(
            getString(R.string.status_approved),
            getString(R.string.status_review),
            getString(R.string.status_denied),
        )
        binding.spManualStatus.adapter = createDarkSpinnerAdapter(statusLabels)

        binding.spArchiveSection.adapter = createDarkSpinnerAdapter(
            listOf(getString(R.string.archive_all_sections)),
        )

        binding.swipeRefreshDashboard.setOnRefreshListener {
            when (selectedTabIndex) {
                1 -> performArchiveSearch(authToken)
                3 -> {
                    manualMetaLoaded = false
                    loadManualMetaIfNeeded(authToken)
                    binding.swipeRefreshDashboard.isRefreshing = false
                }
                else -> loadDashboardData(authToken)
            }
        }

        with(binding) {
            btnLogout.setOnClickListener {
                redirectToLogin(clearSession = true)
            }
            btnOpenAboutFromDash.setOnClickListener {
                startActivity(Intent(this@DashboardActivity, AboutActivity::class.java))
            }
            btnArchiveSearch.setOnClickListener {
                performArchiveSearch(authToken)
            }
            cbMineOnly.setOnCheckedChangeListener { _, _ ->
                performArchiveSearch(authToken)
            }
            spArchiveSection.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long,
                ) {
                    if (!archiveSectionSpinnerInitialized) {
                        archiveSectionSpinnerInitialized = true
                        return
                    }
                    performArchiveSearch(authToken)
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
            btnSaveManualVerdict.setOnClickListener {
                submitManualVerdict(authToken)
            }
        }

        attachScrollOnFocus(
            binding.dashboardScroll,
            binding.etArchiveSearch,
            binding.etManualPostNumber,
            binding.etManualRpName,
            binding.etManualReason,
        )
    }

    // Переключение активной вкладки
    private fun selectTab(index: Int) {
        selectedTabIndex = index
        with(binding) {
            tabHomeContainer.isVisible = index == 0
            tabArchiveContainer.isVisible = index == 1
            tabSectionsContainer.isVisible = index == 2
            tabManualAddContainer.isVisible = index == 3
            tabInfoContainer.isVisible = index == 4

            val activeColor = ContextCompat.getColor(this@DashboardActivity, R.color.accent_primary)
            val inactiveColor = ContextCompat.getColor(this@DashboardActivity, R.color.text_secondary)

            val tabs = listOf(
                Pair(ivNavHome, tvNavHome),
                Pair(ivNavArchive, tvNavArchive),
                Pair(ivNavSections, tvNavSections),
                Pair(ivNavAdd, tvNavAdd),
                Pair(ivNavInfo, tvNavInfo),
            )

            tabs.forEachIndexed { i, (iconView, labelView) ->
                val color = if (i == index) activeColor else inactiveColor
                iconView.setColorFilter(color)
                labelView.setTextColor(color)
            }
        }
    }

    // Загрузка данных дашборда
    private fun loadDashboardData(token: String) {
        scheduleLoadingBanner()

        thread {
            val result = requestWithToken("GET", ApiConfig.DASHBOARD_ENDPOINT, null, token)
            runOnUiThread {
                binding.swipeRefreshDashboard.isRefreshing = false
                if (_binding == null) return@runOnUiThread
                cancelLoadingBanner()

                if (result.httpCode == 401) {
                    Toast.makeText(this, getString(R.string.msg_session_expired), Toast.LENGTH_SHORT).show()
                    redirectToLogin(clearSession = true)
                    return@runOnUiThread
                }

                if (result.httpCode !in 200..299 || result.body == null) {
                    showBanner(getString(R.string.msg_network_error))
                    return@runOnUiThread
                }

                try {
                    val root = JSONObject(result.body)
                    val user = root.optJSONObject("user")
                    currentUserId = user?.optInt("id", -1) ?: -1
                    val displayName = user?.optString("display_name", "").orEmpty()
                    val positionTitle = user?.optString("position_title", "").orEmpty()
                    val deptName = user?.optString("dept_name", "").orEmpty()

                    binding.tvUserDisplay.text = displayName
                    binding.tvUserPositionDept.text = listOf(positionTitle, deptName)
                        .filter { it.isNotBlank() }
                        .joinToString(" • ")

                    binding.tvQueueCount.text = root.optInt("queue_count", 0).toString()
                    binding.tvCheckedCount.text = root.optInt("checked_count", 0).toString()
                    binding.tvSyncTime.text = root.optString("sync_time", "--:--")

                    val sectionsArray = root.optJSONArray("sections") ?: JSONArray()
                    renderCriticalAlerts(root.optJSONArray("critical_sections") ?: JSONArray())
                    renderSections(sectionsArray)
                    dispatchStatusLocalNotifications(sectionsArray)
                } catch (_: Exception) {
                    showBanner(getString(R.string.msg_network_error))
                }
            }
        }
    }

    // Отрисовка критических алармов
    private fun renderCriticalAlerts(alerts: JSONArray) {
        binding.containerCriticalAlerts.removeAllViews()
        if (alerts.length() == 0) {
            val tv = TextView(this).apply {
                text = getString(R.string.dash_no_alerts)
                setTextColor(ContextCompat.getColor(this@DashboardActivity, R.color.text_secondary))
                textSize = 13f
            }
            binding.containerCriticalAlerts.addView(tv)
            return
        }

        val dangerColor = ContextCompat.getColor(this, R.color.status_red)
        val warnColor = ContextCompat.getColor(this, R.color.status_warn)
        val textPrimary = ContextCompat.getColor(this, R.color.text_primary)
        val textSecondary = ContextCompat.getColor(this, R.color.text_secondary)

        for (i in 0 until alerts.length()) {
            val item = alerts.optJSONObject(i) ?: continue
            val sectionId = item.optInt("id", -1)
            val title = item.optString("title", "-")
            val unread = item.optInt("unread_count", 0)
            val passed = item.optString("time_passed_str", "").trim()
            val left = item.optString("time_left_str", "").trim()
            val lockedByOther = item.optBoolean("is_locked_by_other", false)
            val lockedByName = item.optString("locked_by_name", "").ifBlank { "Проверяющий" }

            val alertCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = createStyledCardDrawable(R.color.status_red, borderAlpha = 140)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                alpha = if (lockedByOther) 0.65f else 1.0f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (i < alerts.length() - 1) bottomMargin = dp(10)
                }
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val iconBadge = TextView(this).apply {
                text = "⚠️"
                textSize = 14f
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.argb(38, Color.red(dangerColor), Color.green(dangerColor), Color.blue(dangerColor)))
                }
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            }

            val spacer = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            }

            val badgeTv = TextView(this).apply {
                text = "СРОЧНАЯ ПРОВЕРКА"
                setTextColor(dangerColor)
                textSize = 10f
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(8).toFloat()
                    setColor(Color.argb(32, Color.red(dangerColor), Color.green(dangerColor), Color.blue(dangerColor)))
                    setStroke(dp(1), Color.argb(80, Color.red(dangerColor), Color.green(dangerColor), Color.blue(dangerColor)))
                }
            }

            topRow.addView(iconBadge)
            topRow.addView(spacer)
            topRow.addView(badgeTv)
            alertCard.addView(topRow)

            val titleTv = TextView(this).apply {
                text = "$title • $unread шт."
                setTextColor(textPrimary)
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(8), 0, 0)
            }
            alertCard.addView(titleTv)

            val passedTv = TextView(this).apply {
                text = if (passed.isNotEmpty() && !passed.equals("null", true)) {
                    "Прошло с первого непроверенного: $passed"
                } else {
                    "Требуется срочная проверка"
                }
                setTextColor(textSecondary)
                textSize = 12f
                setPadding(0, dp(4), 0, 0)
            }
            alertCard.addView(passedTv)

            val divider = View(this).apply {
                setBackgroundColor(Color.argb(55, Color.red(dangerColor), Color.green(dangerColor), Color.blue(dangerColor)))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(10)
                    bottomMargin = dp(8)
                }
            }
            alertCard.addView(divider)

            val footerRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val leftTv = TextView(this).apply {
                text = if (left.isNotEmpty() && !left.equals("null", true)) {
                    "До просрока: $left"
                } else {
                    "Критический порог"
                }
                setTextColor(warnColor)
                textSize = 11f
                setTypeface(typeface, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val actionTv = TextView(this).apply {
                if (lockedByOther) {
                    text = "Занято: $lockedByName"
                    setTextColor(textSecondary)
                } else {
                    text = "Проверить →"
                    setTextColor(dangerColor)
                }
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
            }

            footerRow.addView(leftTv)
            footerRow.addView(actionTv)
            alertCard.addView(footerRow)

            if (sectionId > 0) {
                alertCard.setOnClickListener {
                    openSectionCheck(sectionId, title, lockedByOther)
                }
            }

            binding.containerCriticalAlerts.addView(alertCard)
        }
    }

    // Отрисовка карточек разделов
    private fun renderSections(sections: JSONArray) {
        binding.containerSectionsList.removeAllViews()

        archiveSectionIds.clear()
        archiveSectionIds.add(null)
        val archiveSectionTitles = mutableListOf(getString(R.string.archive_all_sections))

        if (sections.length() == 0) {
            archiveSectionSpinnerInitialized = false
            binding.spArchiveSection.adapter = createDarkSpinnerAdapter(archiveSectionTitles)

            val emptyCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = ContextCompat.getDrawable(this@DashboardActivity, R.drawable.bg_card_rounded)
                setPadding(dp(18), dp(22), dp(18), dp(22))
                gravity = Gravity.CENTER_HORIZONTAL
            }
            val tv = TextView(this).apply {
                text = getString(R.string.dash_no_sections)
                setTextColor(ContextCompat.getColor(this@DashboardActivity, R.color.text_secondary))
                textSize = 14f
            }
            emptyCard.addView(tv)
            binding.containerSectionsList.addView(emptyCard)
            return
        }

        val cardBgColor = ContextCompat.getColor(this, R.color.bg_card)
        val textPrimary = ContextCompat.getColor(this, R.color.text_primary)
        val textSecondary = ContextCompat.getColor(this, R.color.text_secondary)

        for (i in 0 until sections.length()) {
            val sec = sections.optJSONObject(i) ?: continue
            val sectionId = sec.optInt("id", -1)
            val title = sec.optString("title", "-")
            val unread = sec.optInt("unread_count", 0)
            val status = sec.optString("status", "blue").lowercase()
            val timePassed = sec.optString("time_passed_str", "").trim()
            val intervalMin = sec.optInt("check_interval_min", 0)
            val lockedByOther = sec.optBoolean("is_locked_by_other", false)
            val lockedByName = sec.optString("locked_by_name", "").ifBlank { "Проверяющий" }

            if (sectionId > 0) {
                archiveSectionIds.add(sectionId)
                archiveSectionTitles.add(title)
            }

            val accentColorRes = when (status) {
                "red" -> R.color.status_red
                "yellow" -> R.color.status_yellow
                else -> R.color.accent_primary
            }
            val accentColor = ContextCompat.getColor(this, accentColorRes)

            val (badgeIcon, badgeLabel) = when (status) {
                "red" -> "📢" to "СРОЧНАЯ ПРОВЕРКА"
                "yellow" -> "⚠️" to "ВНИМАНИЕ"
                else -> "📋" to "ОЖИДАНИЕ"
            }

            val borderColor = when (status) {
                "red" -> Color.argb(150, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
                "yellow" -> Color.argb(115, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
                else -> Color.argb(65, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            }

            val cardBackground = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(cardBgColor)
                setStroke(dp(1), borderColor)
            }

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBackground
                setPadding(dp(16), dp(14), dp(16), dp(14))
                alpha = if (lockedByOther) 0.65f else 1.0f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = dp(12)
                }
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val iconBadge = TextView(this).apply {
                text = badgeIcon
                textSize = 15f
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.argb(36, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                }
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            }

            val spacer = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            }

            val statusBadge = TextView(this).apply {
                text = badgeLabel
                setTextColor(accentColor)
                textSize = 10f
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.06f
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(8).toFloat()
                    setColor(Color.argb(32, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                    setStroke(dp(1), Color.argb(75, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                }
            }

            topRow.addView(iconBadge)
            topRow.addView(spacer)
            topRow.addView(statusBadge)
            card.addView(topRow)

            val titleTv = TextView(this).apply {
                text = title
                setTextColor(textPrimary)
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(10), 0, 0)
            }
            card.addView(titleTv)

            val unreadTv = TextView(this).apply {
                text = "Новых сообщений: $unread шт."
                setTextColor(accentColor)
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(6), 0, 0)
            }
            card.addView(unreadTv)

            val passedTv = TextView(this).apply {
                if (unread > 0 && timePassed.isNotEmpty() && !timePassed.equals("null", true)) {
                    text = "Прошло с первого непроверенного: $timePassed"
                    setTextColor(textSecondary)
                } else {
                    text = "Все рапорты проверены"
                    setTextColor(Color.argb(165, Color.red(textSecondary), Color.green(textSecondary), Color.blue(textSecondary)))
                }
                textSize = 12f
                setPadding(0, dp(3), 0, 0)
            }
            card.addView(passedTv)

            val divider = View(this).apply {
                setBackgroundColor(Color.argb(55, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(12)
                    bottomMargin = dp(10)
                }
            }
            card.addView(divider)

            val footerRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val intervalTv = TextView(this).apply {
                text = if (intervalMin > 0) "Интервал: $intervalMin мин." else "Интервал не задан"
                setTextColor(textSecondary)
                textSize = 11f
                typeface = Typeface.MONOSPACE
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val actionTv = TextView(this).apply {
                if (lockedByOther) {
                    text = "Занято: $lockedByName"
                    setTextColor(textSecondary)
                    setTypeface(typeface, Typeface.BOLD)
                } else {
                    text = "Проверить →"
                    setTextColor(accentColor)
                    setTypeface(typeface, Typeface.BOLD)
                }
                textSize = 12f
            }

            footerRow.addView(intervalTv)
            footerRow.addView(actionTv)
            card.addView(footerRow)

            card.setOnClickListener {
                if (sectionId > 0) {
                    openSectionCheck(sectionId, title, lockedByOther)
                }
            }

            binding.containerSectionsList.addView(card)
        }

        val currentSelectedSectionId = archiveSectionIds.getOrNull(binding.spArchiveSection.selectedItemPosition)
        archiveSectionSpinnerInitialized = false
        binding.spArchiveSection.adapter = createDarkSpinnerAdapter(archiveSectionTitles)
        val restoreIndex = archiveSectionIds.indexOf(currentSelectedSectionId)
        if (restoreIndex > 0) {
            binding.spArchiveSection.setSelection(restoreIndex, false)
        }
    }

    // Поиск вердиктов по архиву
    private fun performArchiveSearch(token: String) {
        val query = binding.etArchiveSearch.text?.toString()?.trim().orEmpty()
        val mineOnly = binding.cbMineOnly.isChecked
        val selectedSectionId = archiveSectionIds.getOrNull(binding.spArchiveSection.selectedItemPosition)
        val sectionParam = if (selectedSectionId != null && selectedSectionId > 0) "&section_id=$selectedSectionId" else ""
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "${ApiConfig.ARCHIVE_SEARCH_ENDPOINT}?q=$encoded&mine_only=$mineOnly$sectionParam"

        scheduleLoadingBanner()
        thread {
            val result = requestWithToken("GET", url, null, token)
            runOnUiThread {
                if (_binding == null) return@runOnUiThread
                binding.swipeRefreshDashboard.isRefreshing = false
                cancelLoadingBanner()

                if (result.httpCode !in 200..299 || result.body == null) {
                    showBanner(getString(R.string.msg_network_error))
                    return@runOnUiThread
                }

                try {
                    val json = JSONObject(result.body)
                    val count = json.optInt("count", 0)
                    val items = json.optJSONArray("results") ?: JSONArray()

                    binding.tvArchiveCount.text = "${getString(R.string.title_search_results)}: $count"
                    binding.tvArchiveCount.isVisible = true
                    binding.containerArchiveResults.removeAllViews()

                    if (items.length() == 0) {
                        val emptyTv = TextView(this).apply {
                            text = getString(R.string.msg_search_empty)
                            setTextColor(ContextCompat.getColor(this@DashboardActivity, R.color.text_secondary))
                            textSize = 13f
                            setPadding(0, dp(8), 0, dp(8))
                        }
                        binding.containerArchiveResults.addView(emptyTv)
                        return@runOnUiThread
                    }

                    for (i in 0 until items.length()) {
                        val row = items.optJSONObject(i) ?: continue
                        binding.containerArchiveResults.addView(createArchiveVerdictCard(row))
                    }
                } catch (_: Exception) {
                    showBanner(getString(R.string.msg_network_error))
                }
            }
        }
    }

    // Создание карточки вердикта архива
    private fun createArchiveVerdictCard(row: JSONObject): View {
        val id = row.optString("id", "-")
        val postNum = row.optString("post_number", "-")
        val sectionTitle = row.optString("title", "").ifBlank { row.optString("section_title", "-") }
        val rawNick = row.optString("rp_name", "").trim()
        val rpName = if (rawNick.isBlank() || rawNick.equals("null", true) || rawNick.equals("None", true)) {
            getString(R.string.archive_nick_unknown)
        } else {
            rawNick
        }
        val checker = row.optString("checker_name", "-")
        val statusCode = row.optString("status", "").lowercase()
        val rawReason = row.optString("reason", "").trim()
        val reason = if (rawReason.isBlank() || rawReason.equals("null", true) || rawReason.equals("None", true)) {
            ""
        } else {
            rawReason
        }
        val rawDecree = row.optString("decree_number", "").trim()
        val decree = if (rawDecree.isBlank() || rawDecree.equals("null", true) || rawDecree.equals("None", true)) {
            ""
        } else {
            rawDecree
        }
        val checkedAt = row.optString("checked_at", "").trim()
        val postId = row.optString("post_id", "")
        val forumLink = row.optString("forum_link", "").trim()
        val ownerId = row.optInt("user_id", -1)

        val (statusText, statusColorRes) = when (statusCode) {
            "approved" -> getString(R.string.status_approved) to R.color.status_ok
            "review" -> getString(R.string.status_review) to R.color.status_yellow
            else -> getString(R.string.status_denied) to R.color.status_red
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(this@DashboardActivity, R.drawable.bg_card_rounded)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(8)
            }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleTv = TextView(this).apply {
            text = "#$id • $rpName"
            setTextColor(ContextCompat.getColor(this@DashboardActivity, R.color.text_primary))
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val statusTv = TextView(this).apply {
            text = statusText
            setTextColor(ContextCompat.getColor(this@DashboardActivity, statusColorRes))
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
        }

        headerRow.addView(titleTv)
        headerRow.addView(statusTv)
        card.addView(headerRow)

        val reportTv = TextView(this).apply {
            text = getString(R.string.archive_label_report, postNum, sectionTitle)
            setTextColor(ContextCompat.getColor(this@DashboardActivity, R.color.text_secondary))
            textSize = 12f
            setPadding(0, dp(4), 0, 0)
        }
        card.addView(reportTv)

        val checkerText = buildString {
            append(getString(R.string.archive_label_checker, checker))
            if (checkedAt.isNotBlank() && checkedAt != "null") {
                append(" • $checkedAt")
            }
        }
        val checkerTv = TextView(this).apply {
            text = checkerText
            setTextColor(ContextCompat.getColor(this@DashboardActivity, R.color.text_secondary))
            textSize = 12f
            setPadding(0, dp(2), 0, 0)
        }
        card.addView(checkerTv)

        if (decree.isNotEmpty()) {
            val decreeTv = TextView(this).apply {
                text = getString(R.string.archive_label_decree, decree)
                setTextColor(ContextCompat.getColor(this@DashboardActivity, R.color.accent_primary))
                textSize = 12f
                setPadding(0, dp(2), 0, 0)
            }
            card.addView(decreeTv)
        }

        if (reason.isNotEmpty()) {
            val reasonTv = TextView(this).apply {
                text = getString(R.string.archive_label_reason, reason)
                setTextColor(ContextCompat.getColor(this@DashboardActivity, R.color.text_primary))
                textSize = 12f
                setPadding(0, dp(4), 0, 0)
            }
            card.addView(reasonTv)
        }

        val canOpenForum = !postId.startsWith("manual_") && forumLink.isNotEmpty()
        val canEdit = currentUserId > 0 && ownerId == currentUserId

        if (canOpenForum || canEdit) {
            val actionsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, dp(8), 0, 0)
            }

            if (canOpenForum) {
                val forumBtn = TextView(this).apply {
                    text = getString(R.string.archive_btn_forum)
                    setTextColor(ContextCompat.getColor(this@DashboardActivity, R.color.status_ok))
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    background = ContextCompat.getDrawable(this@DashboardActivity, R.drawable.bg_card_rounded)
                    setOnClickListener {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(forumLink)))
                    }
                }
                actionsRow.addView(forumBtn)
            }

            if (canEdit) {
                val editBtn = TextView(this).apply {
                    text = getString(R.string.archive_btn_edit)
                    setTextColor(ContextCompat.getColor(this@DashboardActivity, R.color.accent_primary))
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    background = ContextCompat.getDrawable(this@DashboardActivity, R.drawable.bg_card_rounded)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (canOpenForum) leftMargin = dp(8)
                    }
                    setOnClickListener {
                        Toast.makeText(this@DashboardActivity, "Ред. вердикта #$id", Toast.LENGTH_SHORT).show()
                    }
                }
                actionsRow.addView(editBtn)
            }

            card.addView(actionsRow)
        }

        return card
    }

    // Перевод dp в пиксели
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // Загрузка списков для ручного вердикта
    private fun loadManualMetaIfNeeded(token: String) {
        if (manualMetaLoaded) return
        thread {
            val result = requestWithToken("GET", ApiConfig.VERDICTS_META_ENDPOINT, null, token)
            runOnUiThread {
                if (_binding == null || result.httpCode !in 200..299 || result.body == null) return@runOnUiThread
                try {
                    val json = JSONObject(result.body)
                    val secArr = json.optJSONArray("sections") ?: JSONArray()
                    val decArr = json.optJSONArray("decrees") ?: JSONArray()

                    manualSectionIds.clear()
                    val secTitles = mutableListOf<String>()
                    for (i in 0 until secArr.length()) {
                        val s = secArr.optJSONObject(i) ?: continue
                        manualSectionIds.add(s.optInt("id"))
                        secTitles.add(s.optString("title", ""))
                    }
                    binding.spManualSection.adapter = createDarkSpinnerAdapter(secTitles)

                    manualDecreeIds.clear()
                    val decTitles = mutableListOf(getString(R.string.decree_none))
                    manualDecreeIds.add(null)
                    for (i in 0 until decArr.length()) {
                        val d = decArr.optJSONObject(i) ?: continue
                        manualDecreeIds.add(d.optInt("id"))
                        decTitles.add(d.optString("decree_number", ""))
                    }
                    binding.spManualDecree.adapter = createDarkSpinnerAdapter(decTitles)
                    manualMetaLoaded = true
                } catch (_: Exception) {
                }
            }
        }
    }

    // Отправка ручного вердикта
    private fun submitManualVerdict(token: String) {
        val postNumber = binding.etManualPostNumber.text?.toString()?.trim().orEmpty()
        val rpName = binding.etManualRpName.text?.toString()?.trim().orEmpty()
        val secIdx = binding.spManualSection.selectedItemPosition
        val sectionId = manualSectionIds.getOrNull(secIdx) ?: -1

        if (postNumber.isEmpty() || rpName.isEmpty() || sectionId <= 0) {
            Toast.makeText(this, R.string.msg_fill_manual_fields, Toast.LENGTH_SHORT).show()
            return
        }

        val statusVal = manualStatusCodes.getOrElse(binding.spManualStatus.selectedItemPosition) { "approved" }
        val reasonVal = binding.etManualReason.text?.toString()?.trim().orEmpty().ifEmpty { null }
        val decreeId = manualDecreeIds.getOrNull(binding.spManualDecree.selectedItemPosition)

        binding.btnSaveManualVerdict.isEnabled = false
        showBanner(getString(R.string.msg_saving_verdict))

        thread {
            val payload = JSONObject().apply {
                put("post_number", postNumber)
                put("section_id", sectionId)
                put("rp_name", rpName)
                put("status", statusVal)
                if (reasonVal != null) put("reason", reasonVal)
                if (decreeId != null) put("decree_id", decreeId)
            }.toString()

            val result = requestWithToken("POST", ApiConfig.MANUAL_VERDICT_ENDPOINT, payload, token)
            runOnUiThread {
                if (_binding == null) return@runOnUiThread
                binding.tvDashBanner.isVisible = false
                binding.btnSaveManualVerdict.isEnabled = true

                if (result.httpCode in 200..299) {
                    binding.etManualPostNumber.text?.clear()
                    binding.etManualRpName.text?.clear()
                    binding.etManualReason.text?.clear()
                    Toast.makeText(this, R.string.msg_manual_verdict_added, Toast.LENGTH_SHORT).show()
                    loadDashboardData(token)
                } else {
                    showBanner(getString(R.string.msg_network_error))
                }
            }
        }
    }

    // Переход к проверке отчётов раздела
    private fun openSectionCheck(sectionId: Int, sectionTitle: String, lockedByOther: Boolean) {
        if (lockedByOther) {
            Toast.makeText(this, getString(R.string.msg_section_locked), Toast.LENGTH_SHORT).show()
            return
        }
        showSectionTransitionLoading(sectionTitle)
        binding.root.post {
            val intent = Intent(this, ReportCheckActivity::class.java).apply {
                putExtra("section_id", sectionId)
                putExtra("section_name", sectionTitle)
            }
            startActivity(intent)
        }
    }

    // Выход на экран авторизации
    private fun redirectToLogin(clearSession: Boolean) {
        if (clearSession) {
            sessionManager.clearSession()
        }
        val intent = Intent(this, LoginActivity::class.java).apply {
            putExtra("switch_account", true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
        finish()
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

    // Отмена и скрытие баннера загрузки
    private fun cancelLoadingBanner() {
        loadingBannerRunnable?.let { bannerHandler.removeCallbacks(it) }
        loadingBannerRunnable = null
        if (_binding != null) {
            binding.tvDashBanner.isVisible = false
        }
    }

    // Показ текста в баннере
    private fun showBanner(message: String) {
        binding.tvDashBanner.text = message
        binding.tvDashBanner.isVisible = true
    }

    // Результат сетевого запроса
    private data class HttpResult(val httpCode: Int, val body: String?)

    // Выполнение HTTP-запроса с токеном
    private fun requestWithToken(
        method: String,
        urlString: String,
        jsonBody: String?,
        token: String,
    ): HttpResult {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", "application/json")
                if (jsonBody != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
            }
            if (jsonBody != null) {
                OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(jsonBody)
                    writer.flush()
                }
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

    // Адаптер для тёмных выпадающих списков
    private fun createDarkSpinnerAdapter(items: List<String>): ArrayAdapter<String> {
        val textColor = ContextCompat.getColor(this, R.color.text_primary)
        val popupBgColor = ContextCompat.getColor(this, R.color.bg_card)

        return object : ArrayAdapter<String>(
            this,
            android.R.layout.simple_spinner_item,
            items,
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = (convertView as? TextView) ?: TextView(this@DashboardActivity).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    gravity = Gravity.CENTER_VERTICAL
                }
                tv.text = getItem(position).orEmpty()
                tv.setTextColor(textColor)
                tv.textSize = 13f
                tv.maxLines = 1
                tv.ellipsize = TextUtils.TruncateAt.END
                return tv
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = (convertView as? TextView) ?: TextView(this@DashboardActivity).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    gravity = Gravity.CENTER_VERTICAL
                }
                tv.text = getItem(position).orEmpty()
                tv.setTextColor(textColor)
                tv.setBackgroundColor(popupBgColor)
                tv.textSize = 13f
                tv.setPadding(dp(14), dp(10), dp(14), dp(10))
                return tv
            }
        }
    }

    companion object {
        private const val CHANNEL_RED_STATUS = "mvd_crm_status_red"
        private const val CHANNEL_YELLOW_STATUS = "mvd_crm_status_yellow"
        private const val NOTIF_PREFS_NAME = "mvd_crm_status_alerts"
        private const val NOTIF_BASE_ID = 4000
    }
}