package io.github.lance0174.bmat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 纯视觉令牌：只描述尺寸、圆角、描边和底色，不承载任何业务状态。
 * 修改这里不会影响点击、导航、数据加载或设置读写。
 */
internal object BmatStyle {
    /** 卡片圆角 */
    val cardRadius = 24.dp
    /** 卡片描边宽度 */
    val cardBorder = 0.7.dp
    /** 底部弹层圆角 */
    val sheetRadius = 30.dp
    /** 日期格、缩略图圆角 */
    val cellRadius = 12.dp
    val thumbRadius = 14.dp
    /** 页面留白节奏 */
    val pageHorizontal = 18.dp
    val pageSpacing = 14.dp
    val pageBottom = 28.dp
    /** 卡片阴影高度 */
    val cardShadow = 2.dp
    /** 发丝线 */
    val hairline = 0.7.dp

    /** 页面背景渐变（浅色） */
    private val lightTop = Color(0xFFF8FAFE)
    private val lightBottom = Color(0xFFE8EEF9)
    /** 页面背景渐变（深色） */
    private val darkTop = Color(0xFF0A1018)
    private val darkBottom = Color(0xFF151D28)

    fun background(dark: Boolean): List<Color> =
        if (dark) listOf(darkTop, darkBottom) else listOf(lightTop, lightBottom)
}
