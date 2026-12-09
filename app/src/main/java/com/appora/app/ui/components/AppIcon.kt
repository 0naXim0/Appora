package com.appora.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImagePainter.State.Empty
import coil.compose.AsyncImagePainter.State.Error
import coil.compose.AsyncImagePainter.State.Loading
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.appora.app.ui.theme.InterFamily
import com.appora.app.ui.theme.brandGradient
import kotlinx.coroutines.flow.first

/**
 * App icon with a full fallback chain; never a fake icon.
 *
 * The icon comes, in order, from (1) the local IPA itself when
 * [ipaLocation] is given (a file path or `content://` URI of the package),
 * (2) store artwork [url], and (3) a letter monogram when neither is
 * available or loading fails. A package whose icon cannot be extracted
 * (for example behind a provider that only offers a stream) therefore
 * still shows its real store icon instead of letters.
 */
@Composable
fun AppIcon(
    url: String,
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    corner: Dp = 14.dp,
    ipaLocation: String? = null
) {
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        // Falls back one step when the current stage fails to load: the
        // package's own icon first, then the store artwork, then letters.
        var ipaFailed by remember(ipaLocation, url) { mutableStateOf(false) }
        val model: Any? = when {
            !ipaLocation.isNullOrBlank() && !ipaFailed -> IpaIconModel(ipaLocation)
            url.isNotBlank() -> url
            else -> null
        }
        if (model == null) {
            Monogram(name = name, size = size, corner = corner)
        } else {
            // The painter pattern (instead of SubcomposeAsyncImage) avoids a
            // subcomposition per list item, which is one of the biggest causes
            // of scroll jank on mid-range devices.
            val density = LocalDensity.current
            val pixels = with(density) { size.roundToPx() }
            val painter = rememberAsyncImagePainter(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(model)
                    // No crossfade: a fade on every icon that scrolls into
                    // view is an animation per row — visible flicker while
                    // scrolling, on top of the work it costs. The icon swaps
                    // in place of the static placeholder instead.
                    .crossfade(false)
                    // Decode at the on-screen size, not the CDN artwork's full
                    // resolution: ~10x less memory per icon.
                    .size(pixels)
                    .build()
            )
            when (painter.state) {
                is Loading, is Empty -> IconPlaceholder(size, corner)
                is Error -> {
                    if (model is IpaIconModel && url.isNotBlank()) {
                        // The package has no readable icon; its store artwork
                        // is the next best thing.
                        LaunchedEffect(model) { ipaFailed = true }
                        IconPlaceholder(size, corner)
                    } else {
                        Monogram(name = name, size = size, corner = corner)
                    }
                }
                else -> Image(
                    painter = painter,
                    contentDescription = name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(size)
                        .clip(RoundedCornerShape(corner))
                )
            }
        }
    }
}

@Composable
fun Monogram(name: String, size: Dp, corner: Dp) {
    val letters = name.split(' ', '-', '_')
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercase() }
        .ifEmpty { "A" }
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(brandGradient()),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = letters,
            color = Color.White,
            fontFamily = InterFamily,
            fontWeight = FontWeight.W700,
            fontSize = (size.value * 0.34).sp,
            maxLines = 1,
            overflow = TextOverflow.Clip
        )
    }
}

/**
 * The quiet stand-in while an icon loads. Deliberately NOT a shimmer: every
 * shimmer is an infinite animation, and a list of still-loading icons used
 * to run dozens of them at once — the single biggest source of scroll jank.
 * A static box reads as "loading" without animating at all.
 */
@Composable
private fun IconPlaceholder(size: Dp, corner: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    )
}

@Composable
fun AppIconSmall(url: String, name: String, modifier: Modifier = Modifier) {
    AppIcon(url = url, name = name, modifier = modifier, size = 44.dp, corner = 11.dp)
}

@Composable
fun AppIconLarge(url: String, name: String, modifier: Modifier = Modifier) {
    AppIcon(url = url, name = name, modifier = modifier, size = 96.dp, corner = 24.dp)
}

@Composable
fun AppIconTiny(url: String, name: String, modifier: Modifier = Modifier) {
    AppIcon(url = url, name = name, modifier = modifier, size = 32.dp, corner = 8.dp)
}

@Composable
fun TextPill(
    text: String,
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.surfaceVariant,
    content: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(container)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            color = content,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
