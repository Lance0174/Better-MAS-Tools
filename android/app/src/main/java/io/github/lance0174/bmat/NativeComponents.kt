package io.github.lance0174.bmat

import android.graphics.BitmapFactory
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
internal fun Section(title: String, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, Modifier.weight(1f), style = MiuixTheme.textStyles.title4, fontWeight = FontWeight.SemiBold)
        action?.invoke()
    }
}

@Composable
internal fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = MiuixTheme.colorScheme.surface) {
        Column(content = content)
    }
}

@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceSecondary)
}

@Composable
internal fun Preference(title: String, detail: String = "", value: String = "", onClick: (() -> Unit)? = null) {
    val modifier = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
            if (detail.isNotBlank()) Hint(detail)
        }
        if (value.isNotBlank()) Hint(value, Modifier.widthIn(max = 130.dp))
        if (onClick != null) Hint("›")
    }
}

@Composable
internal fun Toggle(@StringRes label: Int, checked: Boolean, detail: String = "",
    enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 8.dp),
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
    change: (String) -> Unit) {
    TextField(value, change, modifier.fillMaxWidth(), label = stringResource(label), singleLine = !multiline,
        maxLines = if (multiline) 4 else 1, keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
}

@Composable
internal fun ConfirmSheet(title: String, detail: String, @StringRes action: Int, close: () -> Unit, accept: () -> Unit) {
    Sheet(title, close, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FlatAction(R.string.cancel, Modifier.weight(1f), onClick = close)
            Action(action, Modifier.weight(1f), onClick = accept)
        }
    }) { Hint(detail) }
}

@Composable
internal fun Action(@StringRes label: Int, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(stringResource(label), onClick, modifier, enabled = enabled, minHeight = 48.dp,
        colors = ButtonDefaults.textButtonColorsPrimary())
}

@Composable
internal fun FlatAction(@StringRes label: Int, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(stringResource(label), onClick, modifier, enabled = enabled, minHeight = 44.dp)
}

@Composable
internal fun <T> Chips(items: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { (key, label) ->
            val colors = if (key == selected) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors()
            TextButton(label, { onSelect(key) }, colors = colors, minHeight = 44.dp, minWidth = 44.dp)
        }
    }
}

@Composable
internal fun LoadInfo(state: LoadState<*>, @StringRes empty: Int? = null, retry: (() -> Unit)? = null) {
    val error = state.error
    val showEmpty = state.value == null && empty != null
    if (!state.loading && error == null && !showEmpty) return
    Panel {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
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
    content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxSize().clickable(onClick = close))
            Surface(Modifier.widthIn(max = 520.dp).fillMaxWidth(), RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                MiuixTheme.colorScheme.surface) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Section(title) { FlatAction(R.string.close, onClick = close) }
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
