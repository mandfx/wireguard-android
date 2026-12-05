/*
 * Copyright © 2017-2025 WireGuard LLC. All Rights Reserved.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.fragment

import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Resources
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.animation.Animation
import android.view.animation.AnimationUtils
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ActionMode
import androidx.core.content.ContextCompat
import androidx.databinding.Observable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.snackbar.Snackbar
import com.google.zxing.qrcode.QRCodeReader
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.wireguard.android.Application
import com.wireguard.android.BR
import com.wireguard.android.R
import com.wireguard.android.activity.ScanCaptureActivity
import com.wireguard.android.activity.TunnelCreatorActivity
import com.wireguard.android.backend.Tunnel.State
import com.wireguard.android.backend.WgQuickBackend
import com.wireguard.android.databinding.ObservableKeyedRecyclerViewAdapter.RowConfigurationHandler
import com.wireguard.android.databinding.TunnelListFragmentBinding
import com.wireguard.android.databinding.TunnelListItemBinding
import com.wireguard.android.model.ObservableTunnel
import com.wireguard.android.updater.SnackbarUpdateShower
import com.wireguard.android.util.ErrorMessages
import com.wireguard.android.util.QrCodeFromFileScanner
import com.wireguard.android.util.TunnelImporter
import com.wireguard.android.widget.MultiselectableRelativeLayout
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Fragment containing a list of known WireGuard tunnels. It allows creating and deleting tunnels.
 */
class TunnelListFragment : BaseFragment() {
    private val actionModeListener = ActionModeListener()
    private var actionMode: ActionMode? = null
    private var backPressedCallback: OnBackPressedCallback? = null
    private var binding: TunnelListFragmentBinding? = null
    private val tunnelFileImportResultLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { data ->
        if (data == null) return@registerForActivityResult
        val activity = activity ?: return@registerForActivityResult
        val contentResolver = activity.contentResolver ?: return@registerForActivityResult
        activity.lifecycleScope.launch {
            if (QrCodeFromFileScanner.validContentType(contentResolver, data)) {
                try {
                    val qrCodeFromFileScanner = QrCodeFromFileScanner(contentResolver, QRCodeReader())
                    val result = qrCodeFromFileScanner.scan(data)
                    TunnelImporter.importTunnel(parentFragmentManager, result.text) { showSnackbar(it) }
                } catch (e: Exception) {
                    val error = ErrorMessages[e]
                    val message = Application.get().resources.getString(R.string.import_error, error)
                    Log.e(TAG, message, e)
                    showSnackbar(message)
                }
            } else {
                TunnelImporter.importTunnel(contentResolver, data) { showSnackbar(it) }
            }
        }
    }

    private val qrImportResultLauncher = registerForActivityResult(ScanContract()) { result ->
        val qrCode = result.contents
        val activity = activity
        if (qrCode != null && activity != null) {
            activity.lifecycleScope.launch { TunnelImporter.importTunnel(parentFragmentManager, qrCode) { showSnackbar(it) } }
        }
    }

    private val snackbarUpdateShower = SnackbarUpdateShower(this)

    // 英雄卡状态观察：lastUsedTunnel 变化（隧道启停）触发刷新
    private val heroUpdateCallback = object : Observable.OnPropertyChangedCallback() {
        override fun onPropertyChanged(sender: Observable?, propertyId: Int) {
            if (propertyId == BR.lastUsedTunnel || propertyId == 0)
                lifecycleScope.launch { updateHero() }
        }
    }

    // 每个隧道的 state 变化回调（隧道对象为单例，Map 去重防止重复注册）
    private val tunnelStateCallbacks = mutableMapOf<ObservableTunnel, Observable.OnPropertyChangedCallback>()

    // 英雄卡视觉状态缓存：只有真正变化时才重设背景/图标/颜色，
    // 避免每秒轮询 new ColorStateList / new Drawable 导致整卡重绘闪烁
    private var lastHeroVisualKey: String? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (savedInstanceState != null) {
            val checkedItems = savedInstanceState.getIntegerArrayList(CHECKED_ITEMS)
            if (checkedItems != null) {
                for (i in checkedItems) actionModeListener.setItemChecked(i, true)
            }
        }
        Application.getTunnelManager().addOnPropertyChangedCallback(heroUpdateCallback)
        // 首帧只做一次完整状态刷新
        viewLifecycleOwner.lifecycleScope.launch { updateHero() }
        // 每秒只刷新流量数字，不再重设英雄卡的背景/图标/颜色，避免周期性重绘闪烁
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    updateStatsText()
                    delay(1000)
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        super.onCreateView(inflater, container, savedInstanceState)
        binding = TunnelListFragmentBinding.inflate(inflater, container, false)
        val bottomSheet = AddTunnelsSheet()
        binding?.apply {
            createFab.setOnClickListener {
                if (childFragmentManager.findFragmentByTag("BOTTOM_SHEET") != null)
                    return@setOnClickListener
                childFragmentManager.setFragmentResultListener(AddTunnelsSheet.REQUEST_KEY_NEW_TUNNEL, viewLifecycleOwner) { _, bundle ->
                    when (bundle.getString(AddTunnelsSheet.REQUEST_METHOD)) {
                        AddTunnelsSheet.REQUEST_CREATE -> {
                            startActivity(Intent(requireActivity(), TunnelCreatorActivity::class.java))
                        }

                        AddTunnelsSheet.REQUEST_IMPORT -> {
                            tunnelFileImportResultLauncher.launch("*/*")
                        }

                        AddTunnelsSheet.REQUEST_SCAN -> {
                            qrImportResultLauncher.launch(
                                ScanOptions()
                                    .setOrientationLocked(false)
                                    .setBeepEnabled(false)
                                    .setCaptureActivity(ScanCaptureActivity::class.java)
                                    .setPrompt(getString(R.string.qr_code_hint))
                            )
                        }
                    }
                }
                bottomSheet.showNow(childFragmentManager, "BOTTOM_SHEET")
            }
            executePendingBindings()
            snackbarUpdateShower.attach(mainContainer, createFab)
        }
        backPressedCallback = requireActivity().onBackPressedDispatcher.addCallback(this) { actionMode?.finish() }
        backPressedCallback?.isEnabled = false

        return binding?.root
    }

    override fun onDestroyView() {
        Application.getTunnelManager().removeOnPropertyChangedCallback(heroUpdateCallback)
        for ((tunnel, callback) in tunnelStateCallbacks) tunnel.removeOnPropertyChangedCallback(callback)
        tunnelStateCallbacks.clear()
        lastHeroVisualKey = null
        binding = null
        super.onDestroyView()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putIntegerArrayList(CHECKED_ITEMS, actionModeListener.getCheckedItems())
    }

    override fun onSelectedTunnelChanged(oldTunnel: ObservableTunnel?, newTunnel: ObservableTunnel?) {
        binding ?: return
        lifecycleScope.launch {
            val tunnels = Application.getTunnelManager().getTunnels()
            if (newTunnel != null) viewForTunnel(newTunnel, tunnels)?.setSingleSelected(true)
            if (oldTunnel != null) viewForTunnel(oldTunnel, tunnels)?.setSingleSelected(false)
        }
    }

    private fun onTunnelDeletionFinished(count: Int, throwable: Throwable?) {
        val message: String
        val ctx = activity ?: Application.get()
        if (throwable == null) {
            message = ctx.resources.getQuantityString(R.plurals.delete_success, count, count)
        } else {
            val error = ErrorMessages[throwable]
            message = ctx.resources.getQuantityString(R.plurals.delete_error, count, count, error)
            Log.e(TAG, message, throwable)
        }
        showSnackbar(message)
    }

    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        super.onViewStateRestored(savedInstanceState)
        binding ?: return
        binding!!.fragment = this
        lifecycleScope.launch {
            binding!!.tunnels = Application.getTunnelManager().getTunnels()
            // 数据就绪后再放开可见性，避免进入主页瞬间闪现空隧道卡片/占位图。
            // 不要在这里 executePendingBindings()：若 getTunnels() 未挂起，会抢在
            // rowConfigurationHandler 赋值前完成绑定，导致列表项点击/开关回调丢失。
            binding!!.tunnelsLoaded = true
        }
        binding!!.rowConfigurationHandler = object : RowConfigurationHandler<TunnelListItemBinding, ObservableTunnel> {
            override fun onConfigureRow(binding: TunnelListItemBinding, item: ObservableTunnel, position: Int) {
                binding.fragment = this@TunnelListFragment
                binding.root.setOnClickListener {
                    if (actionMode == null) {
                        selectedTunnel = item
                    } else {
                        actionModeListener.toggleItemChecked(position)
                    }
                }
                binding.root.setOnLongClickListener {
                    actionModeListener.toggleItemChecked(position)
                    true
                }
                if (actionMode != null)
                    (binding.root as MultiselectableRelativeLayout).setMultiSelected(actionModeListener.checkedItems.contains(position))
                else
                    (binding.root as MultiselectableRelativeLayout).setSingleSelected(selectedTunnel == item)
                tunnelStateCallbacks.getOrPut(item) {
                    object : Observable.OnPropertyChangedCallback() {
                        override fun onPropertyChanged(sender: Observable?, propertyId: Int) {
                            if (propertyId == BR.state || propertyId == 0)
                                lifecycleScope.launch { updateHero() }
                        }
                    }.also { item.addOnPropertyChangedCallback(it) }
                }
            }
        }
    }

    private fun showSnackbar(message: CharSequence) {
        val binding = binding
        if (binding != null)
            Snackbar.make(binding.mainContainer, message, Snackbar.LENGTH_LONG)
                .setAnchorView(binding.createFab)
                .show()
        else
            Toast.makeText(activity ?: Application.get(), message, Toast.LENGTH_SHORT).show()
    }

    private fun viewForTunnel(tunnel: ObservableTunnel, tunnels: List<*>): MultiselectableRelativeLayout? {
        return binding?.tunnelList?.findViewHolderForAdapterPosition(tunnels.indexOf(tunnel))?.itemView as? MultiselectableRelativeLayout
    }

    private suspend fun updateHero() {
        val b = binding ?: return
        val ctx = b.root.context
        val manager = Application.getTunnelManager()
        val tunnels = manager.getTunnels()
        val lastUsed = manager.lastUsedTunnel
        val connected = lastUsed != null && lastUsed.state == State.UP
        val empty = tunnels.isEmpty()
        val isKernel = Application.getBackend() is WgQuickBackend

        // 视觉状态不变时完全跳过背景/图标/颜色的重设。
        // 之前每秒 new ColorStateList + new Drawable 会让整张卡片反复重绘，
        // 这正是“切换时卡片闪一下”和轻微卡顿的来源。
        val visualKey = "$connected|$empty|$isKernel|${lastUsed?.name ?: ""}"
        if (visualKey != lastHeroVisualKey) {
            lastHeroVisualKey = visualKey
            b.heroSection.visibility = if (empty) View.GONE else View.VISIBLE
            b.heroSection.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, if (connected) R.color.wg_hero_on_bg else R.color.wg_hero_off_bg))
            // 盾牌 drawable 自身已按主题配色，不设 imageTintList，否则会丢掉镂空细节
            b.heroShield.setImageDrawable(
                ContextCompat.getDrawable(ctx, if (connected) R.drawable.wg_ic_shield_on else R.drawable.wg_ic_shield_off))
            b.heroShield.imageTintList = null
            b.heroTitle.text = getString(if (connected) R.string.hero_connected_title else R.string.hero_disconnected_title)
            b.heroTitle.setTextColor(ContextCompat.getColor(ctx, if (connected) R.color.wg_hero_on_title else R.color.wg_hero_off_title))
            b.heroSubtitle.text = when {
                connected -> getString(R.string.hero_subtitle_connected, lastUsed.name)
                empty -> getString(R.string.hero_subtitle_empty)
                else -> getString(R.string.hero_subtitle_idle)
            }
            b.heroSubtitle.setTextColor(ContextCompat.getColor(ctx, if (connected) R.color.wg_hero_on_sub else R.color.wg_hero_off_sub))
            b.heroTag.text = getString(if (isKernel) R.string.hero_tag_kernel else R.string.hero_tag_go)
            b.heroTag.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, if (connected) R.color.wg_hero_tag_on_bg else R.color.wg_hero_tag_off_bg))
            b.heroTag.setTextColor(ContextCompat.getColor(ctx, if (connected) R.color.wg_hero_tag_on_text else R.color.wg_hero_tag_off_text))
            b.tunnelSectionLabel.visibility = if (empty) View.GONE else View.VISIBLE
        }

        // 上行/下行统计卡常驻显示：有隧道时就一直显示，断开只把数字归零，
        // 不再做淡入淡出/位移切换，彻底消除开关隧道时卡片闪动与加载动画的体验问题。
        val statsVisible = !empty
        if (statsVisible != (b.statsRow.visibility == View.VISIBLE)) {
            b.statsRow.visibility = if (statsVisible) View.VISIBLE else View.GONE
        }
        b.statsRow.alpha = 1f
        b.statsRow.translationY = 0f
        updateStatsText()
    }

    /** 只刷新流量数字，不触碰英雄卡视觉，供每秒轮询调用；断开时归零 */
    private suspend fun updateStatsText() {
        val b = binding ?: return
        val lastUsed = Application.getTunnelManager().lastUsedTunnel
        if (lastUsed == null || lastUsed.state != State.UP) {
            b.statsRx.text = formatBytes(0)
            b.statsTx.text = formatBytes(0)
            return
        }
        try {
            val stats = lastUsed.getStatisticsAsync()
            b.statsRx.text = formatBytes(stats.totalRx())
            b.statsTx.text = formatBytes(stats.totalTx())
        } catch (_: Throwable) {
            b.statsRx.text = formatBytes(0)
            b.statsTx.text = formatBytes(0)
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.1f GB".format(bytes / 1e9)
        bytes >= 1L shl 20 -> "%.1f MB".format(bytes / 1e6)
        bytes >= 1L shl 10 -> "%.1f KB".format(bytes / 1e3)
        else -> "$bytes B"
    }

    private inner class ActionModeListener : ActionMode.Callback {
        val checkedItems: MutableCollection<Int> = HashSet()
        private var resources: Resources? = null

        fun getCheckedItems(): ArrayList<Int> {
            return ArrayList(checkedItems)
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            return when (item.itemId) {
                R.id.menu_action_delete -> {
                    val activity = activity ?: return true
                    val copyCheckedItems = HashSet(checkedItems)
                    binding?.createFab?.apply {
                        visibility = View.VISIBLE
                        scaleX = 1f
                        scaleY = 1f
                    }
                    activity.lifecycleScope.launch {
                        try {
                            val tunnels = Application.getTunnelManager().getTunnels()
                            val tunnelsToDelete = ArrayList<ObservableTunnel>()
                            for (position in copyCheckedItems) tunnelsToDelete.add(tunnels[position])
                            val futures = tunnelsToDelete.map { async(SupervisorJob()) { it.deleteAsync() } }
                            onTunnelDeletionFinished(futures.awaitAll().size, null)
                        } catch (e: Throwable) {
                            onTunnelDeletionFinished(0, e)
                        }
                    }
                    checkedItems.clear()
                    mode.finish()
                    true
                }

                R.id.menu_action_select_all -> {
                    lifecycleScope.launch {
                        val tunnels = Application.getTunnelManager().getTunnels()
                        for (i in 0 until tunnels.size) {
                            setItemChecked(i, true)
                        }
                    }
                    true
                }

                else -> false
            }
        }

        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            actionMode = mode
            backPressedCallback?.isEnabled = true
            if (activity != null) {
                resources = activity!!.resources
            }
            animateFab(binding?.createFab, false)
            mode.menuInflater.inflate(R.menu.tunnel_list_action_mode, menu)
            binding?.tunnelList?.adapter?.notifyDataSetChanged()
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) {
            actionMode = null
            backPressedCallback?.isEnabled = false
            resources = null
            animateFab(binding?.createFab, true)
            checkedItems.clear()
            binding?.tunnelList?.adapter?.notifyDataSetChanged()
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            updateTitle(mode)
            return false
        }

        fun setItemChecked(position: Int, checked: Boolean) {
            if (checked) {
                checkedItems.add(position)
            } else {
                checkedItems.remove(position)
            }
            val adapter = if (binding == null) null else binding!!.tunnelList.adapter
            if (actionMode == null && !checkedItems.isEmpty() && activity != null) {
                (activity as AppCompatActivity).startSupportActionMode(this)
            } else if (actionMode != null && checkedItems.isEmpty()) {
                actionMode!!.finish()
            }
            adapter?.notifyItemChanged(position)
            updateTitle(actionMode)
        }

        fun toggleItemChecked(position: Int) {
            setItemChecked(position, !checkedItems.contains(position))
        }

        private fun updateTitle(mode: ActionMode?) {
            if (mode == null) {
                return
            }
            val count = checkedItems.size
            if (count == 0) {
                mode.title = ""
            } else {
                mode.title = resources!!.getQuantityString(R.plurals.delete_title, count, count)
            }
        }

        private fun animateFab(view: View?, show: Boolean) {
            view ?: return
            val animation = AnimationUtils.loadAnimation(
                context, if (show) R.anim.scale_up else R.anim.scale_down
            )
            animation.setAnimationListener(object : Animation.AnimationListener {
                override fun onAnimationRepeat(animation: Animation?) {
                }

                override fun onAnimationEnd(animation: Animation?) {
                    if (!show) view.visibility = View.GONE
                }

                override fun onAnimationStart(animation: Animation?) {
                    if (show) view.visibility = View.VISIBLE
                }
            })
            view.startAnimation(animation)
        }
    }

    companion object {
        private const val CHECKED_ITEMS = "CHECKED_ITEMS"
        private const val TAG = "WireGuard/TunnelListFragment"
    }
}
