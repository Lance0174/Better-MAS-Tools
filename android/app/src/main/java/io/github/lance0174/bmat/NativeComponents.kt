package io.github.lance0174.bmat

import android.graphics.BitmapFactory
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class LoadState<T> {
    private var generation = 0
    var value by mutableStateOf<T?>(null)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    fun clear() {
        generation++
        value = null
        error = null
        loading = false
    }

    suspend fun load(task: suspend () -> T) {
        if (loading) return
        val request = ++generation
        loading = true
        error = null
        try {
            val result = attempt(task)
            if (request == generation) {
                result.onSuccess { value = it }.onFailure { error = (it as? LocalRequestError)?.reason.orEmpty() }
            }
        } finally {
            if (request == generation) loading = false
        }
    }
}

@Composable internal fun <T> loadState() = remember { LoadState<T>() }

@Composable
internal fun BmatPage(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = BmatStyle.pageHorizontal).padding(bottom = BmatStyle.pageBottom),
        verticalArrangement = Arrangement.spacedBy(BmatStyle.pageSpacing),
        content = content,
    )
}

@Composable
internal fun Section(title: String, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (title.isNotBlank()) {
            Box(
                Modifier.width(3.dp).height(15.dp).clip(RoundedCornerShape(2.dp))
                    .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.9f)),
            )
            Text(
                title, Modifier.weight(1f).padding(start = 8.dp),
                style = MiuixTheme.textStyles.title4, fontWeight = FontWeight.Bold,
            )
        } else {
            Box(Modifier.weight(1f))
        }
        action?.invoke()
    }
}

@Composable
internal fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(BmatStyle.cardRadius)
    Surface(
        modifier = modifier.fillMaxWidth()
            .shadow(BmatStyle.cardShadow, shape, clip = false)
            .border(BmatStyle.cardBorder, MiuixTheme.colorScheme.onSurface.copy(alpha = 0.07f), shape),
        shape = shape, color = MiuixTheme.colorScheme.surface,
    ) {
        Column(content = content)
    }
}

@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier, center: Boolean = false) {
    Text(text, modifier, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceSecondary,
        textAlign = if (center) TextAlign.Center else null)
}

@Composable
internal fun Preference(title: String, detail: CharSequence = "", value: String = "",
    detailContent: (@Composable () -> Unit)? = null, minHeight: Dp = 54.dp,
    trailing: (@Composable () -> Unit)? = null, quiet: Boolean = false, onClick: (() -> Unit)? = null) {
    val interaction = remember { MutableInteractionSource() }
    val modifier = if (onClick == null) Modifier else Modifier.clickable(
        interactionSource = interaction,
        indication = if (quiet) null else LocalIndication.current,
        role = Role.Button, onClick = onClick)
    Row(modifier.fillMaxWidth().heightIn(min = minHeight).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
            if (detailContent != null) {
                detailContent()
            } else if (detail.isNotBlank()) {
                if (detail is androidx.compose.ui.text.AnnotatedString) {
                    Text(detail, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceSecondary)
                } else {
                    Hint(detail.toString())
                }
            }
        }
        if (value.isNotBlank()) Hint(value, Modifier.widthIn(max = 130.dp))
        if (trailing != null) trailing()
        if (onClick != null) Hint("›")
    }
}

@Composable
internal fun Toggle(@StringRes label: Int, checked: Boolean, detail: String = "",
    enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(label))
            if (detail.isNotBlank()) Hint(detail)
        }
        Switch(checked, change, enabled = enabled)
    }
}

@Composable
internal fun Field(@StringRes label: Int, value: String, modifier: Modifier = Modifier,
    secret: Boolean = false, multiline: Boolean = false, keyboard: KeyboardType = KeyboardType.Text,
    error: Boolean = false, muted: Boolean = false, revealable: Boolean = false, change: (String) -> Unit) {
    val text = stringResource(label)
    val red = Color(0xFFFF3B30)
    var revealed by remember { mutableStateOf(false) }
    val transformation = if (secret && !(revealable && revealed)) PasswordVisualTransformation() else VisualTransformation.None
    val eye: (@Composable () -> Unit)? = if (secret && revealable) {
        { EyeButton(revealed) { revealed = !revealed } }
    } else null
    if (error) {
        TextField(value, change, modifier.fillMaxWidth(), label = text, labelColor = red, borderColor = red,
            textStyle = MiuixTheme.textStyles.main.copy(color = red),
            singleLine = !multiline, maxLines = if (multiline) 4 else 1,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            trailingIcon = eye,
            visualTransformation = transformation)
    } else {
        TextField(value, change, modifier.fillMaxWidth(), label = text,
            labelColor = if (muted) MiuixTheme.colorScheme.onSurface.copy(alpha = 0.45f) else MiuixTheme.colorScheme.onSecondaryContainer,
            singleLine = !multiline, maxLines = if (multiline) 4 else 1,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            trailingIcon = eye,
            visualTransformation = transformation)
    }
}

@Composable
private fun EyeButton(visible: Boolean, toggle: () -> Unit) {
    Box(Modifier.offset(x = (-5).dp).size(40.dp)
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
            role = Role.Button, onClick = toggle), contentAlignment = Alignment.Center) {
        val color = MiuixTheme.colorScheme.onSurfaceSecondary.copy(alpha = 0.65f)
        Canvas(Modifier.size(20.dp)) {
            val w = size.width
            val h = size.height
            val stroke = size.minDimension * 0.085f
            if (visible) {
                val path = Path().apply {
                    moveTo(w * 0.08f, h * 0.5f)
                    quadraticBezierTo(w * 0.5f, h * 0.1f, w * 0.92f, h * 0.5f)
                    quadraticBezierTo(w * 0.5f, h * 0.9f, w * 0.08f, h * 0.5f)
                    close()
                }
                drawPath(path, color, style = Stroke(width = stroke))
                drawCircle(color, radius = size.minDimension * 0.15f)
            } else {
                val lid = Path().apply {
                    moveTo(w * 0.12f, h * 0.42f)
                    quadraticBezierTo(w * 0.5f, h * 0.8f, w * 0.88f, h * 0.42f)
                }
                drawPath(lid, color, style = Stroke(width = stroke, cap = StrokeCap.Round))
                drawLine(color, Offset(w * 0.26f, h * 0.62f), Offset(w * 0.21f, h * 0.78f), stroke, StrokeCap.Round)
                drawLine(color, Offset(w * 0.5f, h * 0.71f), Offset(w * 0.5f, h * 0.87f), stroke, StrokeCap.Round)
                drawLine(color, Offset(w * 0.74f, h * 0.62f), Offset(w * 0.79f, h * 0.78f), stroke, StrokeCap.Round)
            }
        }
    }
}

@Composable
internal fun ConfirmSheet(title: String, detail: String, @StringRes action: Int, close: () -> Unit, accept: () -> Unit,
    danger: Boolean = false) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().padding(horizontal = 32.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxSize().clickable(onClick = close))
            Surface(Modifier.widthIn(max = 420.dp).fillMaxWidth(), RoundedCornerShape(20.dp),
                MiuixTheme.colorScheme.surface) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(title, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
                    Hint(detail)
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DialogAction(R.string.cancel, Modifier.weight(1f)) { close() }
                        DialogAction(action, Modifier.weight(1f), primary = true, danger = danger) { accept() }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ToggleRow(title: String, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, Modifier.weight(1f))
        Switch(checked, change, enabled = enabled)
    }
}

@Composable
internal fun DialogAction(@StringRes label: Int, modifier: Modifier = Modifier, primary: Boolean = false,
    danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val accent = if (danger) Color(0xFFFF3B30) else MiuixTheme.colorScheme.primary
    val bg = when {
        primary -> if (enabled) accent else accent.copy(alpha = 0.35f)
        else -> MiuixTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.06f else 0.03f)
    }
    val fg = when {
        primary -> if (enabled) Color.White else Color.White.copy(alpha = 0.8f)
        else -> MiuixTheme.colorScheme.primary.copy(alpha = if (enabled) 1f else 0.35f)
    }
    Box(modifier.height(46.dp).clip(shape).background(bg)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(stringResource(label), Modifier.padding(horizontal = 10.dp), color = fg,
            style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun Action(@StringRes label: Int, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val bg = if (enabled) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    Box(modifier.clip(shape).background(bg)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 46.dp).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(label),
            color = if (enabled) Color.White else MiuixTheme.colorScheme.onSurface.copy(alpha = 0.34f),
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun FlatAction(@StringRes label: Int, modifier: Modifier = Modifier, enabled: Boolean = true,
    color: Color = Color.Unspecified, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val text = if (color == Color.Unspecified) MiuixTheme.colorScheme.primary else color
    Box(modifier.clip(shape)
        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.06f else 0.03f))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 40.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(label),
            color = text.copy(alpha = if (enabled) 1f else 0.35f),
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun TintAction(@StringRes label: Int, modifier: Modifier = Modifier, enabled: Boolean = true,
    onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(modifier.height(52.dp).clip(shape)
        .background(MiuixTheme.colorScheme.primary.copy(alpha = if (enabled) 0.12f else 0.05f))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(label),
            color = MiuixTheme.colorScheme.primary.copy(alpha = if (enabled) 1f else 0.35f),
            style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
internal fun LinkAction(@StringRes label: Int, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 42.dp)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(stringResource(label),
            color = (if (danger) Color(0xFFFF3B30) else MiuixTheme.colorScheme.primary).copy(alpha = if (enabled) 1f else 0.35f),
            style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun <T> Chips(items: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 1.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (key, label) ->
            val active = key == selected
            val bg by animateColorAsState(
                if (active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface.copy(alpha = 0.055f),
                animationSpec = tween(180), label = "chipBg")
            Text(label, Modifier.clip(shape).background(bg)
                .border(0.7.dp, if (active) Color.Transparent else MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f), shape)
                .clickable(role = Role.Button) { onSelect(key) }
                .padding(horizontal = 14.dp, vertical = 7.dp),
                color = if (active) Color.White else MiuixTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                style = MiuixTheme.textStyles.body2.copy(fontSize = 13.sp),
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1)
        }
    }
}

@Composable
internal fun LoadInfo(state: LoadState<*>, @StringRes empty: Int? = null, retry: (() -> Unit)? = null) {
    val error = state.error
    val showEmpty = state.value == null && empty != null
    if (!state.loading && error == null && !showEmpty) return
    Panel {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            if (state.loading) {
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(size = 20.dp)
                    Hint(stringResource(R.string.loading))
                }
            } else if (error != null) {
                Hint(error.ifBlank { stringResource(R.string.load_error) })
                if (retry != null) FlatAction(R.string.retry, onClick = retry)
            } else if (empty != null) {
                Hint(stringResource(empty))
            }
        }
    }
}

@Composable
internal fun Sheet(title: String, close: () -> Unit, footer: (@Composable () -> Unit)? = null,
    closeCross: Boolean = true,
    content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxSize().clickable(onClick = close))
            Surface(Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                RoundedCornerShape(topStart = BmatStyle.sheetRadius, topEnd = BmatStyle.sheetRadius),
                MiuixTheme.colorScheme.surface) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.fillMaxWidth().padding(bottom = 2.dp), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.width(38.dp).height(4.dp).clip(RoundedCornerShape(2.dp))
                                .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.16f)),
                        )
                    }
                    Section(title) {
                        if (closeCross) {
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(50))
                                .background(Color(0xFFFF3B30).copy(alpha = 0.14f))
                                .clickable(role = Role.Button, onClick = close), contentAlignment = Alignment.Center) {
                                Canvas(Modifier.size(12.dp)) {
                                    val w = size.width
                                    val h = size.height
                                    val sw = 2.4.dp.toPx()
                                    drawLine(Color(0xFFFF3B30), Offset(0f, 0f), Offset(w, h), strokeWidth = sw, cap = StrokeCap.Round)
                                    drawLine(Color(0xFFFF3B30), Offset(w, 0f), Offset(0f, h), strokeWidth = sw, cap = StrokeCap.Round)
                                }
                            }
                        } else {
                            FlatAction(R.string.close, onClick = close)
                        }
                    }
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
                    footer?.invoke()
                }
            }
        }
    }
}

@Composable
internal fun CenterSheet(title: String, close: () -> Unit, footer: (@Composable () -> Unit)? = null,
    closeCross: Boolean = true,
    content: @Composable ColumnScope.() -> Unit) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    DisposableEffect(activity) {
        val window = activity?.window
        val previous = window?.attributes?.softInputMode
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        onDispose { if (previous != null) window?.setSoftInputMode(previous) }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val focus = LocalFocusManager.current
        val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        Box(Modifier.fillMaxSize().imePadding().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxSize().clickable {
                if (keyboard) focus.clearFocus() else close()
            })
            Surface(Modifier.widthIn(max = 520.dp).fillMaxWidth().heightIn(max = 640.dp),
                RoundedCornerShape(20.dp), MiuixTheme.colorScheme.surface) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Section(title) {
                        if (closeCross) {
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(50))
                                .background(Color(0xFFFF3B30).copy(alpha = 0.14f))
                                .clickable(role = Role.Button, onClick = close), contentAlignment = Alignment.Center) {
                                Canvas(Modifier.size(12.dp)) {
                                    val w = size.width
                                    val h = size.height
                                    val sw = 2.4.dp.toPx()
                                    drawLine(Color(0xFFFF3B30), Offset(0f, 0f), Offset(w, h), strokeWidth = sw, cap = StrokeCap.Round)
                                    drawLine(Color(0xFFFF3B30), Offset(w, 0f), Offset(0f, h), strokeWidth = sw, cap = StrokeCap.Round)
                                }
                            }
                        } else {
                            FlatAction(R.string.close, onClick = close)
                        }
                    }
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
                    footer?.invoke()
                }
            }
        }
    }
}

@Composable
internal fun Artwork(engine: EmbeddedEngine, file: String?, modifier: Modifier = Modifier, vararg remote: String) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, file, remote) {
        value = withContext(Dispatchers.IO) {
            file?.let { runCatching { context.assets.open("artwork/$it-background.webp").use(BitmapFactory::decodeStream) }.getOrNull() }?.asImageBitmap()
        }
        withContext(Dispatchers.IO) {
            remote.asSequence().filter(String::isNotBlank).distinct().firstNotNullOfOrNull { address ->
                val bytes = engine.loadArtwork(address) ?: return@firstNotNullOfOrNull null
                val dimensions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, dimensions)
                if (dimensions.outWidth !in 400..16000 || dimensions.outHeight !in 100..12000
                    || dimensions.outWidth.toLong() * dimensions.outHeight > 64_000_000
                    || dimensions.outWidth < dimensions.outHeight * 1.4) return@firstNotNullOfOrNull null
                val sample = BitmapFactory.Options().apply { inSampleSize = (dimensions.outWidth / 1400).coerceAtLeast(1) }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, sample)?.asImageBitmap()
            }
        }?.let { value = it }
    }
    Box(modifier.background(Color(0xff243852))) {
        image?.let { Image(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
    }
}

@Composable
internal fun TintedText(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = MiuixTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun GearIcon(modifier: Modifier = Modifier, tint: Color = Color.Unspecified) {
    val color = if (tint == Color.Unspecified) MiuixTheme.colorScheme.onSurface else tint
    Canvas(modifier) {
        val c = center
        val toothW = size.minDimension * 0.13f
        val toothH = size.minDimension * 0.19f
        val toothR = size.minDimension * 0.395f
        for (i in 0 until 8) {
            rotate(degrees = i * 45f, pivot = c) {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(c.x - toothW / 2f, c.y - toothR - toothH / 2f),
                    size = Size(toothW, toothH),
                    cornerRadius = CornerRadius(toothW * 0.34f))
            }
        }
        drawCircle(color = color, radius = size.minDimension * 0.33f, style = Stroke(width = size.minDimension * 0.13f))
    }
}

@Composable
internal fun ChevronBack(modifier: Modifier = Modifier, tint: Color = Color.Unspecified) {
    val color = if (tint == Color.Unspecified) MiuixTheme.colorScheme.onSurface else tint
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val width = w * 0.115f
        drawLine(color, Offset(w * 0.64f, h * 0.26f), Offset(w * 0.40f, h * 0.5f), width, StrokeCap.Round)
        drawLine(color, Offset(w * 0.40f, h * 0.5f), Offset(w * 0.64f, h * 0.74f), width, StrokeCap.Round)
    }
}

@Composable
internal fun ChevronDown(modifier: Modifier = Modifier, tint: Color = Color.Unspecified) {
    val color = if (tint == Color.Unspecified) MiuixTheme.colorScheme.onSurfaceSecondary else tint
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val width = w * 0.115f
        drawLine(color, Offset(w * 0.30f, h * 0.40f), Offset(w * 0.50f, h * 0.60f), width, StrokeCap.Round)
        drawLine(color, Offset(w * 0.50f, h * 0.60f), Offset(w * 0.70f, h * 0.40f), width, StrokeCap.Round)
    }
}

internal fun serverLabel(code: String): String = when (code) {    "cn_gf01", "prod_gf_cn" -> "官服"
    "cn_qd01", "prod_qd_cn" -> "B服"
    "os_usa" -> "美服"
    "os_euro" -> "欧服"
    "os_asia" -> "亚服"
    "os_cht" -> "港澳台服"
    else -> code
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
