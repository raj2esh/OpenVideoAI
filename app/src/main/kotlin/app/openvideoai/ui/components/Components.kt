package app.openvideoai.ui.components

import android.net.Uri
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import app.openvideoai.ui.theme.Type
import app.openvideoai.ui.theme.reel

@Composable
fun MonoLabel(text: String, modifier: Modifier = Modifier, color: Color = reel.muted) = Text(text.uppercase(), modifier, color = color, style = Type.mono, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
fun Hairline(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(1.dp).background(reel.line))

@Composable
fun EmberButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(2.dp)).background(if (enabled) reel.ember else reel.line)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp), contentAlignment = Alignment.Center
    ) { Text(text.uppercase(), style = Type.monoBig, color = if (enabled) reel.onEmber else reel.muted) }
}

@Composable
fun GhostButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false) {
    val c = if (!enabled) reel.muted.copy(alpha = .5f) else if (danger) reel.err else reel.ink
    Box(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(2.dp)).border(1.dp, if (enabled) reel.line else reel.line.copy(alpha = .5f), RoundedCornerShape(2.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp), contentAlignment = Alignment.Center
    ) { Text(text.uppercase(), style = Type.mono, color = c) }
}

@Composable
fun Section(title: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { MonoLabel(title, Modifier.weight(1f)); trailing?.invoke() }
        Spacer(Modifier.height(8.dp)); content()
    }
}

/** Stage rail: horizontal pipeline; each stage shows done / active / locked. Replaces a card dashboard. */
data class Stage(val key: String, val label: String, val done: Boolean)

@Composable
fun StageRail(stages: List<Stage>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val state = rememberLazyListState()
    LaunchedEffect(selected) { stages.indexOfFirst { it.key == selected }.takeIf { it >= 0 }?.let { state.animateScrollToItem(it) } }
    LazyRow(modifier.fillMaxWidth().background(reel.surface), state = state, contentPadding = PaddingValues(horizontal = 12.dp)) {
        itemsIndexed(stages) { i, s ->
            val on = s.key == selected
            Column(Modifier.clickable(role = Role.Tab) { onSelect(s.key) }.semantics { this.selected = on; contentDescription = "${s.label}${if (s.done) ", completed" else ""}" }.padding(horizontal = 10.dp, vertical = 10.dp).defaultMinSize(minHeight = 44.dp), verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(if (s.done) reel.ok else if (on) reel.ember else reel.line))
                    Spacer(Modifier.width(6.dp)); Text("${i + 1}", style = Type.mono, color = reel.muted)
                }
                Text(s.label.uppercase(), style = Type.monoBig, color = if (on) reel.ember else reel.ink.copy(alpha = .75f))
                Spacer(Modifier.height(4.dp)); Box(Modifier.height(2.dp).width(28.dp).background(if (on) reel.ember else Color.Transparent))
            }
        }
    }
}

@Composable
private fun rememberLazyListState() = androidx.compose.foundation.lazy.rememberLazyListState()

/** Progress: [fraction]==null renders an animated indeterminate bar. Never invents a percentage. */
@Composable
fun HonestProgress(fraction: Float?, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(3.dp).background(reel.line)) {
        if (fraction != null) Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(reel.ember))
        else {
            val t = rememberInfiniteTransition(label = "ind")
            val x by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "x")
            BoxWithConstraints(Modifier.fillMaxSize()) { Box(Modifier.offset(x = maxWidth * (x * 1.3f - 0.3f)).fillMaxHeight().width(maxWidth * 0.3f).background(reel.ember)) }
        }
    }
}

@Composable
fun StatusDot(color: Color, pulse: Boolean = false) {
    val a = if (pulse) { val t = rememberInfiniteTransition(label = "p"); t.animateFloat(.3f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "a").value } else 1f
    Box(Modifier.size(8.dp).graphicsLayer { alpha = a }.clip(CircleShape).background(color))
}

@Composable
fun EmptyState(title: String, hint: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(44.dp).border(1.dp, reel.line, CircleShape), contentAlignment = Alignment.Center) { Box(Modifier.size(10.dp).clip(CircleShape).background(reel.ember.copy(alpha = .6f))) }
        Spacer(Modifier.height(16.dp)); Text(title, style = Type.title, color = reel.ink)
        Spacer(Modifier.height(6.dp)); Text(hint, style = Type.small, color = reel.muted)
        if (action != null) { Spacer(Modifier.height(16.dp)); action() }
    }
}

@Composable
fun LabeledField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, lines: Int = 1, number: Boolean = false, hint: String = "", enabled: Boolean = true, secret: Boolean = false) {
    Column(modifier) {
        MonoLabel(label); Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().border(1.dp, reel.line, RoundedCornerShape(2.dp)).background(reel.surface).padding(horizontal = 12.dp, vertical = 10.dp)) {
            androidx.compose.foundation.text.BasicTextField(
                value, onChange, enabled = enabled, textStyle = Type.body.copy(color = reel.ink), cursorBrush = androidx.compose.ui.graphics.SolidColor(reel.ember),
                minLines = lines, maxLines = if (lines == 1) 1 else 12, singleLine = lines == 1,
                keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
                visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
                decorationBox = { inner -> if (value.isEmpty() && hint.isNotEmpty()) Text(hint, style = Type.body, color = reel.muted.copy(alpha = .6f)); inner() },
            )
        }
    }
}

@Composable
fun Chips(options: List<String>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier, enabled: (String) -> Boolean = { true }) {
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(options) { _, o ->
            val on = o == selected; val en = enabled(o)
            Box(Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(2.dp)).border(1.dp, if (on) reel.ember else reel.line, RoundedCornerShape(2.dp)).background(if (on) reel.ember.copy(alpha = .14f) else Color.Transparent)
                .clickable(enabled = en, role = Role.RadioButton) { onSelect(o) }.semantics { this.selected = on }.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text(o, style = Type.small, color = if (!en) reel.muted.copy(alpha = .4f) else if (on) reel.ember else reel.ink)
            }
        }
    }
}

/** Native Media3 player (not a WebView). */
@Composable
fun VideoPlayer(uri: Uri?, modifier: Modifier = Modifier, controls: Boolean = true) {
    val ctx = LocalContext.current
    val player = remember { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(Unit) { onDispose { player.release() } }
    LaunchedEffect(uri) { if (uri != null) { player.setMediaItem(MediaItem.fromUri(uri)); player.prepare() } else player.clearMediaItems() }
    AndroidView(factory = { PlayerView(it).apply { this.player = player; useController = controls; setShutterBackgroundColor(android.graphics.Color.BLACK) } }, modifier = modifier.background(Color.Black),
        update = { it.useController = controls })
}

@Composable
fun Monitor(modifier: Modifier = Modifier, aspect: Float = 16f / 9f, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.fillMaxWidth().aspectRatio(aspect).background(Color.Black).border(1.dp, reel.line), contentAlignment = Alignment.Center, content = content)
}

fun fmtTime(ms: Long): String { val s = ms / 1000; val t = (ms % 1000) / 100; return "%d:%02d.%d".format(s / 60, s % 60, t) }
fun fmtBytes(b: Long): String = when { b >= 1 shl 30 -> "%.1f GB".format(b / 1073741824.0); b >= 1 shl 20 -> "%.1f MB".format(b / 1048576.0); b >= 1024 -> "%d KB".format(b / 1024); else -> "$b B" }
