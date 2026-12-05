/*
 * Copyright © 2017-2025 WireGuard LLC. All Rights Reserved.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.activity

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.journeyapps.barcodescanner.CaptureActivity
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.wireguard.android.R

/**
 * 自定义扫码 Activity：沉浸式全透明状态栏/导航栏，返回键在左，
 * 命令提示文案上移避让手势导航条。
 */
class ScanCaptureActivity : CaptureActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 相机预览铺满全屏，状态栏与导航栏透明（API 35 强制 edge-to-edge 也保持一致）
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
        }
    }

    override fun initializeContent(): DecoratedBarcodeView {
        setContentView(R.layout.scan_capture_activity)
        // 顶部栏适配状态栏高度：整体高度 = 状态栏 + 56dp，标题与返回键不会被压缩
        findViewById<View>(R.id.scan_header)?.let { header ->
            val baseHeight = header.layoutParams.height
            ViewCompat.setOnApplyWindowInsetsListener(header) { v, insets ->
                val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
                v.updatePadding(top = top)
                if (top > 0 && baseHeight > 0 && v.layoutParams.height != top + baseHeight) {
                    v.layoutParams.height = top + baseHeight
                    v.requestLayout()
                }
                insets
            }
        }
        findViewById<View>(R.id.back_button).setOnClickListener { finish() }

        // zxing 的提示文案（zxing_status_view）在 library 内部布局中，
        // getIdentifier 传 library 包名恒为 0（资源已合并进 app），改为递归查找后上移
        val barcodeView = findViewById<DecoratedBarcodeView>(R.id.zxing_barcode_scanner)
        // 在原有 24dp 基础上再精确上移 88px
        findStatusView(barcodeView)?.translationY = -24f * resources.displayMetrics.density - 88f
        return barcodeView
    }

    private fun findStatusView(root: View?): TextView? {
        if (root == null) return null
        if (root is TextView && root.id != View.NO_ID) {
            val name = runCatching { resources.getResourceEntryName(root.id) }.getOrNull()
            if (name == "zxing_status_view") return root
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findStatusView(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }
}
