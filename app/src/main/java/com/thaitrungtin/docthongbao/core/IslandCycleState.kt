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
 *    and automatic restoration of our compact pill once music closes
 *  - Pixel-accurate geometry derived directly from the user's measured native island (Y, W, H)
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
            autoYieldedForMusic = isMusicActive && yieldNativeMusic
            return false
        }

        selectedPageId = pageIds[nextRaw]
        return false
    }

    companion object {
        const val HIDDEN_HITBOX_WIDTH_DP = 44

        /**
         * Computes exact (Y, Width, Height) in dp from the device's measured native island footprint:
         * - Hidden: invisible 44dp camera hitbox at exact measured Y & H.
         * - Music active (covering native HyperOS Music Island): EXACT measured (Y, W, H) — zero double pill!
         * - No music active: sleek content-fitted width vertically centered on the exact camera center!
         */
        fun computePillGeometry(
            isHidden: Boolean,
            contentWidthDp: Int,
            measuredYDp: Int,
            measuredWDp: Int,
            measuredHDp: Int,
            isMusicActive: Boolean
        ): IslandPillGeometry {
            val safeY = measuredYDp.coerceIn(0, 48)
            val safeW = measuredWDp.coerceIn(64, 220)
            val safeH = measuredHDp.coerceIn(20, 50)

            if (isHidden) {
                return IslandPillGeometry(
                    yDp = safeY,
                    widthDp = HIDDEN_HITBOX_WIDTH_DP,
                    heightDp = safeH
                )
            }

            if (isMusicActive) {
                // Match the measured native Music Island footprint 1:1 so edges align with zero stacking!
                return IslandPillGeometry(
                    yDp = safeY,
                    widthDp = maxOf(safeW, contentWidthDp.coerceAtMost(safeW + 14)),
                    heightDp = safeH
                )
            }

            // No music active: stay vertically centered on the exact same camera axis, sleek compact width!
            val compactH = safeH.coerceAtMost(30)
            val centeredY = (safeY + (safeH - compactH) / 2).coerceAtLeast(0)
            val compactW = contentWidthDp.coerceIn(50, maxOf(safeW, 114))
            return IslandPillGeometry(
                yDp = centeredY,
                widthDp = compactW,
                heightDp = compactH
            )
        }
    }
}
