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
import java.util.Locale

/**
 * 大屏极简电视输入法核心服务（v1.1.0）：
 * - 紧凑 1/3 屏高度布局 + 完整遥控器方向键接管
 * - 离线中文拼音：支持多字连续全拼动态切分 + 首字母简拼联想 + 高频影视/日常词库
 * - 独立「中文符号」与「英文符号」模式，顶部状态栏清晰标识
 * - 原生键盘「语音」按钮：集成 Sherpa-ONNX 离线中英双语流式实时识别
 * - 左侧常驻局域网手机扫码跨屏输入
 */
class TvImeService : InputMethodService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var pinyinEngine: PinyinEngine
    private lateinit var voiceRecognizer: VoiceRecognizer
    private var httpServer: LanHttpServer? = null

    private val composing = StringBuilder()
    private var isChineseMode = Locale.getDefault().language.startsWith("zh")
    private var isSymbolMode = false
    private var isChineseSymbol = Locale.getDefault().language.startsWith("zh")

    // 语音识别实时状态
    private var voiceStatusText: String? = null
    private var voicePartialText: String? = null

    private var tvComposing: TextView? = null
    private var candidateRow: LinearLayout? = null
    private var candidateScroll: HorizontalScrollView? = null
    private var qrImageView: ImageView? = null
    private var tvUrlHint: TextView? = null
    private var middleGridContainer: LinearLayout? = null
    private var rightGridContainer: LinearLayout? = null
    private var btnLangToggle: Button? = null
    private var btnSymbolToggle: Button? = null
    private var btnVoiceKey: Button? = null

    // 统一二维按键网格（4 行 × 12 列：0..7 为中间区，8..11 为右侧数字区）
    private val keyButtons = Array(4) { arrayOfNulls<Button>(12) }
    private val keySpecs = Array(4) { arrayOfNulls<KeySpec>(12) }
    private var curRow = 0
    private var curCol = 0

    // 顶部候选词栏虚拟光标
    private val candButtons = ArrayList<Button>()
    private val candItems = ArrayList<PinyinEngine.Candidate>()
    private var inCandidateBar = false
    private var curCandIndex = 0

    override fun onCreate() {
        super.onCreate()
        pinyinEngine = PinyinEngine(this)
        voiceRecognizer = VoiceRecognizer(this).also { it.preloadAsync() }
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
        voiceRecognizer.release()
        httpServer?.stop()
        httpServer = null
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#EE0F172A"))
            setPadding(dp(56), dp(8), dp(56), dp(12))
        }

        // 1. 顶部紧凑栏：状态/拼音编码 + 候选词条（高 34dp）
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(34)
            ).apply { bottomMargin = dp(6) }
        }

        tvComposing = TextView(this).apply {
            setTextColor(Color.parseColor("#60A5FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), 0, dp(12), 0)
            text = getString(if (isChineseMode) R.string.mode_cn_pinyin else R.string.mode_en)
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

        // 2. 主体三栏：总高约 156dp（4 行 × 36dp + 3 × 4dp 间距）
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
        updateCursorHighlight()
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        stopVoiceIfActive()
        inCandidateBar = false
        curRow = 0
        curCol = 0
        clearComposing()
        refreshQrCode()
        updateCursorHighlight()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        stopVoiceIfActive()
        clearComposing()
        super.onFinishInputView(finishingInput)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isInputViewShown) {
            return super.onKeyDown(keyCode, event)
        }
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                moveUp()
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                moveDown()
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                moveLeft()
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                moveRight()
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                activateCurrent()
                true
            }
            KeyEvent.KEYCODE_DEL -> {
                deleteOneChar()
                true
            }
            KeyEvent.KEYCODE_BACK -> {
                when {
                    voiceRecognizer.isListening() -> stopVoiceIfActive()
                    composing.isNotEmpty() -> deleteOneChar()
                    isSymbolMode -> {
                        isSymbolMode = false
                        btnSymbolToggle?.text = getString(R.string.key_sym)
                        renderMiddleKeys()
                        updateTopBar()
                    }
                    else -> requestHideSelf(0)
                }
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (!isInputViewShown) {
            return super.onKeyUp(keyCode, event)
        }
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_DEL,
            KeyEvent.KEYCODE_BACK -> true
            else -> super.onKeyUp(keyCode, event)
        }
    }

    private fun moveUp() {
        if (inCandidateBar) return
        if (curRow > 0) {
            curRow--
        } else if (candButtons.isNotEmpty()) {
            inCandidateBar = true
            curCandIndex = curCandIndex.coerceIn(0, candButtons.lastIndex)
        }
        updateCursorHighlight()
    }

    private fun moveDown() {
        if (inCandidateBar) {
            inCandidateBar = false
            curRow = 0
        } else if (curRow < 3) {
            curRow++
        }
        updateCursorHighlight()
    }

    private fun moveLeft() {
        if (inCandidateBar) {
            if (curCandIndex > 0) curCandIndex--
        } else {
            curCol = if (curCol > 0) curCol - 1 else 11
        }
        updateCursorHighlight()
    }

    private fun moveRight() {
        if (inCandidateBar) {
            if (curCandIndex < candButtons.lastIndex) curCandIndex++
        } else {
            curCol = if (curCol < 11) curCol + 1 else 0
        }
        updateCursorHighlight()
    }

    private fun activateCurrent() {
        if (inCandidateBar) {
            val item = candItems.getOrNull(curCandIndex) ?: return
            commitCandidate(item)
            return
        }
        val spec = keySpecs[curRow][curCol] ?: return
        handleKeyPress(spec)
    }

    private fun updateCursorHighlight() {
        for (r in 0 until 4) {
            for (c in 0 until 12) {
                keyButtons[r][c]?.isSelected = (!inCandidateBar && r == curRow && c == curCol)
            }
        }
        for (i in candButtons.indices) {
            val selected = (inCandidateBar && i == curCandIndex)
            candButtons[i].isSelected = selected
            if (selected) {
                val target = candButtons[i]
                candidateScroll?.post {
                    val scrollX = (target.left - dp(40)).coerceAtLeast(0)
                    candidateScroll?.smoothScrollTo(scrollX, 0)
                }
            }
        }
    }

    private fun buildQrCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.card_bg)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(132), dp(156)).apply {
                rightMargin = dp(12)
            }
        }

        val title = TextView(this).apply {
            text = getString(R.string.qr_title)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        card.addView(title)

        qrImageView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(98), dp(98)).apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        card.addView(qrImageView)

        tvUrlHint = TextView(this).apply {
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            gravity = Gravity.CENTER
            text = getString(R.string.qr_subtitle)
        }
        card.addView(tvUrlHint)

        return card
    }

    private fun buildMiddleKeyboard(): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2.0f).apply {
                rightMargin = dp(10)
            }
        }
        middleGridContainer = container
        renderMiddleKeys()
        return container
    }

    private fun renderMiddleKeys() {
        val container = middleGridContainer ?: return
        container.removeAllViews()

        val rows: List<List<KeySpec>> = when {
            !isSymbolMode -> listOf(
                listOf("A", "B", "C", "D", "E", "F", "G").map { KeySpec(it) } + KeySpec("⌫", isFunc = true, action = "BS"),
                listOf("H", "I", "J", "K", "L", "M", "N").map { KeySpec(it) } + KeySpec("⏎", isFunc = true, action = "ENTER"),
                listOf("O", "P", "Q", "R", "S", "T").map { KeySpec(it) } + listOf(
                    KeySpec(getString(R.string.key_clear), isFunc = true, action = "CLEAR"),
                    KeySpec(getString(R.string.key_hide), isFunc = true, action = "HIDE")
                ),
                listOf(KeySpec(getString(if (isChineseMode) R.string.key_lang_cn else R.string.key_lang_en), isFunc = true, action = "LANG")) +
                    listOf("U", "V", "W", "X", "Y", "Z").map { KeySpec(it) } +
                    listOf(KeySpec("␣", isFunc = true, action = "SPACE"))
            )
            isChineseSymbol -> listOf(
                listOf("，", "。", "、", "；", "：", "？", "！").map { KeySpec(it) } + KeySpec("⌫", isFunc = true, action = "BS"),
                listOf("“", "”", "‘", "’", "（", "）", "《").map { KeySpec(it) } + KeySpec("⏎", isFunc = true, action = "ENTER"),
                listOf("》", "【", "】", "—", "…", "·", "￥").map { KeySpec(it) } + KeySpec(getString(R.string.key_clear), isFunc = true, action = "CLEAR"),
                listOf(
                    KeySpec(getString(R.string.key_to_en_sym), isFunc = true, action = "SYM_LANG"),
                    KeySpec(getString(R.string.key_back), isFunc = true, action = "SYM")
                ) + listOf("～", "〈", "〉", "「", "」", "␣").map {
                    if (it == "␣") KeySpec("␣", isFunc = true, action = "SPACE") else KeySpec(it)
                }
            )
            else -> listOf(
                listOf(",", ".", "/", ":", ";", "?", "!").map { KeySpec(it) } + KeySpec("⌫", isFunc = true, action = "BS"),
                listOf("@", "-", "_", "(", ")", "[", "]").map { KeySpec(it) } + KeySpec("⏎", isFunc = true, action = "ENTER"),
                listOf("+", "=", "#", "*", "&", "%", "$").map { KeySpec(it) } + KeySpec(getString(R.string.key_clear), isFunc = true, action = "CLEAR"),
                listOf(
                    KeySpec(getString(R.string.key_to_cn_sym), isFunc = true, action = "SYM_LANG"),
                    KeySpec(getString(R.string.key_back), isFunc = true, action = "SYM")
                ) + listOf("~", "'", "\"", "\\", "|", "␣").map {
                    if (it == "␣") KeySpec("␣", isFunc = true, action = "SPACE") else KeySpec(it)
                }
            )
        }

        for ((rIdx, row) in rows.withIndex()) {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(36)
                ).apply {
                    if (rIdx > 0) topMargin = dp(4)
                }
            }
            for ((cIdx, spec) in row.withIndex()) {
                val btn = createKeyButton(spec.label, spec.isFunc) {
                    inCandidateBar = false
                    curRow = rIdx
                    curCol = cIdx
                    updateCursorHighlight()
                    handleKeyPress(spec)
                }
                keyButtons[rIdx][cIdx] = btn
                keySpecs[rIdx][cIdx] = spec
                if (spec.action == "LANG") btnLangToggle = btn
                rowLayout.addView(btn)
            }
            container.addView(rowLayout)
        }
        updateCursorHighlight()
    }

    private fun buildRightKeypad(): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
        }
        rightGridContainer = container

        val rows = listOf(
            listOf(KeySpec("1"), KeySpec("2"), KeySpec("3"), KeySpec(getString(R.string.key_sym), isFunc = true, action = "SYM")),
            listOf(KeySpec("4"), KeySpec("5"), KeySpec("6"), KeySpec("@")),
            listOf(KeySpec("7"), KeySpec("8"), KeySpec("9"), KeySpec(getString(R.string.key_voice), isFunc = true, action = "VOICE")),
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
                    dp(36)
                ).apply {
                    if (rIdx > 0) topMargin = dp(4)
                }
            }
            for ((offset, spec) in row.withIndex()) {
                val cIdx = 8 + offset
                val btn = createKeyButton(spec.label, spec.isFunc) {
                    inCandidateBar = false
                    curRow = rIdx
                    curCol = cIdx
                    updateCursorHighlight()
                    handleKeyPress(spec)
                }
                keyButtons[rIdx][cIdx] = btn
                keySpecs[rIdx][cIdx] = spec
                if (spec.action == "SYM") btnSymbolToggle = btn
                if (spec.action == "VOICE") btnVoiceKey = btn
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (label.length >= 3) 11f else 14f)
            typeface = Typeface.DEFAULT_BOLD
            setBackgroundResource(if (isFunc) R.drawable.key_func_bg else R.drawable.key_bg)
            isFocusable = false
            setPadding(dp(1), 0, dp(1), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun handleKeyPress(spec: KeySpec) {
        when (spec.action) {
            "VOICE" -> toggleVoiceInput()
            "BS" -> deleteOneChar()
            "ENTER" -> {
                if (voiceRecognizer.isListening()) {
                    voiceRecognizer.stop()
                } else if (composing.isNotEmpty()) {
                    val top = pinyinEngine.query(composing.toString(), 1).firstOrNull()
                    if (top != null) commitCandidate(top) else commitFullText(composing.toString())
                } else {
                    performEnterAction()
                }
            }
            "CLEAR" -> {
                stopVoiceIfActive()
                clearComposing()
                clearEditorText()
            }
            "HIDE" -> {
                stopVoiceIfActive()
                requestHideSelf(0)
            }
            "LANG" -> {
                if (composing.isNotEmpty()) {
                    commitFullText(composing.toString())
                }
                isChineseMode = !isChineseMode
                btnLangToggle?.text = getString(if (isChineseMode) R.string.key_lang_cn else R.string.key_lang_en)
                updateTopBar()
            }
            "SYM" -> {
                if (!isSymbolMode) {
                    isChineseSymbol = isChineseMode
                }
                isSymbolMode = !isSymbolMode
                btnSymbolToggle?.text = getString(if (isSymbolMode) R.string.key_abc else R.string.key_sym)
                renderMiddleKeys()
                updateTopBar()
            }
            "SYM_LANG" -> {
                isChineseSymbol = !isChineseSymbol
                renderMiddleKeys()
                updateTopBar()
            }
            "SPACE" -> {
                if (composing.isNotEmpty()) {
                    val top = pinyinEngine.query(composing.toString(), 1).firstOrNull()
                    if (top != null) commitCandidate(top) else commitFullText(composing.toString())
                } else {
                    currentInputConnection?.commitText(" ", 1)
                }
            }
            "LEFT" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT)
            "RIGHT" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT)
            else -> {
                val ch = spec.label
                if (isChineseMode && !isSymbolMode && ch.length == 1 && ch[0] in 'A'..'Z') {
                    voiceStatusText = null
                    voicePartialText = null
                    composing.append(ch[0].lowercaseChar())
                    updateTopBar()
                } else {
                    if (composing.isNotEmpty()) {
                        commitFullText(composing.toString())
                    }
                    val out = if (ch.length == 1 && ch[0] in 'A'..'Z') ch.lowercase() else ch
                    currentInputConnection?.commitText(out, 1)
                }
            }
        }
    }

    private fun toggleVoiceInput() {
        if (voiceRecognizer.isListening()) {
            voiceRecognizer.stop()
            return
        }
        if (composing.isNotEmpty()) {
            commitFullText(composing.toString())
        }
        voiceStatusText = getString(R.string.voice_prompt)
        voicePartialText = ""
        updateVoiceButtonUi(active = true)
        updateTopBar()

        voiceRecognizer.start(
            onPartial = { partial ->
                mainHandler.post {
                    voicePartialText = partial
                    updateTopBar()
                }
            },
            onFinal = { finalText ->
                mainHandler.post {
                    updateVoiceButtonUi(active = false)
                    voicePartialText = null
                    if (finalText.isNotEmpty()) {
                        currentInputConnection?.commitText(finalText, 1)
                        voiceStatusText = getString(R.string.voice_committed, finalText)
                    } else {
                        voiceStatusText = getString(R.string.voice_empty)
                    }
                    updateTopBar()
                }
            },
            onError = { err ->
                mainHandler.post {
                    updateVoiceButtonUi(active = false)
                    voicePartialText = null
                    voiceStatusText = err
                    updateTopBar()
                }
            }
        )
    }

    private fun stopVoiceIfActive() {
        if (voiceRecognizer.isListening()) {
            voiceRecognizer.stop()
        }
        updateVoiceButtonUi(active = false)
        voiceStatusText = null
        voicePartialText = null
    }

    private fun updateVoiceButtonUi(active: Boolean) {
        btnVoiceKey?.apply {
            text = getString(if (active) R.string.key_stop else R.string.key_voice)
            setBackgroundResource(if (active) R.drawable.key_voice_active_bg else R.drawable.key_func_bg)
        }
        updateCursorHighlight()
    }

    private fun deleteOneChar() {
        if (composing.isNotEmpty()) {
            composing.deleteCharAt(composing.length - 1)
            if (composing.isEmpty()) inCandidateBar = false
            updateTopBar()
            updateCursorHighlight()
        } else {
            currentInputConnection?.deleteSurroundingText(1, 0)
        }
    }

    private fun clearComposing() {
        composing.setLength(0)
        inCandidateBar = false
        curCandIndex = 0
        updateTopBar()
    }

    /** 提交候选词并按消费长度裁剪剩余拼音，支持多字连续批量拼字 */
    private fun commitCandidate(item: PinyinEngine.Candidate) {
        currentInputConnection?.commitText(item.text, 1)
        val consumed = item.consumedLen.coerceIn(0, composing.length)
        composing.delete(0, consumed)
        if (composing.isEmpty()) {
            inCandidateBar = false
            curCandIndex = 0
        } else {
            curCandIndex = 0
        }
        updateTopBar()
        updateCursorHighlight()
    }

    private fun commitFullText(text: String) {
        currentInputConnection?.commitText(text, 1)
        composing.setLength(0)
        inCandidateBar = false
        curCandIndex = 0
        updateTopBar()
        updateCursorHighlight()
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
        candButtons.clear()
        candItems.clear()

        // 优先展示实时语音识别状态与结果
        if (voiceRecognizer.isListening()) {
            tvComposing?.text = getString(R.string.voice_listening_badge)
            val live = TextView(this).apply {
                text = if (!voicePartialText.isNullOrEmpty()) voicePartialText else (voiceStatusText ?: getString(R.string.voice_prompt))
                setTextColor(Color.parseColor("#FDE047"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
            }
            row.addView(live)
            return
        }

        if (composing.isEmpty()) {
            tvComposing?.text = getString(
                when {
                    isSymbolMode && isChineseSymbol -> R.string.mode_cn_sym
                    isSymbolMode && !isChineseSymbol -> R.string.mode_en_sym
                    isChineseMode -> R.string.mode_cn_pinyin
                    else -> R.string.mode_en
                }
            )
            val hintText = voiceStatusText ?: getString(
                when {
                    isSymbolMode && isChineseSymbol -> R.string.hint_cn_sym
                    isSymbolMode && !isChineseSymbol -> R.string.hint_en_sym
                    else -> R.string.hint_default
                }
            )
            val hint = TextView(this).apply {
                text = hintText
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            }
            row.addView(hint)
            return
        }

        val py = composing.toString()
        tvComposing?.text = pinyinEngine.formatComposing(py)
        val candidates = pinyinEngine.query(py, 28)
        for (item in candidates) {
            val btn = Button(this).apply {
                text = item.text
                isAllCaps = false
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setBackgroundResource(R.drawable.cand_bg)
                isFocusable = false
                minWidth = dp(40)
                setPadding(dp(10), 0, dp(10), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(30)
                ).apply {
                    marginEnd = dp(6)
                }
                setOnClickListener {
                    commitCandidate(item)
                }
            }
            candButtons.add(btn)
            candItems.add(item)
            row.addView(btn)
        }
        curCandIndex = 0
        candidateScroll?.scrollTo(0, 0)
    }

    private fun refreshQrCode() {
        val ip = QrCodeUtil.getLocalIpAddress()
        val url = "http://$ip:${LanHttpServer.DEFAULT_PORT}"
        tvUrlHint?.text = "$ip:${LanHttpServer.DEFAULT_PORT}"
        qrImageView?.setImageBitmap(QrCodeUtil.generateQrBitmap(url, 220))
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
