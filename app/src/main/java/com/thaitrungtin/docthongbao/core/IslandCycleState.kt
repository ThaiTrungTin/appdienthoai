package com.thaitrungtin.docthongbao.core

data class IslandPillGeometry(
    val yDp: Int,
    val widthDp: Int,
    val heightDp: Int
)

/**
 * Pure-Kotlin state machine governing the Dynamic Island compact pill's:
 *  - Horizontal swipe cycle across [page_0 .. page_N-1, HIDDEN]
 *  - Automatic yielding to HyperOS's native Music Island when music starts,
 *    and automatic restoration once music closes
 *  - Dual measured geometry profiles: (1) Music-active geometry matching HyperOS native Music Island 1:1,
 *    and (2) No-music compact geometry customized independently by the user
 */
class IslandCycleState {

    var isHidden: Boolean = false
        private set

    var autoYieldedForMusic: Boolean = false
        private set

    var selectedPageId: String = "temp_widget"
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
            if (!hasActiveDelivery) {
                isHidden = true
                autoYieldedForMusic = true
            }
        } else if (!isMusicActive && wasMusicActive) {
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
     * Returns true if the pill just transitioned from Hidden -> Visible.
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
            autoYieldedForMusic = isMusicActive && yieldNativeMusic
            return false
        }

        selectedPageId = pageIds[nextRaw]
        return false
    }

    companion object {
        const val HIDDEN_HITBOX_WIDTH_DP = 44

        /**
         * Resolves exact pill (Y, W, H) from the two independent user-calibrated size profiles:
         * - Hidden: invisible 44dp camera hitbox aligned to the active profile's Y & H.
         * - Music active: exact musicProfile (matches native HyperOS Music Island 1:1).
         * - No music active: exact idleProfile (user-calibrated compact size!).
         */
        fun computePillGeometry(
            isHidden: Boolean,
            musicProfile: IslandPillGeometry,
            idleProfile: IslandPillGeometry,
            isMusicActive: Boolean
        ): IslandPillGeometry {
            val active = if (isMusicActive) musicProfile else idleProfile
            val safeY = active.yDp.coerceIn(0, 48)
            val safeW = active.widthDp.coerceIn(50, 220)
            val safeH = active.heightDp.coerceIn(18, 50)
            return if (isHidden) {
                IslandPillGeometry(yDp = safeY, widthDp = HIDDEN_HITBOX_WIDTH_DP, heightDp = safeH)
            } else {
                IslandPillGeometry(yDp = safeY, widthDp = safeW, heightDp = safeH)
            }
        }
    }
}
