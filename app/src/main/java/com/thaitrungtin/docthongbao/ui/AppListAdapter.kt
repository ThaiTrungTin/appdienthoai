package com.thaitrungtin.docthongbao.ui

import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.thaitrungtin.docthongbao.R
import com.thaitrungtin.docthongbao.core.AutoDismissEvaluator
import com.thaitrungtin.docthongbao.core.NetBlockItemState
import com.thaitrungtin.docthongbao.core.NetBlockPolicy
import com.thaitrungtin.docthongbao.data.AppConditionOverrides
import com.thaitrungtin.docthongbao.data.AppPriority
import com.thaitrungtin.docthongbao.data.ImportantReadMode
import com.thaitrungtin.docthongbao.data.ScreenCondition
import com.thaitrungtin.docthongbao.data.TriStateOverride
import java.util.concurrent.ExecutorService

data class AppRowItem(
    val packageName: String,
    val rawName: String,
    val spokenName: String,
    val customAlias: String?,
    val effectivePriority: AppPriority,
    val readModeOverride: ImportantReadMode?,
    val conditionOverrides: AppConditionOverrides,
    val isBankApp: Boolean,
    val bankSectionEnabled: Boolean,
    val hasExplicitRule: Boolean,
    val isSystem: Boolean,
    val isNetBlocked: Boolean = false,
    val isNetPinned: Boolean = false,
    val isNetBlockProtected: Boolean = false,
    val isNetBlockVpnActive: Boolean = false,
    val showPinControl: Boolean = false,
    val autoDismissOverride: Int? = null,
    val autoDismissOnlyUnlockedOverride: TriStateOverride = TriStateOverride.INHERIT
)

class AppListAdapter(
    private val packageManager: PackageManager,
    private val iconExecutor: ExecutorService,
    private val onPriorityChanged: (AppRowItem, AppPriority) -> Unit,
    private val onAliasClicked: (AppRowItem) -> Unit,
    private val onNetBlockToggled: (AppRowItem) -> Unit,
    private val onNetPinToggled: (AppRowItem) -> Unit
) : ListAdapter<AppRowItem, AppListAdapter.AppViewHolder>(DIFF_CALLBACK) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val iconCache = LruCache<String, Drawable>(120)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app_row, parent, false)
        return AppViewHolder(view)
    }

    override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class AppViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivIcon: ImageView = itemView.findViewById(R.id.ivAppIcon)
        private val nameContainer: View = itemView.findViewById(R.id.appNameContainer)
        private val tvName: TextView = itemView.findViewById(R.id.tvAppName)
        private val tvSub: TextView = itemView.findViewById(R.id.tvAppSub)
        private val btnPin: ImageView = itemView.findViewById(R.id.btnAppPin)
        private val btnNetBlock: ImageView = itemView.findViewById(R.id.btnAppNetBlock)
        private val prioritySegmentGroup: View = itemView.findViewById(R.id.prioritySegmentGroup)
        private val segMuted: TextView = itemView.findViewById(R.id.segMuted)
        private val segNormal: TextView = itemView.findViewById(R.id.segNormal)
        private val segImportant: TextView = itemView.findViewById(R.id.segImportant)

        private var boundPackage: String? = null

        fun bind(item: AppRowItem) {
            boundPackage = item.packageName
            tvName.text = item.spokenName

            val modeBadge = if (item.effectivePriority != AppPriority.IMPORTANT) {
                null
            } else {
                when (item.readModeOverride) {
                    ImportantReadMode.BANK_AMOUNT_ONLY -> "Chỉ số tiền"
                    ImportantReadMode.BANK_AMOUNT_WITH_APP -> "Ngân hàng + số tiền"
                    ImportantReadMode.BANK_SMART -> "Ngân hàng + nội dung"
                    ImportantReadMode.TITLE_AND_BODY -> "Đọc đầy đủ"
                    ImportantReadMode.SENDER_MESSAGE -> "Chỉ người gửi"
                    ImportantReadMode.TITLE_ONLY -> "Tiêu đề ngắn"
                    null -> if (item.isBankApp && item.bankSectionEnabled) {
                        "Theo mục Ngân hàng"
                    } else {
                        null
                    }
                }
            }
            val screenTag = when (item.conditionOverrides.screenCondition) {
                ScreenCondition.BOTH -> "Cả 2"
                ScreenCondition.SCREEN_OFF_ONLY -> "Khi khóa MH"
                ScreenCondition.SCREEN_ON_ONLY -> "Khi mở khóa"
                null -> null
            }
            val otherOverrideCount = listOf(
                item.conditionOverrides.respectSilent != TriStateOverride.INHERIT,
                item.conditionOverrides.respectDnd != TriStateOverride.INHERIT,
                item.conditionOverrides.onlyHeadphones != TriStateOverride.INHERIT,
                item.conditionOverrides.respectQuietHours != TriStateOverride.INHERIT,
                item.conditionOverrides.delayMsOverride != null
            ).count { it }

            val autoDismissBadge = AutoDismissEvaluator.formatPerAppBadge(item.autoDismissOverride)
                ?: when (item.autoDismissOnlyUnlockedOverride) {
                    TriStateOverride.FORCE_OFF -> "Gạt cả khóa MH"
                    TriStateOverride.FORCE_ON -> "Gạt khi mở khóa"
                    TriStateOverride.INHERIT -> null
                }
            val hasAutoDismissOverride = item.autoDismissOverride != null ||
                item.autoDismissOnlyUnlockedOverride != TriStateOverride.INHERIT

            val netState = NetBlockPolicy.resolveItemState(
                isBlocked = item.isNetBlocked,
                isPinned = item.isNetPinned,
                isMasterActive = item.isNetBlockVpnActive
            )

            val parts = if (item.showPinControl) {
                buildList {
                    when (netState) {
                        NetBlockItemState.ACTIVE_BLOCKED -> {
                            add("Đang chặn")
                            if (item.isNetPinned) add("Đã ghim")
                        }
                        NetBlockItemState.PAUSED_TEMPORARY -> {
                            add("Tạm tắt (đỏ mờ)")
                            if (item.isNetPinned) add("Đã ghim")
                        }
                        NetBlockItemState.PINNED_ONLINE -> {
                            add("Đang mở mạng")
                            add("Đã ghim")
                        }
                        NetBlockItemState.NONE -> Unit
                    }
                }
            } else {
                buildList {
                    if (autoDismissBadge != null) add(autoDismissBadge)
                    if (modeBadge != null) add(modeBadge)
                    if (screenTag != null) add(screenTag)
                    if (otherOverrideCount > 0) add("+$otherOverrideCount ngoại lệ")
                    if (!item.customAlias.isNullOrEmpty()) add("Gốc: ${item.rawName}")
                    else if (!item.hasExplicitRule && !item.conditionOverrides.hasAnyOverride() && !hasAutoDismissOverride) add("Mặc định")
                }
            }
            val subtitle = parts.joinToString(" · ")
            if (subtitle.isEmpty()) {
                tvSub.visibility = View.GONE
            } else {
                tvSub.visibility = View.VISIBLE
                tvSub.text = subtitle
            }

            if (item.showPinControl) {
                prioritySegmentGroup.visibility = View.GONE
                if (item.isNetBlockProtected) {
                    btnPin.visibility = View.GONE
                    btnNetBlock.visibility = View.GONE
                } else {
                    btnPin.visibility = View.VISIBLE
                    if (item.isNetPinned) {
                        btnPin.setImageResource(R.drawable.ic_pin_filled)
                        btnPin.setBackgroundResource(R.drawable.bg_chip_normal)
                        btnPin.alpha = 1.0f
                    } else {
                        btnPin.setImageResource(R.drawable.ic_pin_outline)
                        btnPin.background = null
                        btnPin.alpha = 0.58f
                    }
                    btnPin.setOnClickListener { onNetPinToggled(item) }

                    btnNetBlock.visibility = View.VISIBLE
                    when (netState) {
                        NetBlockItemState.ACTIVE_BLOCKED -> {
                            btnNetBlock.setImageResource(R.drawable.ic_net_blocked)
                            btnNetBlock.setBackgroundResource(R.drawable.bg_chip_normal)
                            btnNetBlock.alpha = 1.0f
                        }
                        NetBlockItemState.PAUSED_TEMPORARY -> {
                            btnNetBlock.setImageResource(R.drawable.ic_net_blocked)
                            btnNetBlock.setBackgroundResource(R.drawable.bg_chip_normal)
                            btnNetBlock.alpha = 0.55f
                        }
                        NetBlockItemState.PINNED_ONLINE,
                        NetBlockItemState.NONE -> {
                            btnNetBlock.setImageResource(R.drawable.ic_net_online)
                            btnNetBlock.background = null
                            btnNetBlock.alpha = 0.50f
                        }
                    }
                    btnNetBlock.setOnClickListener { onNetBlockToggled(item) }
                    btnNetBlock.setOnLongClickListener {
                        onNetPinToggled(item)
                        true
                    }
                }
            } else {
                btnPin.visibility = View.GONE
                btnNetBlock.visibility = View.GONE
                prioritySegmentGroup.visibility = View.VISIBLE
            }

            bindIcon(item.packageName)
            bindSegments(item.effectivePriority)

            nameContainer.setOnClickListener { onAliasClicked(item) }
            segMuted.setOnClickListener {
                if (item.effectivePriority != AppPriority.MUTED || !item.hasExplicitRule) {
                    onPriorityChanged(item, AppPriority.MUTED)
                }
            }
            segNormal.setOnClickListener {
                if (item.effectivePriority != AppPriority.NORMAL || !item.hasExplicitRule) {
                    onPriorityChanged(item, AppPriority.NORMAL)
                }
            }
            segImportant.setOnClickListener {
                if (item.effectivePriority != AppPriority.IMPORTANT || !item.hasExplicitRule) {
                    onPriorityChanged(item, AppPriority.IMPORTANT)
                }
            }
        }

        private fun bindIcon(pkg: String) {
            val cached = iconCache.get(pkg)
            if (cached != null) {
                ivIcon.setImageDrawable(cached)
                return
            }
            ivIcon.setImageDrawable(null)
            iconExecutor.execute {
                val drawable = try {
                    packageManager.getApplicationIcon(pkg)
                } catch (_: Exception) {
                    null
                }
                if (drawable != null) {
                    iconCache.put(pkg, drawable)
                    mainHandler.post {
                        if (boundPackage == pkg) {
                            ivIcon.setImageDrawable(drawable)
                        }
                    }
                }
            }
        }

        private fun bindSegments(priority: AppPriority) {
            val ctx = itemView.context
            val textPrimary = ContextCompat.getColor(ctx, R.color.text_primary)
            val textSecondary = ContextCompat.getColor(ctx, R.color.text_secondary)
            val importantOn = ContextCompat.getColor(ctx, R.color.accent_important_on)

            styleSegment(
                view = segMuted,
                active = priority == AppPriority.MUTED,
                bgRes = R.drawable.bg_segment_active,
                activeColor = textPrimary,
                inactiveColor = textSecondary
            )
            styleSegment(
                view = segNormal,
                active = priority == AppPriority.NORMAL,
                bgRes = R.drawable.bg_segment_active,
                activeColor = textPrimary,
                inactiveColor = textSecondary
            )
            styleSegment(
                view = segImportant,
                active = priority == AppPriority.IMPORTANT,
                bgRes = R.drawable.bg_segment_important,
                activeColor = importantOn,
                inactiveColor = textSecondary
            )
        }

        private fun styleSegment(
            view: TextView,
            active: Boolean,
            bgRes: Int,
            activeColor: Int,
            inactiveColor: Int
        ) {
            if (active) {
                view.setBackgroundResource(bgRes)
                view.setTextColor(activeColor)
                view.setTypeface(null, Typeface.BOLD)
            } else {
                view.background = null
                view.setTextColor(inactiveColor)
                view.setTypeface(null, Typeface.NORMAL)
            }
        }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<AppRowItem>() {
            override fun areItemsTheSame(oldItem: AppRowItem, newItem: AppRowItem): Boolean =
                oldItem.packageName == newItem.packageName

            override fun areContentsTheSame(oldItem: AppRowItem, newItem: AppRowItem): Boolean =
                oldItem == newItem
        }
    }
}
