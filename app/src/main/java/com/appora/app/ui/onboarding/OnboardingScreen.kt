package com.appora.app.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.appora.app.R
import com.appora.app.data.plist.string
import com.appora.app.ui.components.ApporaMark
import com.appora.app.ui.components.stringResourceCompat
import com.appora.app.ui.rememberContainer
import com.appora.app.ui.theme.AccentCyan
import com.appora.app.ui.theme.HeroContainer
import com.appora.app.ui.theme.HeroGradientDeep
import com.appora.app.ui.theme.HeroGradientEnd
import com.appora.app.ui.theme.HeroGradientStart
import com.appora.app.ui.theme.HeroMuted
import com.appora.app.ui.theme.HeroOn
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val container = rememberContainer()
    val scope = rememberCoroutineScope()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(HeroGradientDeep, HeroGradientStart, HeroGradientEnd)
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(28.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Spacer(Modifier.height(48.dp))
            // The real launcher icon — the same adaptive-icon layers the
            // home screen shows, so the first thing the user sees in Appora
            // is the mark they will see on their home screen.
            ApporaMark(size = 72.dp)
            Spacer(Modifier.height(24.dp))
            Text(
                text = stringResourceCompat(R.string.onboarding_title),
                style = MaterialTheme.typography.displayMedium,
                color = HeroOn
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResourceCompat(R.string.onboarding_body),
                style = MaterialTheme.typography.bodyLarge,
                color = HeroMuted
            )
            Spacer(Modifier.height(32.dp))

            OnboardingFeature(
                icon = Icons.Outlined.Search,
                title = stringResourceCompat(R.string.onboarding_feature_search_title),
                body = stringResourceCompat(R.string.onboarding_feature_search_body)
            )
            OnboardingFeature(
                icon = Icons.Outlined.AccountCircle,
                title = stringResourceCompat(R.string.onboarding_feature_account_title),
                body = stringResourceCompat(R.string.onboarding_feature_account_body)
            )
            OnboardingFeature(
                icon = Icons.Outlined.SystemUpdate,
                title = stringResourceCompat(R.string.onboarding_feature_versions_title),
                body = stringResourceCompat(R.string.onboarding_feature_versions_body)
            )
            OnboardingFeature(
                icon = Icons.AutoMirrored.Outlined.LibraryBooks,
                title = stringResourceCompat(R.string.onboarding_feature_library_title),
                body = stringResourceCompat(R.string.onboarding_feature_library_body)
            )

            Spacer(Modifier.height(32.dp))
            Button(
                onClick = {
                    scope.launch {
                        container.settingsRepository.setOnboardingDone(true)
                        onDone()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResourceCompat(R.string.onboarding_get_started), maxLines = 1)
            }
            TextButton(
                onClick = {
                    scope.launch {
                        container.settingsRepository.setOnboardingDone(true)
                        onDone()
                    }
                },
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Text(
                    stringResourceCompat(R.string.onboarding_skip),
                    color = HeroMuted
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun OnboardingFeature(icon: ImageVector, title: String, body: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(HeroContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(20.dp))
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 14.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = HeroOn
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = HeroMuted
            )
        }
    }
}
