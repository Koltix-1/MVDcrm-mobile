package com.example.mvdcrm

import android.content.Intent
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.example.mvdcrm.databinding.ActivityAboutBinding
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class AboutActivity : AppCompatActivity() {

    private var _binding: ActivityAboutBinding? = null
    private val binding
        get() = _binding ?: throw IllegalStateException("Binding for ActivityAboutBinding must not be null")

    private var currentVersionTag: String = "v1.0"
    private var versionHistoryArray: JSONArray = JSONArray()

    // Инициализация экрана и отступов
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        _binding = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            view.updatePadding(
                left = maxOf(systemBars.left, cutout.left),
                top = maxOf(systemBars.top, cutout.top),
                right = maxOf(systemBars.right, cutout.right),
                bottom = maxOf(systemBars.bottom, cutout.bottom),
            )
            insets
        }

        binding.tvVersionClickable.text = getString(R.string.about_version_format, currentVersionTag)
        styleFooterButtons()
        setupListeners()
        loadVersionInfo()
    }

    // Очистка ресурсов при закрытии
    override fun onDestroy() {
        clearContentBlur()
        super.onDestroy()
        _binding = null
    }

    // Оформление кнопок подвала
    private fun styleFooterButtons() {
        styleActionButton(
            view = binding.btnFeedback,
            accentColorRes = R.color.accent_primary,
        )
        styleActionButton(
            view = binding.btnPrivacyPolicy,
            accentColorRes = R.color.status_ok,
        )
    }

    // Стиль одной кнопки действия
    private fun styleActionButton(view: TextView, accentColorRes: Int) {
        val cardBg = ContextCompat.getColor(this, R.color.bg_card)
        val accent = ContextCompat.getColor(this, accentColorRes)
        view.setTextColor(ContextCompat.getColor(this, android.R.color.white))
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            setColor(cardBg)
            setStroke(dp(1), Color.argb(145, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }
    }

    // Привязка обработчиков кликов
    private fun setupListeners() {
        with(binding) {
            btnBack.setOnClickListener { finish() }
            btnFeedback.setOnClickListener { showFeedbackModal() }
            btnPrivacyPolicy.setOnClickListener { showPrivacyPolicyModal() }
            tvVersionClickable.setOnClickListener { showVersionHistoryModal() }
        }
    }

    // Загрузка версии и истории
    private fun loadVersionInfo() {
        thread {
            var connection: HttpURLConnection? = null
            try {
                val url = URL(ApiConfig.HOME_ENDPOINT)
                connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5000
                    readTimeout = 5000
                    setRequestProperty("Accept", "application/json")
                }
                if (connection.responseCode in 200..299) {
                    val text = connection.inputStream?.bufferedReader()?.use { it.readText() }
                    if (text != null) {
                        val root = JSONObject(text)
                        val verObj = root.optJSONObject("current_version")
                        val tag = appendMobileSuffix(verObj?.optString("version_tag", "").orEmpty())
                        val hist = root.optJSONArray("version_history") ?: JSONArray()
                        runOnUiThread {
                            if (_binding == null) return@runOnUiThread
                            if (tag.isNotBlank()) {
                                currentVersionTag = tag
                                binding.tvVersionClickable.text =
                                    getString(R.string.about_version_format, currentVersionTag)
                            }
                            versionHistoryArray = hist
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                connection?.disconnect()
            }
        }
    }

    // Добавление суффикса версии
    private fun appendMobileSuffix(tag: String): String {
        val clean = tag.trim()
        if (clean.isEmpty()) return "v1.0-mobile"
        return if (clean.endsWith("-mobile", ignoreCase = true)) clean else "$clean-mobile"
    }

    // Включение блюра фона
    private fun applyContentBlur() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            binding.aboutContentWrapper.apply {
                scaleX = 1.03f
                scaleY = 1.03f
                setRenderEffect(
                    RenderEffect.createBlurEffect(18f, 18f, Shader.TileMode.CLAMP),
                )
            }
        }
    }

    // Снятие блюра фона
    private fun clearContentBlur() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            _binding?.aboutContentWrapper?.apply {
                setRenderEffect(null)
                scaleX = 1f
                scaleY = 1f
            }
        }
    }

    // Контейнер модального окна
    private fun createGlassModalContainer(): LinearLayout {
        val cardBg = ContextCompat.getColor(this, R.color.bg_card)
        val borderColor = Color.argb(120, 99, 102, 241)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.argb(245, Color.red(cardBg), Color.green(cardBg), Color.blue(cardBg)))
                setStroke(dp(1), borderColor)
            }
        }
    }

    // Показ диалога с блюром
    private fun presentBlurredDialog(contentView: View, maxHeightDp: Int? = null): AlertDialog {
        applyContentBlur()
        val dialog = AlertDialog.Builder(this)
            .setView(contentView)
            .create()

        dialog.setOnDismissListener {
            clearContentBlur()
        }

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.75f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setBackgroundBlurRadius(32)
            }
        }
        dialog.show()

        dialog.window?.apply {
            setGravity(Gravity.CENTER)
            val width = (resources.displayMetrics.widthPixels - dp(32)).coerceAtLeast(ViewGroup.LayoutParams.WRAP_CONTENT)
            val height = if (maxHeightDp != null) {
                dp(maxHeightDp).coerceAtMost((resources.displayMetrics.heightPixels * 0.80).toInt())
            } else {
                ViewGroup.LayoutParams.WRAP_CONTENT
            }
            setLayout(width, height)
        }
        return dialog
    }

    // Окно обратной связи
    private fun showFeedbackModal() {
        val container = createGlassModalContainer()

        val titleTv = TextView(this).apply {
            text = getString(R.string.feedback_dialog_title)
            setTextColor(ContextCompat.getColor(this@AboutActivity, R.color.text_primary))
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
        }

        val subtitleTv = TextView(this).apply {
            text = getString(R.string.feedback_dialog_subtitle)
            setTextColor(ContextCompat.getColor(this@AboutActivity, R.color.text_secondary))
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(16))
        }

        val googleBtn = createModalActionRow(
            label = getString(R.string.feedback_google_forms),
            accentColorRes = R.color.accent_primary,
        ).apply {
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(10)
        }

        val yandexBtn = createModalActionRow(
            label = getString(R.string.feedback_yandex_forms),
            accentColorRes = R.color.status_ok,
        ).apply {
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(14)
        }

        val cancelBtn = TextView(this).apply {
            text = getString(R.string.btn_cancel)
            setTextColor(ContextCompat.getColor(this@AboutActivity, android.R.color.white))
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(ContextCompat.getColor(this@AboutActivity, R.color.accent_primary))
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44))
        }

        container.addView(titleTv)
        container.addView(subtitleTv)
        container.addView(googleBtn)
        container.addView(yandexBtn)
        container.addView(cancelBtn)

        val dialog = presentBlurredDialog(container)

        googleBtn.setOnClickListener {
            openExternalUrl("https://forms.gle/QiFyah61ySxb3ArPA")
            dialog.dismiss()
        }
        yandexBtn.setOnClickListener {
            openExternalUrl("https://forms.yandex.ru/cloud/6a3996f9f47e73238f1c7e9e")
            dialog.dismiss()
        }
        cancelBtn.setOnClickListener { dialog.dismiss() }
    }

    // Пункт действия в диалоге
    private fun createModalActionRow(label: String, accentColorRes: Int): TextView {
        val accent = ContextCompat.getColor(this, accentColorRes)
        return TextView(this).apply {
            text = label
            setTextColor(ContextCompat.getColor(this@AboutActivity, android.R.color.white))
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.argb(30, Color.red(accent), Color.green(accent), Color.blue(accent)))
                setStroke(dp(1), Color.argb(130, Color.red(accent), Color.green(accent), Color.blue(accent)))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
    }

    // Окно политики конфиденциальности
    private fun showPrivacyPolicyModal() {
        val container = createGlassModalContainer()

        val titleTv = TextView(this).apply {
            text = getString(R.string.privacy_policy_title)
            setTextColor(ContextCompat.getColor(this@AboutActivity, R.color.text_primary))
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, dp(12))
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        val bodyTv = TextView(this).apply {
            text = getString(R.string.privacy_policy_body)
            setTextColor(ContextCompat.getColor(this@AboutActivity, R.color.text_secondary))
            textSize = 13f
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        scroll.addView(bodyTv)

        val okBtn = TextView(this).apply {
            text = getString(R.string.btn_understood)
            setTextColor(ContextCompat.getColor(this@AboutActivity, android.R.color.white))
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(ContextCompat.getColor(this@AboutActivity, R.color.accent_primary))
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply {
                topMargin = dp(14)
            }
        }

        container.addView(titleTv)
        container.addView(scroll)
        container.addView(okBtn)

        val dialog = presentBlurredDialog(container, maxHeightDp = 520)
        okBtn.setOnClickListener { dialog.dismiss() }
    }

    // Окно истории версий
    private fun showVersionHistoryModal() {
        val container = createGlassModalContainer()
        val indigoColor = ContextCompat.getColor(this, R.color.accent_primary)
        val lineColor = Color.argb(120, 100, 116, 139)

        val titleTv = TextView(this).apply {
            text = getString(R.string.version_history_title)
            setTextColor(ContextCompat.getColor(this@AboutActivity, android.R.color.white))
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, dp(16))
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        val listLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        if (versionHistoryArray.length() > 0) {
            for (i in 0 until versionHistoryArray.length()) {
                val item = versionHistoryArray.optJSONObject(i) ?: continue
                val tag = appendMobileSuffix(item.optString("version_tag", ""))
                val date = item.optString("created_at", "")
                val title = item.optString("title", "")
                val desc = item.optString("description", "")

                val entryRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (i < versionHistoryArray.length() - 1) {
                            bottomMargin = dp(20)
                        }
                    }
                }

                val railColumn = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(dp(18), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                        rightMargin = dp(10)
                    }
                }

                val dot = View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(indigoColor)
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply {
                        topMargin = dp(3)
                    }
                }

                val verticalLine = View(this).apply {
                    setBackgroundColor(lineColor)
                    layoutParams = LinearLayout.LayoutParams(dp(1), 0, 1f).apply {
                        topMargin = dp(4)
                    }
                }

                railColumn.addView(dot)
                if (i < versionHistoryArray.length() - 1) {
                    railColumn.addView(verticalLine)
                }

                val contentColumn = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }

                val headerLine = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }

                val tagTv = TextView(this).apply {
                    text = tag
                    setTextColor(ContextCompat.getColor(this@AboutActivity, android.R.color.white))
                    textSize = 13f
                    setTypeface(typeface, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }

                val dateTv = TextView(this).apply {
                    text = date
                    setTextColor(ContextCompat.getColor(this@AboutActivity, R.color.text_secondary))
                    textSize = 11f
                }

                headerLine.addView(tagTv)
                headerLine.addView(dateTv)

                val titleItemTv = TextView(this).apply {
                    text = title
                    setTextColor(indigoColor)
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(0, dp(3), 0, dp(2))
                }

                val descTv = TextView(this).apply {
                    text = desc
                    setTextColor(ContextCompat.getColor(this@AboutActivity, R.color.text_secondary))
                    textSize = 12f
                    setLineSpacing(dp(2).toFloat(), 1f)
                }

                contentColumn.addView(headerLine)
                contentColumn.addView(titleItemTv)
                contentColumn.addView(descTv)

                entryRow.addView(railColumn)
                entryRow.addView(contentColumn)
                listLayout.addView(entryRow)
            }
        } else {
            val fallbackTv = TextView(this).apply {
                text = getString(R.string.about_version_format, currentVersionTag)
                setTextColor(ContextCompat.getColor(this@AboutActivity, R.color.text_secondary))
                textSize = 13f
            }
            listLayout.addView(fallbackTv)
        }

        scroll.addView(listLayout)

        val closeBtn = TextView(this).apply {
            text = getString(R.string.btn_close)
            setTextColor(ContextCompat.getColor(this@AboutActivity, android.R.color.white))
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(ContextCompat.getColor(this@AboutActivity, R.color.bg_main))
                setStroke(dp(1), Color.argb(90, 255, 255, 255))
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply {
                topMargin = dp(14)
            }
        }

        container.addView(titleTv)
        container.addView(scroll)
        container.addView(closeBtn)

        val dialog = presentBlurredDialog(container, maxHeightDp = 540)
        closeBtn.setOnClickListener { dialog.dismiss() }
    }

    // Открытие внешней ссылки
    private fun openExternalUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
        }
    }

    // Перевод dp в пиксели
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}