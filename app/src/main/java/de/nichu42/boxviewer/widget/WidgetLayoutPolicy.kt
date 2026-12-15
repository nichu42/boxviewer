package de.nichu42.boxviewer.widget

/** Layout variant chosen for a widget based on its configured style and available bounds. */
internal enum class WidgetLayoutMode {
    COMPACT_METRIC,
    FULL_METRIC,
    LIST
}

internal data class WidgetHeaderVisibility(
    val showBoxName: Boolean,
    val showUpdateTime: Boolean,
    val showRefreshButton: Boolean,
    val showConfigButton: Boolean
) {
    val hasVisibleHeaderElements: Boolean
        get() = showBoxName || showUpdateTime || showRefreshButton || showConfigButton
}

internal object WidgetLayoutPolicy {
    /** Below this height a list layout clips; fall back to the compact single-metric layout. */
    const val FORCE_METRIC_MAX_HEIGHT_DP = 100

    /** Metric layouts below this height use the compact layout (full layout needs ~132dp). */
    const val COMPACT_METRIC_MAX_HEIGHT_DP = 132

    /** Keep compact text readable without letting a 200% scale overflow a one-row widget. */
    const val COMPACT_MAX_TEXT_SCALE = 1.2f

    const val BOX_NAME_MIN_WIDTH_DP = 120
    const val UPDATE_TIME_MIN_WIDTH_DP = 80
    const val COMPACT_UPDATE_TIME_MIN_WIDTH_DP = 160
    const val FULL_TIME_MIN_WIDTH_DP = 160
    const val BUTTONS_MIN_WIDTH_DP = 140

    fun selectLayoutMode(effectiveHeightDp: Int, visualizationType: String): WidgetLayoutMode {
        return when {
            // One-row slots are too short for a list regardless of the user's choice.
            effectiveHeightDp in 1..FORCE_METRIC_MAX_HEIGHT_DP -> WidgetLayoutMode.COMPACT_METRIC
            // Metric highlight widgets still need the compact layout until tall enough for the full card.
            visualizationType == "GRID" && effectiveHeightDp in 1..COMPACT_METRIC_MAX_HEIGHT_DP ->
                WidgetLayoutMode.COMPACT_METRIC
            visualizationType == "GRID" -> WidgetLayoutMode.FULL_METRIC
            else -> WidgetLayoutMode.LIST
        }
    }

    fun resolveHeaderVisibility(
        widthDp: Int,
        compact: Boolean,
        showBoxName: Boolean,
        showUpdateTime: Boolean,
        showRefreshButton: Boolean,
        showConfigButton: Boolean
    ): WidgetHeaderVisibility {
        val unknownWidth = widthDp <= 0
        val timeMinWidth = if (compact) COMPACT_UPDATE_TIME_MIN_WIDTH_DP else UPDATE_TIME_MIN_WIDTH_DP
        val showButtons = unknownWidth || widthDp >= BUTTONS_MIN_WIDTH_DP
        return WidgetHeaderVisibility(
            showBoxName = showBoxName && (unknownWidth || widthDp >= BOX_NAME_MIN_WIDTH_DP),
            showUpdateTime = showUpdateTime && (unknownWidth || widthDp >= timeMinWidth),
            showRefreshButton = showRefreshButton && showButtons,
            showConfigButton = showConfigButton && showButtons
        )
    }

    fun shouldShowFullTime(widthDp: Int, compact: Boolean): Boolean {
        if (compact) return false
        return widthDp <= 0 || widthDp >= FULL_TIME_MIN_WIDTH_DP
    }

    fun effectiveTextScale(compact: Boolean, textScale: Float): Float {
        return if (compact) minOf(textScale, COMPACT_MAX_TEXT_SCALE) else textScale
    }
}
