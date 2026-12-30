package com.tether.d7100.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tether.d7100.camera.CameraObject
import com.tether.d7100.camera.CameraRepository
import com.tether.d7100.camera.ObjectKind

/** Scales down slightly while pressed, with a springy release. */
@Composable
fun Pressable(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    scaleDown: Float = 0.95f,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) scaleDown else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 1100f),
        label = "pressScale"
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            ),
        content = content
    )
}

enum class CapsuleStyle { PRIMARY, SECONDARY, DARK }

@Composable
fun CapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    style: CapsuleStyle = CapsuleStyle.PRIMARY
) {
    val shape = RoundedCornerShape(28.dp)
    val bg = when (style) {
        CapsuleStyle.PRIMARY -> if (enabled) Blue else Blue.copy(alpha = 0.35f)
        CapsuleStyle.SECONDARY -> if (enabled) Card else Card.copy(alpha = 0.6f)
        CapsuleStyle.DARK -> if (enabled) Ink else Ink.copy(alpha = 0.35f)
    }
    val fg = when (style) {
        CapsuleStyle.SECONDARY -> if (enabled) Ink else Sub
        else -> Color.White
    }
    Pressable(
        modifier = modifier,
        enabled = enabled && !loading,
        scaleDown = 0.97f,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .background(bg, shape)
                .then(if (style == CapsuleStyle.SECONDARY) Modifier.border(1.dp, Hair, shape) else Modifier)
                .padding(horizontal = 22.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (loading) {
                CircularProgressIndicator(
                    color = fg,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(10.dp))
            }
            Text(
                text = text,
                color = fg,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun TetherCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(22.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(28.dp)
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .shadow(
                elevation = 14.dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.05f),
                spotColor = Color.Black.copy(alpha = 0.08f)
            )
            .clip(shape)
            .background(Card)
            .then(
                if (onClick != null) Modifier.clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onClick
                ) else Modifier
            )
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun StatusDot(color: Color, pulsing: Boolean = false, size: Dp = 9.dp) {
    val transition = rememberInfiniteTransition(label = "dot")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
        label = "dotAlpha"
    )
    Box(
        Modifier
            .size(size)
            .graphicsLayer { this.alpha = if (pulsing) alpha else 1f }
            .background(color, CircleShape)
    )
}

fun kindTint(kind: ObjectKind): Color = when (kind) {
    ObjectKind.JPEG -> Blue
    ObjectKind.RAW -> Orange
    ObjectKind.VIDEO -> Purple
    ObjectKind.OTHER -> Sub
}

@Composable
fun KindBadge(kind: ObjectKind, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    val tint = kindTint(kind)
    Box(
        modifier = modifier
            .size(size)
            .background(tint.copy(alpha = 0.12f), RoundedCornerShape(size * 0.32f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = kind.badge,
            color = tint,
            fontSize = (size.value * 0.24f).sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.2.sp
        )
    }
}

/**
 * Grid thumbnail: shows the camera's small GetThumb image first, then silently upgrades to the
 * sharper Nikon large thumbnail (0x90C4) when [hiEnabled] is true (i.e. the catalog scan is done
 * so the extra USB traffic no longer delays it). Without 0x90C4 support the small thumb stays.
 */
@Composable
fun AsyncThumb(
    obj: CameraObject,
    repo: CameraRepository,
    modifier: Modifier = Modifier,
    hiEnabled: Boolean = false,
    contentScale: ContentScale = ContentScale.Crop
) {
    val handle = obj.handle
    var bmp by remember(handle) { mutableStateOf<ImageBitmap?>(null) }
    var hi by remember(handle) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(handle, hiEnabled) {
        if (bmp == null) bmp = repo.loadThumb(handle)
        if (hi == null && hiEnabled) {
            repo.loadHiThumb(obj, allowFetch = true)?.let { hi = it }
        }
    }
    Box(modifier = modifier.background(Field)) {
        Crossfade(targetState = hi ?: bmp, animationSpec = tween(260), label = "thumb") { image ->
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = contentScale
                )
            }
        }
    }
}

@Composable
fun ThinProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = Ink,
    height: Dp = 4.dp
) {
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(200, easing = LinearEasing),
        label = "barProgress"
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(Color(0xFFE9E9EE), CircleShape)
    ) {
        Box(
            Modifier
                .fillMaxWidth(animated)
                .fillMaxHeight()
                .background(color, CircleShape)
        )
    }
}

@Composable
fun TetherToggle(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val track by androidx.compose.animation.animateColorAsState(
        targetValue = if (checked) Green else Color(0xFFE9E9EB),
        animationSpec = tween(200),
        label = "track"
    )
    val offset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 700f),
        label = "knob"
    )
    Pressable(
        modifier = Modifier.size(51.dp, 31.dp),
        scaleDown = 0.94f,
        onClick = { onCheckedChange(!checked) }
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(track, RoundedCornerShape(16.dp))
                .padding(2.dp)
        ) {
            Box(
                Modifier
                    .offsetX(offset)
                    .size(27.dp)
                    .shadow(2.dp, CircleShape)
                    .background(Color.White, CircleShape)
            )
        }
    }
}

private fun Modifier.offsetX(x: Dp): Modifier = this.then(Modifier.offset(x = x, y = 0.dp))

@Composable
fun CircleIconButton(
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    bg: Color = Card,
    tint: Color = Ink,
    enabled: Boolean = true,
    bordered: Boolean = true
) {
    Pressable(
        modifier = modifier.size(size),
        enabled = enabled,
        scaleDown = 0.9f,
        onClick = onClick
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (enabled) bg else bg.copy(alpha = 0.5f), CircleShape)
                .then(if (bordered) Modifier.border(1.dp, Hair.copy(alpha = 0.8f), CircleShape) else Modifier),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (enabled) tint else Sub.copy(alpha = 0.4f),
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(
        Modifier
            .then(modifier)
            .fillMaxWidth()
            .height(1.dp)
            .background(Hair.copy(alpha = 0.75f))
    )
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .background(Card, CircleShape)
                .border(1.dp, Hair.copy(alpha = 0.7f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = Sub, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Spacer(Modifier.height(6.dp))
        Text(
            text = subtitle,
            fontSize = 13.sp,
            color = Sub,
            textAlign = TextAlign.Center,
            lineHeight = 19.sp,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
    }
}

@Composable
fun ShimmerBox(modifier: Modifier = Modifier, shape: RoundedCornerShape = RoundedCornerShape(12.dp)) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val t by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(850), RepeatMode.Reverse),
        label = "shimmerT"
    )
    Box(
        modifier = modifier.background(
            androidx.compose.ui.graphics.lerp(Color(0xFFECECEF), Color(0xFFF7F7F9), t),
            shape
        )
    )
}

@Composable
fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 14.sp, color = Sub, modifier = Modifier.width(78.dp))
        Text(
            text = value,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = Ink,
            textAlign = TextAlign.End,
            lineHeight = 20.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

/** Text that cross-fades + springs when its value changes (used for live lens readouts). */
@Composable
fun AnimatedValueText(
    text: String,
    fontSize: androidx.compose.ui.unit.TextUnit,
    fontWeight: FontWeight = FontWeight.SemiBold,
    color: Color = Ink,
    modifier: Modifier = Modifier,
    letterSpacing: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified
) {
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            (fadeIn(tween(200)) + scaleIn(
                initialScale = 0.9f,
                animationSpec = spring(dampingRatio = 0.7f, stiffness = 500f)
            )) togetherWith fadeOut(tween(120))
        },
        label = "valueText",
        modifier = modifier
    ) { value ->
        Text(
            text = value,
            fontSize = fontSize,
            fontWeight = fontWeight,
            color = color,
            maxLines = 1,
            letterSpacing = letterSpacing
        )
    }
}
