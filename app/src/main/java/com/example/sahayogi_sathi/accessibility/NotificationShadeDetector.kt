package com.example.sahayogi_sathi.accessibility

internal data class InteractiveWindowSnapshot(
    val packageName: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

internal object NotificationShadeDetector {

    private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
    private const val MIN_WIDTH_PERCENT = 80L
    private const val MIN_SCREEN_COVERAGE_PERCENT = 30L

    fun isOpen(
        windows: List<InteractiveWindowSnapshot>,
        screenWidth: Int,
        screenHeight: Int,
    ): Boolean {
        if (screenWidth <= 0 || screenHeight <= 0) return false
        val screenArea = screenWidth.toLong() * screenHeight

        return windows.any { window ->
            if (window.packageName != SYSTEM_UI_PACKAGE) return@any false

            val visibleWidth = (minOf(window.right, screenWidth) - maxOf(window.left, 0))
                .coerceAtLeast(0)
            val visibleHeight = (minOf(window.bottom, screenHeight) - maxOf(window.top, 0))
                .coerceAtLeast(0)
            val visibleArea = visibleWidth.toLong() * visibleHeight

            visibleWidth.toLong() * 100 >= screenWidth.toLong() * MIN_WIDTH_PERCENT &&
                visibleArea * 100 >= screenArea * MIN_SCREEN_COVERAGE_PERCENT
        }
    }
}
