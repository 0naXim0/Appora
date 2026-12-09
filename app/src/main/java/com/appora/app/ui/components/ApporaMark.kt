package com.appora.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.appora.app.R

/**
 * The Appora mark, drawn exactly like the installed launcher icon: the same
 * adaptive-icon layers ([R.drawable.ic_launcher_background] under
 * [R.drawable.ic_launcher_foreground]) cropped the same way.
 *
 * An adaptive icon is a 108 dp canvas of which the launcher's mask shows the
 * central 72 dp — drawing both layers at 1.5× the tile and cropping to the
 * circle reproduces that geometry, so the mark in the About card or the
 * onboarding is pixel-for-pixel the icon on the home screen, not a lookalike
 * monogram.
 */
@Composable
fun ApporaMark(
    modifier: Modifier = Modifier,
    size: Dp = 52.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape),
        contentAlignment = Alignment.Center
    ) {
        // 108 dp canvas / 72 dp visible zone of an adaptive icon.
        val canvasScale = 1.5f
        Image(
            painter = painterResource(R.drawable.ic_launcher_background),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(canvasScale)
        )
        Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(canvasScale)
        )
    }
}
