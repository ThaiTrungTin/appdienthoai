package com.thaitrungtin.docthongbao.core

data class IslandPillDimensions(
    val widthDp: Int,
    val heightDp: Int
)

/**
 * Pure-Kotlin state machine governing the Dynamic Island compact pill's:
 *  - Horizontal swipe cycle across [page_0 .. page_N-1, HIDDEN]
 *  - Automatic yielding to HyperOS's native Music Island when music starts,
 *    and automatic restoration of our compact pill once music closes
 *  - Seamless auto-cover width/height when flipped visible over an active native Music Island
 */
class IslandCycleState {

    var isHidden: Boolean = false
        private set

    var autoYieldedForMusic: Boolean = false
        private set

    var selectedPageId: String = "widget"
        private set

    private var wasMusicActive: Boolean = false

    fun syncMusicTransition(
        isMusicActive: Boolean,
        yieldNativeMusic: Boolean,
        hasActiveDelivery: Boolean
    ) {
        if (!yieldNativeMusic) {
            wasMusicActive = isMusicActive
            autoYieldedForMusic = false
            return
        }

        if (isMusicActive && !wasMusicActive) {
            // Music just started -> HyperOS native Music Island appears; yield automatically unless a delivery is active!
            if (!hasActiveDelivery) {
                isHidden = true
                autoYieldedForMusic = true
            }
        } else if (!isMusicActive && wasMusicActive) {
            // Music stopped/killed -> HyperOS native Music Island vanished; restore our compact pill if we auto-yielded!
            if (autoYieldedForMusic) {
                isHidden = false
                autoYieldedForMusic = false
            }
        }
        wasMusicActive = isMusicActive
    }

    fun ensureValidSelection(pageIds: List<String>) {
        if (pageIds.isEmpty()) return
        if (selectedPageId !in pageIds) {
            selectedPageId = pageIds.first()
        }
    }

    fun onNewDeliveryArrived(deliveryPageId: String) {
        selectedPageId = deliveryPageId
        isHidden = false
        autoYieldedForMusic = false
    }

    fun forceVisible(pageId: String? = null) {
        if (pageId != null) selectedPageId = pageId
        isHidden = false
        autoYieldedForMusic = false
    }

    fun selectPage(pageId: String) {
        selectedPageId = pageId
    }

    /**
     * Cycles compact pill through [pageIds[0] .. pageIds[N-1], HIDDEN].
     * Returns true if the pill just transitioned from Hidden -> Visible (so UI can play reveal anim).
     */
    fun swipePill(pageIds: List<String>, delta: Int, isMusicActive: Boolean, yieldNativeMusic: Boolean): Boolean {
        if (pageIds.isEmpty()) return false
        if (isHidden) {
            isHidden = false
            autoYieldedForMusic = false
            selectedPageId = if (delta > 0) pageIds.first() else pageIds.last()
            return true
        }

        val curIdx = pageIds.indexOf(selectedPageId).coerceAtLeast(0)
        val nextRaw = curIdx + delta
        if (nextRaw >= pageIds.size || nextRaw < 0) {
            isHidden = true
            // If user swipes back to hidden while native Music Island is active, restore our pill automatically once music closes.
            autoYieldedForMusic = isMusicActive && yieldNativeMusic
            return false
        }

        selectedPageId = pageIds[nextRaw]
        return false
    }

    companion object {
        const val HIDDEN_HITBOX_WIDTH_DP = 44
        const val NORMAL_PILL_HEIGHT_DP = 27
        const val COVER_NATIVE_MUSIC_MIN_WIDTH_DP = 140
        const val COVER_NATIVE_MUSIC_HEIGHT_DP = 31

        fun computePillDimensions(
            isHidden: Boolean,
            baseWidthDp: Int,
            userWidthOffsetDp: Int,
            isMusicActive: Boolean
        ): IslandPillDimensions {
            if (isHidden) {
                return IslandPillDimensions(HIDDEN_HITBOX_WIDTH_DP, NORMAL_PILL_HEIGHT_DP)
            }
            val normalW = (baseWidthDp + userWidthOffsetDp).coerceIn(46, 180)
            return if (isMusicActive) {
                // Automatically expand just enough to cover both ends & height of HyperOS's native Music Island cleanly
                IslandPillDimensions(
                    widthDp = maxOf(normalW, COVER_NATIVE_MUSIC_MIN_WIDTH_DP),
                    heightDp = COVER_NATIVE_MUSIC_HEIGHT_DP
                )
            } else {
                IslandPillDimensions(widthDp = normalW, heightDp = NORMAL_PILL_HEIGHT_DP)
            }
        }
    }
}
