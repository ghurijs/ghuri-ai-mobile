// Level 1 of docs/mobile-client.md, section 4: the screens take the app's own MaterialTheme (colours, type, shapes),
// so they match it with no setup; GhuriChatTheme overrides any of it.
package org.ghuri.ai.chat.compose

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

/** The chat's colours. [GhuriChatColors.from] derives them from a Material colour scheme. */
@Immutable
public data class GhuriChatColors(
    /** Buttons that act (Send, Confirm, Try again), links, the "Needs your OK" mark. */
    val accent: Color,
    val onAccent: Color,
    /** The tinted header of a confirm card, the selected conversation. */
    val accentContainer: Color,
    val background: Color,
    val onBackground: Color,
    /** Secondary text: subtitles, the footer, counts. */
    val muted: Color,
    val outline: Color,
    val userBubble: Color,
    val onUserBubble: Color,
    /** The composer's pill and the upload tray. */
    val composer: Color,
    /** Cards inside the conversation (confirm, full). */
    val card: Color,
    /** A step that finished. */
    val success: Color,
    /** A step that failed, a photo that did not upload. Used for nothing else. */
    val danger: Color,
    val warningContainer: Color,
    val warningBorder: Color,
    val warningIcon: Color,
    val dangerContainer: Color,
    val dangerBorder: Color,
) {
    public companion object {
        /** The chat's colours from the app's Material colour scheme (light or dark, read from its surface). */
        public fun from(scheme: ColorScheme): GhuriChatColors {
            val dark = scheme.surface.luminance() < 0.5f
            val accent = scheme.primary
            return GhuriChatColors(
                accent = accent,
                onAccent = scheme.onPrimary,
                accentContainer = accent.copy(alpha = if (dark) 0.18f else 0.07f).compositeOver(scheme.surface),
                background = scheme.surface,
                onBackground = scheme.onSurface,
                muted = scheme.onSurfaceVariant,
                outline = scheme.outlineVariant,
                userBubble = scheme.surfaceContainerHigh,
                onUserBubble = scheme.onSurface,
                composer = scheme.surfaceContainerHigh,
                card = if (dark) scheme.surfaceContainer else scheme.surface,
                success = if (dark) Color(0xFF6DD58C) else Color(0xFF1E8E3E),
                danger = scheme.error,
                warningContainer = if (dark) Color(0xFF3A3220) else Color(0xFFFFF8DC),
                warningBorder = if (dark) Color(0xFF7A6526) else Color(0xFFF2CF5B),
                warningIcon = if (dark) Color(0xFFF2CF5B) else Color(0xFF8A6A00),
                dangerContainer = scheme.error.copy(alpha = if (dark) 0.14f else 0.05f).compositeOver(scheme.surface),
                dangerBorder = scheme.error.copy(alpha = if (dark) 0.5f else 0.35f).compositeOver(scheme.surface),
            )
        }
    }
}

/** The chat's shapes. */
@Immutable
public data class GhuriChatShapes(
    val bubble: Shape = RoundedCornerShape(20.dp),
    val card: Shape = RoundedCornerShape(16.dp),
    val step: Shape = RoundedCornerShape(8.dp),
    val composer: Shape = RoundedCornerShape(28.dp),
    val button: Shape = CircleShape,
    val photo: Shape = RoundedCornerShape(12.dp),
)

private val LocalColors = staticCompositionLocalOf<GhuriChatColors?> { null }
private val LocalShapes = staticCompositionLocalOf { GhuriChatShapes() }

/**
 * Override the chat's colours or shapes for [content]. Without it the chat follows the app's [MaterialTheme], light
 * and dark included.
 */
@Composable
public fun GhuriChatTheme(
    colors: GhuriChatColors? = null,
    shapes: GhuriChatShapes = GhuriChatShapes(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalColors provides colors, LocalShapes provides shapes, content = content)
}

/** The chat's colours and shapes where they are drawn. */
public object GhuriChatTheme {
    public val colors: GhuriChatColors
        @Composable @ReadOnlyComposable
        get() = LocalColors.current ?: GhuriChatColors.from(MaterialTheme.colorScheme)

    public val shapes: GhuriChatShapes
        @Composable @ReadOnlyComposable
        get() = LocalShapes.current
}
