/*
 * Copyright © 2013 The Android Open Source Project
 * Copyright © 2017-2025 WireGuard LLC. All Rights Reserved.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.widget

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Parcelable
import android.util.AttributeSet
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.core.content.ContextCompat
import com.wireguard.android.R
import kotlin.math.abs

/**
 * HyperOS 胶囊开关：Canvas 自绘轨道 + 旋钮，尺寸完全可控。
 *
 * 之前用 layer-list selector 作为 button drawable，CompoundButton 会按
 * intrinsic size 给 drawable 设 bounds，oval 被 item inset 区域拉伸，
 * 旋钮显示成"月牙/空心椭圆"。自绘后轨道 54x30dp、旋钮 22dp 实心圆，
 * 两态均与设计稿一致。
 */
class ToggleSwitch @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : AppCompatCheckBox(context, attrs) {
    private var isRestoringState = false
    private var listener: OnBeforeCheckedChangeListener? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val colorOn = ContextCompat.getColor(context, R.color.wg_switch_on)
    private val colorOff = ContextCompat.getColor(context, R.color.wg_switch_off)
    private val argbEvaluator = ArgbEvaluator()

    // 旋钮位置动画进度：0=关（左），1=开（右）。onDraw 用它对旋钮位置与轨道颜色做插值，
    // 恢复开关切换时的滑动过渡，同时保留乐观更新的即时响应。
    private var thumbProgress = if (isChecked) 1f else 0f
    private var thumbAnimator: ValueAnimator? = null

    init {
        // 关掉系统 button drawable，全部由 onDraw 绘制
        setButtonDrawable(null)
        buttonTintList = null
        // 默认是 Borderless 圆形波纹，与 54x30dp 胶囊轨道不匹配；换成同圆角波纹
        background = ContextCompat.getDrawable(context, R.drawable.wg_switch_ripple)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        val w = (TRACK_WIDTH_DP * d + paddingLeft + paddingRight).toInt()
        val h = (TRACK_HEIGHT_DP * d + paddingTop + paddingBottom).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val left = paddingLeft.toFloat()
        val top = paddingTop.toFloat()
        val trackW = TRACK_WIDTH_DP * d
        val trackH = TRACK_HEIGHT_DP * d
        val corner = trackH / 2f
        val thumbR = THUMB_SIZE_DP * d / 2f
        val inset = THUMB_INSET_DP * d

        // 轨道：颜色随进度在关/开色之间平滑过渡
        paint.color = argbEvaluator.evaluate(thumbProgress, colorOff, colorOn) as Int
        canvas.drawRoundRect(left, top, left + trackW, top + trackH, corner, corner, paint)

        // 旋钮：位置随进度在左/右端点之间平滑滑动，垂直居中
        paint.color = Color.WHITE
        val startX = inset + thumbR
        val endX = trackW - inset - thumbR
        val cx = left + startX + (endX - startX) * thumbProgress
        val cy = top + trackH / 2f
        canvas.drawCircle(cx, cy, thumbR, paint)
    }

    /** 把旋钮动画到目标状态；目标未变化时直接跳过，避免无意义重绘 */
    private fun animateThumb(target: Boolean) {
        val to = if (target) 1f else 0f
        if (abs(thumbProgress - to) < 0.001f) {
            thumbProgress = to
            invalidate()
            return
        }
        thumbAnimator?.cancel()
        thumbAnimator = ValueAnimator.ofFloat(thumbProgress, to).apply {
            duration = 220L
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener {
                thumbProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun setChecked(checked: Boolean) {
        if (checked == isChecked) return
        if (isRestoringState || listener == null) {
            super.setChecked(checked)
            animateThumb(checked)
            return
        }
        // 乐观更新：旋钮立即开始滑动动画（220ms），消除等待后端确认的“卡一下”。
        // 若后端失败，BaseFragment 会用 tunnel.onStateChanged(tunnel.state)
        // 触发 DataBinding 重新绑定，经 setCheckedInternal 回滚并滑回真实状态。
        super.setChecked(checked)
        animateThumb(checked)
        listener!!.onBeforeCheckedChanged(this, checked)
    }

    fun setCheckedInternal(checked: Boolean) {
        super.setChecked(checked)
        isEnabled = true
        animateThumb(checked)
    }

    fun setOnBeforeCheckedChangeListener(listener: OnBeforeCheckedChangeListener?) {
        this.listener = listener
    }

    override fun onRestoreInstanceState(state: Parcelable) {
        isRestoringState = true
        super.onRestoreInstanceState(state)
        isRestoringState = false
        // 状态恢复瞬时落到目标位，避免每次重建 Fragment 都播放一次滑动
        thumbAnimator?.cancel()
        thumbProgress = if (isChecked) 1f else 0f
        invalidate()
    }

    override fun onDetachedFromWindow() {
        thumbAnimator?.cancel()
        thumbAnimator = null
        super.onDetachedFromWindow()
    }

    interface OnBeforeCheckedChangeListener {
        fun onBeforeCheckedChanged(toggleSwitch: ToggleSwitch?, checked: Boolean)
    }

    private companion object {
        const val TRACK_WIDTH_DP = 54f
        const val TRACK_HEIGHT_DP = 30f
        const val THUMB_SIZE_DP = 22f
        const val THUMB_INSET_DP = 4f
    }
}
