package com.sonytv.ime

import android.graphics.Color
import android.graphics.Typeface
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 大屏极简电视输入法核心服务。
 * 三栏深色大屏布局（借鉴小米搜狗 TV 版）：
 * - 顶部：实时拼音编码与中文候选词条
 * - 左侧：常驻局域网手机扫码跨屏输入卡片
 * - 中间：7 列大屏字母 / 符号键盘
 * - 右侧：数字小键盘与常用控制键
 */
class TvImeService : InputMethodService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var pinyinEngine: PinyinEngine
    private var httpServer: LanHttpServer? = null

    private val composing = StringBuilder()
    private var isChineseMode = true
    private var isSymbolMode = false

    private var tvComposing: TextView? = null
    private var candidateRow: LinearLayout? = null
    private var candidateScroll: HorizontalScrollView? = null
    private var qrImageView: ImageView? = null
    private var tvUrlHint: TextView? = null
    private var middleGridContainer: LinearLayout? = null
    private var btnLangToggle: Button? = null
    private var btnSymbolToggle: Button? = null
    private var firstLetterKey: View? = null

    override fun onCreate() {
        super.onCreate()
        pinyinEngine = PinyinEngine(this)
        httpServer = LanHttpServer(
            port = LanHttpServer.DEFAULT_PORT,
            onCommitText = { text ->
                mainHandler.post { commitRemoteText(text) }
            },
            onAction = { action ->
                mainHandler.post { handleRemoteAction(action) }
            }
        ).also { it.start() }
    }

    override fun onDestroy() {
        httpServer?.stop()
        httpServer = null
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#111827"))
            setPadding(dp(24), dp(12), dp(24), dp(16))
        }

        // 1. 顶部：拼音编码 + 候选词条
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(46)
            ).apply { bottomMargin = dp(8) }
        }

        tvComposing = TextView(this).apply {
            setTextColor(Color.parseColor("#60A5FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), 0, dp(14), 0)
            text = "中文拼音"
        }
        topBar.addView(tvComposing)

        candidateRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        candidateScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            addView(candidateRow)
        }
        topBar.addView(candidateScroll)
        root.addView(topBar)

        // 2. 主体三栏：左侧扫码 + 中间字母 + 右侧数字
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        body.addView(buildQrCard())
        body.addView(buildMiddleKeyboard())
        body.addView(buildRightKeypad())

        root.addView(body)
        refreshQrCode()
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        clearComposing()
        refreshQrCode()
        firstLetterKey?.requestFocus()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        clearComposing()
        super.onFinishInputView(finishingInput)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && composing.isNotEmpty()) {
            deleteOneChar()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun buildQrCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.card_bg)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(dp(186), dp(248)).apply {
                rightMargin = dp(16)
            }
        }

        val title = TextView(this).apply {
            text = "手机扫码输入"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        card.addView(title)

        qrImageView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(146), dp(146)).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        card.addView(qrImageView)

        tvUrlHint = TextView(this).apply {
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            text = "支持打字/粘贴/语音"
        }
        card.addView(tvUrlHint)

        return card
    }

    private fun buildMiddleKeyboard(): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.85f).apply {
                rightMargin = dp(14)
            }
        }
        middleGridContainer = container
        renderMiddleKeys()
        return container
    }

    private fun renderMiddleKeys() {
        val container = middleGridContainer ?: return
        container.removeAllViews()
        firstLetterKey = null

        val rows: List<List<KeySpec>> = if (!isSymbolMode) {
            listOf(
                listOf("A", "B", "C", "D", "E", "F", "G").map { KeySpec(it) } + KeySpec("⌫", isFunc = true, action = "BS"),
                listOf("H", "I", "J", "K", "L", "M", "N").map { KeySpec(it) } + KeySpec("⏎", isFunc = true, action = "ENTER"),
                listOf("O", "P", "Q", "R", "S", "T").map { KeySpec(it) } + listOf(
                    KeySpec("清空", isFunc = true, action = "CLEAR"),
                    KeySpec("收起", isFunc = true, action = "HIDE")
                ),
                listOf(KeySpec(if (isChineseMode) "中/英" else "英/中", isFunc = true, action = "LANG")) +
                    listOf("U", "V", "W", "X", "Y", "Z").map { KeySpec(it) } +
                    listOf(KeySpec("␣", isFunc = true, action = "SPACE"))
            )
        } else {
            listOf(
                listOf("@", ".", "/", ":", "-", "_", "?").map { KeySpec(it) } + KeySpec("⌫", isFunc = true, action = "BS"),
                listOf("!", ",", "。", "，", "；", "：", "、").map { KeySpec(it) } + KeySpec("⏎", isFunc = true, action = "ENTER"),
                listOf("(", ")", "[", "]", "+", "=", "#").map { KeySpec(it) } + KeySpec("清空", isFunc = true, action = "CLEAR"),
                listOf(KeySpec("返回", isFunc = true, action = "SYM")) +
                    listOf("*", "&", "%", "$", "~", "'", "\"").map { KeySpec(it) }
            )
        }

        for ((rIdx, row) in rows.withIndex()) {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(58)
                ).apply {
                    if (rIdx > 0) topMargin = dp(6)
                }
            }
            for ((cIdx, spec) in row.withIndex()) {
                val btn = createKeyButton(spec.label, spec.isFunc) {
                    handleKeyPress(spec)
                }
                if (spec.action == "LANG") btnLangToggle = btn
                if (rIdx == 0 && cIdx == 0) firstLetterKey = btn
                rowLayout.addView(btn)
            }
            container.addView(rowLayout)
        }
    }

    private fun buildRightKeypad(): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
        }

        val rows = listOf(
            listOf(KeySpec("1"), KeySpec("2"), KeySpec("3"), KeySpec("符", isFunc = true, action = "SYM")),
            listOf(KeySpec("4"), KeySpec("5"), KeySpec("6"), KeySpec("@")),
            listOf(KeySpec("7"), KeySpec("8"), KeySpec("9"), KeySpec(".com")),
            listOf(
                KeySpec("←", isFunc = true, action = "LEFT"),
                KeySpec("→", isFunc = true, action = "RIGHT"),
                KeySpec("0"),
                KeySpec("␣", isFunc = true, action = "SPACE")
            )
        )

        for ((rIdx, row) in rows.withIndex()) {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(58)
                ).apply {
                    if (rIdx > 0) topMargin = dp(6)
                }
            }
            for (spec in row) {
                val btn = createKeyButton(spec.label, spec.isFunc) {
                    handleKeyPress(spec)
                }
                if (spec.action == "SYM") btnSymbolToggle = btn
                rowLayout.addView(btn)
            }
            container.addView(rowLayout)
        }
        return container
    }

    private fun createKeyButton(label: String, isFunc: Boolean, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (label.length >= 3) 14f else 18f)
            typeface = Typeface.DEFAULT_BOLD
            setBackgroundResource(if (isFunc) R.drawable.key_func_bg else R.drawable.key_bg)
            isFocusable = true
            isFocusableInTouchMode = true
            setPadding(dp(2), 0, dp(2), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun handleKeyPress(spec: KeySpec) {
        when (spec.action) {
            "BS" -> deleteOneChar()
            "ENTER" -> {
                if (composing.isNotEmpty()) {
                    val topWord = pinyinEngine.query(composing.toString(), 1).firstOrNull() ?: composing.toString()
                    commitWord(topWord)
                } else {
                    performEnterAction()
                }
            }
            "CLEAR" -> {
                clearComposing()
                clearEditorText()
            }
            "HIDE" -> requestHideSelf(0)
            "LANG" -> {
                if (composing.isNotEmpty()) {
                    commitWord(composing.toString())
                }
                isChineseMode = !isChineseMode
                btnLangToggle?.text = if (isChineseMode) "中/英" else "英/中"
                updateTopBar()
            }
            "SYM" -> {
                isSymbolMode = !isSymbolMode
                btnSymbolToggle?.text = if (isSymbolMode) "字母" else "符"
                renderMiddleKeys()
                firstLetterKey?.requestFocus()
            }
            "SPACE" -> {
                if (composing.isNotEmpty()) {
                    val topWord = pinyinEngine.query(composing.toString(), 1).firstOrNull() ?: composing.toString()
                    commitWord(topWord)
                } else {
                    currentInputConnection?.commitText(" ", 1)
                }
            }
            "LEFT" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT)
            "RIGHT" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT)
            else -> {
                val ch = spec.label
                if (isChineseMode && !isSymbolMode && ch.length == 1 && ch[0] in 'A'..'Z') {
                    composing.append(ch[0].lowercaseChar())
                    updateTopBar()
                } else {
                    if (composing.isNotEmpty()) {
                        commitWord(composing.toString())
                    }
                    val out = if (ch.length == 1 && ch[0] in 'A'..'Z') ch.lowercase() else ch
                    currentInputConnection?.commitText(out, 1)
                }
            }
        }
    }

    private fun deleteOneChar() {
        if (composing.isNotEmpty()) {
            composing.deleteCharAt(composing.length - 1)
            updateTopBar()
        } else {
            currentInputConnection?.deleteSurroundingText(1, 0)
        }
    }

    private fun clearComposing() {
        composing.setLength(0)
        updateTopBar()
    }

    private fun commitWord(word: String) {
        currentInputConnection?.commitText(word, 1)
        composing.setLength(0)
        updateTopBar()
    }

    private fun commitRemoteText(text: String) {
        clearComposing()
        currentInputConnection?.commitText(text, 1)
    }

    private fun handleRemoteAction(action: String) {
        when (action) {
            "backspace" -> deleteOneChar()
            "clear" -> {
                clearComposing()
                clearEditorText()
            }
            "enter" -> {
                clearComposing()
                performEnterAction()
            }
            "hide" -> requestHideSelf(0)
        }
    }

    private fun clearEditorText() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(500, 0)?.length ?: 0
        val after = ic.getTextAfterCursor(500, 0)?.length ?: 0
        if (before > 0 || after > 0) {
            ic.deleteSurroundingText(before, after)
        }
    }

    private fun performEnterAction() {
        val ic = currentInputConnection ?: return
        val opts = currentInputEditorInfo?.imeOptions ?: 0
        val actionId = opts and EditorInfo.IME_MASK_ACTION
        if (actionId != EditorInfo.IME_ACTION_NONE && actionId != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(actionId)
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
    }

    private fun updateTopBar() {
        val row = candidateRow ?: return
        row.removeAllViews()

        if (composing.isEmpty()) {
            tvComposing?.text = if (isChineseMode) "中文拼音" else "英文模式"
            val hint = TextView(this).apply {
                text = "方向键输入拼音，向上选词；或直接手机扫码打字/语音上屏"
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            }
            row.addView(hint)
            return
        }

        val py = composing.toString()
        tvComposing?.text = py
        val candidates = pinyinEngine.query(py, 24)
        for (word in candidates) {
            val btn = Button(this).apply {
                text = word
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setBackgroundResource(R.drawable.cand_bg)
                isFocusable = true
                isFocusableInTouchMode = true
                minWidth = dp(48)
                setPadding(dp(14), 0, dp(14), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(38)
                ).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    commitWord(word)
                    firstLetterKey?.requestFocus()
                }
            }
            row.addView(btn)
        }
        candidateScroll?.scrollTo(0, 0)
    }

    private fun refreshQrCode() {
        val ip = QrCodeUtil.getLocalIpAddress()
        val url = "http://$ip:${LanHttpServer.DEFAULT_PORT}"
        tvUrlHint?.text = "$ip:${LanHttpServer.DEFAULT_PORT}"
        qrImageView?.setImageBitmap(QrCodeUtil.generateQrBitmap(url, 260))
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private data class KeySpec(
        val label: String,
        val isFunc: Boolean = false,
        val action: String? = null
    )
}
