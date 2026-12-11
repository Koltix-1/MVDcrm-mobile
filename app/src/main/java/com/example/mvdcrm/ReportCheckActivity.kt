package com.example.mvdcrm

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import com.example.mvdcrm.databinding.ActivityReportCheckBinding
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class ReportCheckActivity : AppCompatActivity() {

    private var _binding: ActivityReportCheckBinding? = null
    private val binding
        get() = _binding ?: throw IllegalStateException("Binding for ActivityReportCheckBinding must not be null")

    private lateinit var sessionManager: SessionManager
    private var sectionId: Int = -1
    private var sectionName: String = ""
    private var currentReportId: Int = -1
    private var currentPostId: String = ""
    private var currentForumUrl: String = ""
    private var selectedStatus: String = "approved"

    // Инициализация экрана проверки отчётов
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        sessionManager = SessionManager(this)
        val token = sessionManager.getToken()
        sectionId = intent.getIntExtra("section_id", -1)
        sectionName = intent.getStringExtra("section_name").orEmpty()

        if (sessionManager.getMode() != SessionManager.MODE_AUTH || token.isNullOrBlank() || sectionId <= 0) {
            finish()
            return
        }

        _binding = ActivityReportCheckBinding.inflate(layoutInflater)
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

        updateSectionHeaderTitle()
        setupWebView()
        setupStatusButtons()
        setupListeners(token)
        showLoadingOverlay(getString(R.string.msg_loading))
        loadNextReport(token, useOverlay = true)
    }

    // Обновление заголовка раздела в шапке
    private fun updateSectionHeaderTitle() {
        val cleanName = sectionName.trim()
        binding.tvReportSectionTitle.text = if (cleanName.isNotEmpty()) {
            "Проверка: $cleanName"
        } else {
            getString(R.string.title_report_check, "")
        }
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

    // Очистка биндинга при закрытии экрана
    override fun onDestroy() {
        super.onDestroy()
        _binding = null
    }

    // Настройка WebView и перехвата касаний
    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun setupWebView() {
        binding.wvReportHtml.setBackgroundColor(0x00000000)
        binding.wvReportHtml.isVerticalScrollBarEnabled = true
        binding.wvReportHtml.isHorizontalScrollBarEnabled = true
        binding.wvReportHtml.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
        }

        binding.wvReportHtml.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    binding.reportScrollContainer.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    binding.reportScrollContainer.requestDisallowInterceptTouchEvent(false)
                }
            }
            false
        }
    }

    // Настройка кнопок выбора статуса вердикта
    private fun setupStatusButtons() {
        binding.btnStatusApproved.setOnClickListener { applySelectedStatus("approved") }
        binding.btnStatusReview.setOnClickListener { applySelectedStatus("review") }
        binding.btnStatusDenied.setOnClickListener { applySelectedStatus("denied") }
        applySelectedStatus("approved")
    }

    // Применение выбранного статуса и подсказки поля
    private fun applySelectedStatus(status: String) {
        selectedStatus = status

        styleStatusButton(
            button = binding.btnStatusApproved,
            isSelected = status == "approved",
            statusColorRes = R.color.status_ok,
        )
        styleStatusButton(
            button = binding.btnStatusReview,
            isSelected = status == "review",
            statusColorRes = R.color.status_yellow,
        )
        styleStatusButton(
            button = binding.btnStatusDenied,
            isSelected = status == "denied",
            statusColorRes = R.color.status_red,
        )

        binding.etVerdictReason.hint = when (status) {
            "review" -> getString(R.string.hint_reason_review)
            "denied" -> getString(R.string.hint_reason_denied)
            else -> getString(R.string.hint_reason_approved)
        }
    }

    // Оформление кнопки статуса
    private fun styleStatusButton(button: TextView, isSelected: Boolean, statusColorRes: Int) {
        val statusColor = ContextCompat.getColor(this, statusColorRes)
        val cardBgColor = ContextCompat.getColor(this, R.color.bg_card)
        val whiteColor = ContextCompat.getColor(this, android.R.color.white)
        val density = resources.displayMetrics.density

        button.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10f * density
            if (isSelected) {
                setColor(statusColor)
                setStroke((1f * density).toInt(), statusColor)
            } else {
                setColor(cardBgColor)
                val borderAlpha = Color.argb(
                    135,
                    Color.red(statusColor),
                    Color.green(statusColor),
                    Color.blue(statusColor),
                )
                setStroke((1f * density).toInt(), borderAlpha)
            }
        }
        button.setTextColor(if (isSelected) whiteColor else statusColor)
    }

    // Привязка обработчиков кнопок экрана
    private fun setupListeners(token: String) {
        with(binding) {
            btnExitSection.setOnClickListener { exitAndFinish(token) }
            btnBackAfterDone.setOnClickListener { exitAndFinish(token) }
            btnReportActions.setOnClickListener { showReportActionsDialog(token) }

            btnSubmitVerdict.setOnClickListener {
                if (currentReportId <= 0) return@setOnClickListener
                val rpName = etRpName.text?.toString()?.trim().orEmpty()
                if (rpName.isEmpty()) {
                    Toast.makeText(this@ReportCheckActivity, R.string.msg_enter_rp_nick, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val reason = etVerdictReason.text?.toString()?.trim().orEmpty()

                submitVerdict(
                    token = token,
                    actionType = "verify",
                    rpName = rpName,
                    status = selectedStatus,
                    reason = reason.ifEmpty { null },
                )
            }
        }

        attachScrollOnFocus(binding.reportScrollContainer, binding.etRpName, binding.etVerdictReason)
    }

    // Формирование ссылки на пост форума
    private fun buildForumPostUrl(): String? {
        if (currentPostId.isBlank() || currentPostId.startsWith("manual_")) return null
        val base = currentForumUrl.trim()
        return if (base.isNotEmpty()) {
            if (base.endsWith("/")) "${base}post-$currentPostId" else "$base/post-$currentPostId"
        } else {
            null
        }
    }

    // Диалог дополнительных действий с отчётом
    private fun showReportActionsDialog(token: String) {
        if (currentReportId <= 0) return

        val forumUrl = buildForumPostUrl()
        val options = mutableListOf<Pair<String, Int>>()
        if (forumUrl != null) {
            options.add("Открыть пост на форуме" to ContextCompat.getColor(this, R.color.status_ok))
            options.add("Скопировать ссылку на пост" to ContextCompat.getColor(this, R.color.accent_primary))
        }
        options.add("Отметить как оффтоп" to ContextCompat.getColor(this, R.color.status_red))

        val density = resources.displayMetrics.density
        val cardBg = ContextCompat.getColor(this, R.color.bg_card)
        val whiteColor = ContextCompat.getColor(this, android.R.color.white)

        val dialogView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * density).toInt(), (16 * density).toInt(), (14 * density).toInt(), (10 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f * density
                setColor(cardBg)
                setStroke((1f * density).toInt(), Color.argb(90, 255, 255, 255))
            }
        }

        val titleTv = TextView(this).apply {
            text = "Действия с отчётом"
            setTextColor(whiteColor)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setPadding((8 * density).toInt(), 0, (8 * density).toInt(), (12 * density).toInt())
        }
        dialogView.addView(titleTv)

        var dialogRef: AlertDialog? = null

        options.forEach { (label, accentColor) ->
            val itemView = TextView(this).apply {
                text = label
                setTextColor(whiteColor)
                textSize = 14f
                setPadding((14 * density).toInt(), (13 * density).toInt(), (14 * density).toInt(), (13 * density).toInt())
                isClickable = true
                isFocusable = true
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f * density
                    setColor(Color.argb(28, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = (8 * density).toInt()
                }
                setOnClickListener {
                    dialogRef?.dismiss()
                    when (label) {
                        "Открыть пост на форуме" -> {
                            if (forumUrl != null) {
                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(forumUrl)))
                            }
                        }
                        "Скопировать ссылку на пост" -> {
                            if (forumUrl != null) {
                                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("forum_post_url", forumUrl))
                                Toast.makeText(this@ReportCheckActivity, "Ссылка скопирована", Toast.LENGTH_SHORT).show()
                            }
                        }
                        "Отметить как оффтоп" -> confirmAndMarkOfftop(token)
                    }
                }
            }
            dialogView.addView(itemView)
        }

        dialogRef = AlertDialog.Builder(this)
            .setView(dialogView)
            .create().apply {
                window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                show()
                window?.setGravity(Gravity.CENTER)
                val targetWidth = (resources.displayMetrics.widthPixels - (32 * density).toInt())
                    .coerceAtLeast(ViewGroup.LayoutParams.WRAP_CONTENT)
                window?.setLayout(targetWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
    }

    // Подтверждение пометки сообщения как оффтоп
    private fun confirmAndMarkOfftop(token: String) {
        AlertDialog.Builder(this)
            .setTitle("Это точно не отчёт?")
            .setMessage("Сообщение будет пропущено и получит статус обработанного. Вернуть его в очередь будет невозможно.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Да, пропустить") { _, _ ->
                submitVerdict(
                    token = token,
                    actionType = "offtop",
                    rpName = null,
                    status = null,
                    reason = null,
                )
            }
            .show()
    }

    // Загрузка следующего отчёта из очереди
    private fun loadNextReport(token: String, useOverlay: Boolean = false) {
        if (useOverlay) {
            showLoadingOverlay(getString(R.string.msg_loading))
        } else {
            showBanner(getString(R.string.msg_loading))
        }
        setFormEnabled(false)

        thread {
            val result = requestWithToken("GET", ApiConfig.nextReportEndpoint(sectionId), null, token)
            runOnUiThread {
                if (_binding == null) return@runOnUiThread
                binding.tvReportBanner.isVisible = false
                hideLoadingOverlay()
                setFormEnabled(true)

                if (result.httpCode == 401) {
                    sessionManager.clearSession()
                    finish()
                    return@runOnUiThread
                }

                if (result.httpCode == 423) {
                    Toast.makeText(this, R.string.msg_section_locked, Toast.LENGTH_SHORT).show()
                    finish()
                    return@runOnUiThread
                }

                if (result.httpCode !in 200..299 || result.body == null) {
                    showBanner(getString(R.string.msg_network_error))
                    return@runOnUiThread
                }

                try {
                    val json = JSONObject(result.body)
                    val secTitle = json.optString("section_name", sectionName)
                    if (secTitle.isNotBlank()) {
                        sectionName = secTitle
                        updateSectionHeaderTitle()
                    }

                    val allDone = json.optBoolean("all_done", false)
                    val reportObj = json.optJSONObject("report")
                    if (allDone || reportObj == null) {
                        currentReportId = -1
                        currentPostId = ""
                        currentForumUrl = ""
                        binding.reportScrollContainer.isVisible = false
                        binding.layoutAllDone.isVisible = true
                        return@runOnUiThread
                    }

                    binding.layoutAllDone.isVisible = false
                    binding.reportScrollContainer.isVisible = true

                    currentReportId = reportObj.optInt("id", -1)
                    currentPostId = reportObj.optString("post_id", "")
                    currentForumUrl = reportObj.optString("forum_url", "")

                    val postNumber = reportObj.optString("post_number", "-")
                    val forumUser = reportObj.optString("forum_user", "-")
                    val createdAt = reportObj.optString("created_at", "-")
                    val editedAt = if (reportObj.isNull("edited_at")) "" else reportObj.optString("edited_at", "").trim()
                    val rpName = if (reportObj.isNull("rp_name")) "" else reportObj.optString("rp_name", "")
                    val htmlContent = reportObj.optString("html_content", "")

                    binding.tvReportMetaLine1.text = "Отчёт №$postNumber • Форумник: $forumUser"
                    binding.tvReportMetaLine2.text = "Создан: $createdAt"
                    if (editedAt.isNotEmpty() && !editedAt.equals("null", true)) {
                        binding.tvReportMetaLine3.text = "Отредактировано: $editedAt"
                        binding.tvReportMetaLine3.isVisible = true
                    } else {
                        binding.tvReportMetaLine3.isVisible = false
                    }

                    binding.etRpName.setText(rpName)
                    binding.tvParserNickHint.isVisible = rpName.isBlank()
                    binding.etVerdictReason.text?.clear()
                    applySelectedStatus("approved")

                    val wrappedHtml = """
                        <!DOCTYPE html>
                        <html>
                        <head>
                        <meta charset="UTF-8">
                        <meta name="viewport" content="width=device-width, initial-scale=1.0">
                        <style>
                            body { background-color: #0B1020; color: #E2E8F0; font-family: sans-serif; font-size: 14px; padding: 8px; margin: 0; word-wrap: break-word; }
                            img, table { max-width: 100%; height: auto; }
                            .ispoiler { background-color: #334155; color: #334155; padding: 0 4px; border-radius: 4px; }
                            .ispoiler.active { background-color: rgba(255,255,255,0.12); color: #F8FAFC; }
                        </style>
                        </head>
                        <body>$htmlContent<script>
                        document.addEventListener('click', function(e) {
                            var sp = e.target.closest('.ispoiler');
                            if (sp) sp.classList.toggle('active');
                        });
                        </script></body>
                        </html>
                    """.trimIndent()

                    binding.wvReportHtml.loadDataWithBaseURL(null, wrappedHtml, "text/html", "UTF-8", null)
                } catch (_: Exception) {
                    showBanner(getString(R.string.msg_network_error))
                }
            }
        }
    }

    // Отправка вердикта или пометки оффтопа
    private fun submitVerdict(
        token: String,
        actionType: String,
        rpName: String?,
        status: String?,
        reason: String?,
    ) {
        setFormEnabled(false)
        showLoadingOverlay(getString(R.string.msg_saving_verdict))

        thread {
            val payload = JSONObject().apply {
                put("report_id", currentReportId)
                put("action_type", actionType)
                if (rpName != null) put("rp_name", rpName)
                if (status != null) put("status", status)
                if (reason != null) put("reason", reason)
            }.toString()

            val result = requestWithToken("POST", ApiConfig.SUBMIT_VERDICT_ENDPOINT, payload, token)
            runOnUiThread {
                if (_binding == null) return@runOnUiThread
                binding.tvReportBanner.isVisible = false

                if (result.httpCode in 200..299) {
                    val toastRes = if (actionType == "offtop") R.string.msg_offtop_marked else R.string.msg_verdict_saved
                    Toast.makeText(this, toastRes, Toast.LENGTH_SHORT).show()
                    loadNextReport(token, useOverlay = true)
                } else {
                    hideLoadingOverlay()
                    setFormEnabled(true)
                    showBanner(getString(R.string.msg_network_error))
                }
            }
        }
    }

    // Снятие блокировки раздела и выход
    private fun exitAndFinish(token: String) {
        binding.btnExitSection.isEnabled = false
        showLoadingOverlay("Выход из раздела...")
        thread {
            requestWithToken("POST", ApiConfig.exitSectionEndpoint(sectionId), "{}", token)
            runOnUiThread {
                if (_binding != null) {
                    finish()
                }
            }
        }
    }

    // Показ полноэкранного оверлея загрузки
    private fun showLoadingOverlay(text: String) {
        binding.tvLoadingOverlayText.text = text
        if (!binding.loadingOverlay.isVisible) {
            binding.loadingOverlay.alpha = 0f
            binding.loadingOverlay.isVisible = true
            binding.loadingOverlay.animate().alpha(1f).setDuration(140).start()
        }
    }

    // Скрытие оверлея загрузки
    private fun hideLoadingOverlay() {
        if (binding.loadingOverlay.isVisible) {
            binding.loadingOverlay.animate()
                .alpha(0f)
                .setDuration(140)
                .withEndAction {
                    _binding?.loadingOverlay?.isVisible = false
                }
                .start()
        }
    }

    // Блокировка и разблокировка полей формы
    private fun setFormEnabled(enabled: Boolean) {
        with(binding) {
            etRpName.isEnabled = enabled
            btnStatusApproved.isEnabled = enabled
            btnStatusReview.isEnabled = enabled
            btnStatusDenied.isEnabled = enabled
            etVerdictReason.isEnabled = enabled
            btnSubmitVerdict.isEnabled = enabled
            btnReportActions.isEnabled = enabled
        }
    }

    // Показ текста в информационном баннере
    private fun showBanner(message: String) {
        binding.tvReportBanner.text = message
        binding.tvReportBanner.isVisible = true
    }

    private data class HttpResult(val httpCode: Int, val body: String?)

    // Выполнение HTTP-запроса с авторизацией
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
}