package com.example.slimapp

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class MainActivity : Activity() {

    companion object {
        private const val PREFS_NAME = "interp_calc_prefs"
        private const val KEY_HISTORY = "history_records_v1"
        private const val MAX_HISTORY_COUNT = 30
        private const val EPS = 1e-12
    }

    private enum class ParamKey(val label: String) {
        X0("X0"),
        XC("Xc"),
        X1("X1"),
        Y0("Y0"),
        YC("Yc"),
        Y1("Y1")
    }

    private data class CalcRecord(
        val timestamp: String,
        val solvedKey: String,
        val x0: Double,
        val xc: Double,
        val x1: Double,
        val y0: Double,
        val yc: Double,
        val y1: Double
    )

    private lateinit var inputs: Map<ParamKey, EditText>
    private lateinit var tvStatus: TextView
    private lateinit var tvHistoryHeader: TextView
    private lateinit var tvClearHistory: TextView
    private lateinit var tvEmptyHistory: TextView
    private lateinit var llHistoryContainer: LinearLayout

    private val historyList = mutableListOf<CalcRecord>()
    private var isProgrammaticEdit = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        findViewById<TextView>(R.id.tvAppTitle).text = getString(R.string.app_name)

        inputs = mapOf(
            ParamKey.X0 to findViewById(R.id.etX0),
            ParamKey.XC to findViewById(R.id.etXc),
            ParamKey.X1 to findViewById(R.id.etX1),
            ParamKey.Y0 to findViewById(R.id.etY0),
            ParamKey.YC to findViewById(R.id.etYc),
            ParamKey.Y1 to findViewById(R.id.etY1)
        )

        tvStatus = findViewById(R.id.tvStatus)
        tvHistoryHeader = findViewById(R.id.tvHistoryHeader)
        tvClearHistory = findViewById(R.id.tvClearHistory)
        tvEmptyHistory = findViewById(R.id.tvEmptyHistory)
        llHistoryContainer = findViewById(R.id.llHistoryContainer)

        inputs.values.forEach { editText ->
            editText.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (!isProgrammaticEdit) {
                        resetInputHighlights()
                    }
                }
            })
        }

        findViewById<Button>(R.id.btnCalculate).setOnClickListener {
            performCalculation()
        }

        findViewById<Button>(R.id.btnClear).setOnClickListener {
            clearInputs()
        }

        tvClearHistory.setOnClickListener {
            if (historyList.isNotEmpty()) {
                historyList.clear()
                saveHistory()
                renderHistory()
                showStatus("已清空全部历史记录", isError = false)
            }
        }

        loadHistory()
        renderHistory()
    }

    private fun resetInputHighlights() {
        inputs.values.forEach { et ->
            et.setBackgroundResource(R.drawable.bg_input_normal)
            et.setTypeface(null, Typeface.NORMAL)
            et.setTextColor(Color.parseColor("#0F172A"))
        }
    }

    private fun highlightSolvedInput(key: ParamKey) {
        resetInputHighlights()
        inputs[key]?.apply {
            setBackgroundResource(R.drawable.bg_input_solved)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#065F46"))
        }
    }

    private fun clearInputs() {
        isProgrammaticEdit = true
        inputs.values.forEach { it.setText("") }
        isProgrammaticEdit = false
        resetInputHighlights()
        showStatus("已清空输入框，请填写任意 5 项参数", isError = false)
    }

    private fun performCalculation() {
        val parsed = mutableMapOf<ParamKey, Double>()
        val emptyKeys = mutableListOf<ParamKey>()

        for ((key, editText) in inputs) {
            val raw = editText.text?.toString()?.trim().orEmpty()
            if (raw.isEmpty()) {
                emptyKeys.add(key)
            } else {
                val num = raw.toDoubleOrNull()
                if (num == null || num.isNaN() || num.isInfinite()) {
                    showStatus("参数 ${key.label} 输入的不是有效数字", isError = true)
                    return
                }
                parsed[key] = num
            }
        }

        if (emptyKeys.size != 1) {
            val msg = if (emptyKeys.isEmpty()) {
                "当前 6 项均已填写，请清空需要求解的 1 项后再计算"
            } else {
                "当前仅填写了 ${6 - emptyKeys.size} 项，请补全至 5 项（仅留空 1 项）"
            }
            showStatus(msg, isError = true)
            return
        }

        val targetKey = emptyKeys.first()
        val solvedValue = solveMissing(targetKey, parsed)
        if (solvedValue == null || solvedValue.isNaN() || solvedValue.isInfinite()) {
            return
        }

        val cleanResult = if (abs(solvedValue) < EPS) 0.0 else solvedValue
        parsed[targetKey] = cleanResult

        val formattedResult = formatNumber(cleanResult)
        isProgrammaticEdit = true
        inputs[targetKey]?.setText(formattedResult)
        isProgrammaticEdit = false
        highlightSolvedInput(targetKey)

        showStatus("求解成功：${targetKey.label} = $formattedResult（已存入历史）", isError = false, isSuccess = true)

        val now = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        val record = CalcRecord(
            timestamp = now,
            solvedKey = targetKey.label,
            x0 = parsed.getValue(ParamKey.X0),
            xc = parsed.getValue(ParamKey.XC),
            x1 = parsed.getValue(ParamKey.X1),
            y0 = parsed.getValue(ParamKey.Y0),
            yc = parsed.getValue(ParamKey.YC),
            y1 = parsed.getValue(ParamKey.Y1)
        )
        historyList.add(0, record)
        if (historyList.size > MAX_HISTORY_COUNT) {
            historyList.subList(MAX_HISTORY_COUNT, historyList.size).clear()
        }
        saveHistory()
        renderHistory()
    }

    /**
     * 公式: (Xc - X0) / (X1 - X0) = (Yc - Y0) / (Y1 - Y0)
     */
    private fun solveMissing(target: ParamKey, values: Map<ParamKey, Double>): Double? {
        return when (target) {
            ParamKey.YC -> {
                val x0 = values.getValue(ParamKey.X0)
                val xc = values.getValue(ParamKey.XC)
                val x1 = values.getValue(ParamKey.X1)
                val y0 = values.getValue(ParamKey.Y0)
                val y1 = values.getValue(ParamKey.Y1)
                val dx = x1 - x0
                if (abs(dx) < EPS) {
                    showStatus("无法求解 Yc：X1 - X0 不能为 0", isError = true)
                    return null
                }
                y0 + (xc - x0) * (y1 - y0) / dx
            }

            ParamKey.XC -> {
                val x0 = values.getValue(ParamKey.X0)
                val x1 = values.getValue(ParamKey.X1)
                val y0 = values.getValue(ParamKey.Y0)
                val yc = values.getValue(ParamKey.YC)
                val y1 = values.getValue(ParamKey.Y1)
                val dy = y1 - y0
                if (abs(dy) < EPS) {
                    showStatus("无法求解 Xc：Y1 - Y0 不能为 0", isError = true)
                    return null
                }
                x0 + (yc - y0) * (x1 - x0) / dy
            }

            ParamKey.X1 -> {
                val x0 = values.getValue(ParamKey.X0)
                val xc = values.getValue(ParamKey.XC)
                val y0 = values.getValue(ParamKey.Y0)
                val yc = values.getValue(ParamKey.YC)
                val y1 = values.getValue(ParamKey.Y1)
                val numY = yc - y0
                if (abs(numY) < EPS) {
                    showStatus("无法求解 X1：Yc - Y0 为 0 时比例恒为 0，X1 可为任意非 X0 值", isError = true)
                    return null
                }
                x0 + (xc - x0) * (y1 - y0) / numY
            }

            ParamKey.Y1 -> {
                val x0 = values.getValue(ParamKey.X0)
                val xc = values.getValue(ParamKey.XC)
                val x1 = values.getValue(ParamKey.X1)
                val y0 = values.getValue(ParamKey.Y0)
                val yc = values.getValue(ParamKey.YC)
                val numX = xc - x0
                if (abs(numX) < EPS) {
                    showStatus("无法求解 Y1：Xc - X0 为 0 时比例恒为 0，Y1 可为任意非 Y0 值", isError = true)
                    return null
                }
                y0 + (yc - y0) * (x1 - x0) / numX
            }

            ParamKey.X0 -> {
                // (Xc - X0) * (Y1 - Y0) = (Yc - Y0) * (X1 - X0)
                // Xc*(Y1 - Y0) - Yc*X1 + Y0*X1 = X0 * ((Y1 - Y0) - (Yc - Y0)) = X0 * (Y1 - Yc)
                val xc = values.getValue(ParamKey.XC)
                val x1 = values.getValue(ParamKey.X1)
                val y0 = values.getValue(ParamKey.Y0)
                val yc = values.getValue(ParamKey.YC)
                val y1 = values.getValue(ParamKey.Y1)
                val denom = y1 - yc
                if (abs(denom) < EPS) {
                    showStatus("无法求解 X0：Y1 - Yc 不能为 0", isError = true)
                    return null
                }
                (xc * (y1 - y0) - x1 * (yc - y0)) / denom
            }

            ParamKey.Y0 -> {
                // Yc*(X1 - X0) - Xc*Y1 + X0*Y1 = Y0 * (X1 - Xc)
                val x0 = values.getValue(ParamKey.X0)
                val xc = values.getValue(ParamKey.XC)
                val x1 = values.getValue(ParamKey.X1)
                val yc = values.getValue(ParamKey.YC)
                val y1 = values.getValue(ParamKey.Y1)
                val denom = x1 - xc
                if (abs(denom) < EPS) {
                    showStatus("无法求解 Y0：X1 - Xc 不能为 0", isError = true)
                    return null
                }
                (yc * (x1 - x0) - y1 * (xc - x0)) / denom
            }
        }
    }

    private fun showStatus(message: String, isError: Boolean, isSuccess: Boolean = false) {
        tvStatus.text = message
        when {
            isError -> {
                tvStatus.setBackgroundColor(Color.parseColor("#FEF2F2"))
                tvStatus.setTextColor(Color.parseColor("#B91C1C"))
            }
            isSuccess -> {
                tvStatus.setBackgroundColor(Color.parseColor("#ECFDF5"))
                tvStatus.setTextColor(Color.parseColor("#065F46"))
            }
            else -> {
                tvStatus.setBackgroundColor(Color.parseColor("#F8FAFC"))
                tvStatus.setTextColor(Color.parseColor("#475569"))
            }
        }
    }

    private fun formatNumber(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return value.toString()
        val clean = if (abs(value) < EPS) 0.0 else value
        return try {
            BigDecimal.valueOf(clean)
                .setScale(8, RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString()
        } catch (_: Exception) {
            clean.toString()
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density + 0.5f).toInt()
    }

    private fun renderHistory() {
        tvHistoryHeader.text = "历史记录（${historyList.size}/$MAX_HISTORY_COUNT）"
        tvClearHistory.visibility = if (historyList.isEmpty()) View.GONE else View.VISIBLE
        tvEmptyHistory.visibility = if (historyList.isEmpty()) View.VISIBLE else View.GONE

        llHistoryContainer.removeAllViews()

        historyList.forEachIndexed { index, item ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_history_item)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                if (index > 0) lp.topMargin = dp(8)
                layoutParams = lp
                setOnClickListener {
                    applyRecordToInputs(item)
                }
            }

            // 顶部行：序号 + 求解标签 + 时间 + 删除按钮
            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val solvedValueStr = when (item.solvedKey) {
                "X0" -> formatNumber(item.x0)
                "Xc" -> formatNumber(item.xc)
                "X1" -> formatNumber(item.x1)
                "Y0" -> formatNumber(item.y0)
                "Yc" -> formatNumber(item.yc)
                "Y1" -> formatNumber(item.y1)
                else -> ""
            }

            val tvBadge = TextView(this).apply {
                text = "#${index + 1}  求 ${item.solvedKey} = $solvedValueStr"
                setTextColor(Color.parseColor("#047857"))
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val tvTime = TextView(this).apply {
                text = item.timestamp
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 11f
                setPadding(0, 0, dp(10), 0)
            }

            val tvDelete = TextView(this).apply {
                text = "删除"
                setTextColor(Color.parseColor("#EF4444"))
                textSize = 12f
                setPadding(dp(6), dp(2), dp(2), dp(2))
                setOnClickListener {
                    if (index in historyList.indices) {
                        historyList.removeAt(index)
                        saveHistory()
                        renderHistory()
                    }
                }
            }

            topRow.addView(tvBadge)
            topRow.addView(tvTime)
            topRow.addView(tvDelete)

            // X 组与 Y 组数值明细
            val tvXLine = TextView(this).apply {
                text = "X:  X0=${formatNumber(item.x0)}   Xc=${formatNumber(item.xc)}   X1=${formatNumber(item.x1)}"
                setTextColor(Color.parseColor("#334155"))
                textSize = 12.5f
                setPadding(0, dp(5), 0, 0)
            }

            val tvYLine = TextView(this).apply {
                text = "Y:  Y0=${formatNumber(item.y0)}   Yc=${formatNumber(item.yc)}   Y1=${formatNumber(item.y1)}"
                setTextColor(Color.parseColor("#334155"))
                textSize = 12.5f
                setPadding(0, dp(2), 0, 0)
            }

            card.addView(topRow)
            card.addView(tvXLine)
            card.addView(tvYLine)
            llHistoryContainer.addView(card)
        }
    }

    private fun applyRecordToInputs(item: CalcRecord) {
        isProgrammaticEdit = true
        inputs[ParamKey.X0]?.setText(formatNumber(item.x0))
        inputs[ParamKey.XC]?.setText(formatNumber(item.xc))
        inputs[ParamKey.X1]?.setText(formatNumber(item.x1))
        inputs[ParamKey.Y0]?.setText(formatNumber(item.y0))
        inputs[ParamKey.YC]?.setText(formatNumber(item.yc))
        inputs[ParamKey.Y1]?.setText(formatNumber(item.y1))
        isProgrammaticEdit = false

        val solvedEnum = ParamKey.entries.find { it.label == item.solvedKey }
        if (solvedEnum != null) {
            highlightSolvedInput(solvedEnum)
        } else {
            resetInputHighlights()
        }
        showStatus("已回填历史记录（原求解项：${item.solvedKey}）", isError = false)
    }

    private fun saveHistory() {
        val array = JSONArray()
        for (item in historyList) {
            val obj = JSONObject().apply {
                put("t", item.timestamp)
                put("k", item.solvedKey)
                put("x0", item.x0)
                put("xc", item.xc)
                put("x1", item.x1)
                put("y0", item.y0)
                put("yc", item.yc)
                put("y1", item.y1)
            }
            array.put(obj)
        }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HISTORY, array.toString())
            .apply()
    }

    private fun loadHistory() {
        historyList.clear()
        val raw = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_HISTORY, null) ?: return
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                historyList.add(
                    CalcRecord(
                        timestamp = obj.optString("t", ""),
                        solvedKey = obj.optString("k", ""),
                        x0 = obj.getDouble("x0"),
                        xc = obj.getDouble("xc"),
                        x1 = obj.getDouble("x1"),
                        y0 = obj.getDouble("y0"),
                        yc = obj.getDouble("yc"),
                        y1 = obj.getDouble("y1")
                    )
                )
            }
        } catch (_: Exception) {
            historyList.clear()
        }
    }
}
