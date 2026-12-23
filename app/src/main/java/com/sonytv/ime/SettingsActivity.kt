package com.sonytv.ime

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 电视端引导与状态页：
 * 展示本机局域网扫码地址、启用步骤，并提供一键跳转系统输入法设置入口。
 */
class SettingsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val ip = QrCodeUtil.getLocalIpAddress()
        val url = "http://$ip:${LanHttpServer.DEFAULT_PORT}"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(48, 36, 48, 36)
        }

        val title = TextView(this).apply {
            text = getString(R.string.settings_title)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            typeface = Typeface.DEFAULT_BOLD
        }
        root.addView(title)

        val desc = TextView(this).apply {
            text = getString(R.string.settings_desc, url)
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            setPadding(0, 20, 0, 24)
        }
        root.addView(desc)

        val qr = ImageView(this).apply {
            setImageBitmap(QrCodeUtil.generateQrBitmap(url, 300))
            layoutParams = LinearLayout.LayoutParams(260, 260).apply {
                bottomMargin = 24
            }
        }
        root.addView(qr)

        val btnOpenSettings = Button(this).apply {
            text = getString(R.string.settings_open_btn)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setBackgroundResource(R.drawable.key_bg)
            setPadding(36, 16, 36, 16)
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }
        }
        root.addView(btnOpenSettings)

        setContentView(root)
        btnOpenSettings.requestFocus()
    }
}
