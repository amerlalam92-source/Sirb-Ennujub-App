package com.example.presentation.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R

/**
 * مزود محلي لدالة النقر على زر تكبير/تصغير الواجهة (Zoom)
 */
val LocalOnZoomClick = staticCompositionLocalOf<() -> Unit> { {} }

/**
 * Calculates the maximum width (in dp) allowed for the trailing actions region
 * in [CustomTopAppBar], guaranteeing room for the centered title on narrow screens.
 */
internal fun maxTopBarActionsWidthDp(
    barWidthDp: Float,
    maxFraction: Float = 0.45f
): Float = (barWidthDp * maxFraction).coerceAtLeast(48f)

/**
 * شريط تطبيق علوي موحد ومخصص لجميع الشاشات
 * يعالج مشكلة اقتطاع النصوص في المكون القياسي TopAppBar عبر مرونة الارتفاع ودعم تكبير الخط
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CustomTopAppBar(
    title: String,
    subtitle: String? = null,
    logo: @Composable (() -> Unit)? = null,
    navigationIcon: @Composable (() -> Unit)? = null,
    onZoomClick: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val effectiveOnZoomClick = onZoomClick ?: LocalOnZoomClick.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val maxActionsWidth = maxTopBarActionsWidthDp(maxWidth.value).dp
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .heightIn(min = 64.dp)
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
            // Leading Icon (Menu, Back, etc.)
            if (navigationIcon != null) {
                Box(
                    modifier = Modifier.size(48.dp),
                    contentAlignment = Alignment.Center
                ) { navigationIcon() }
            } else {
                Spacer(modifier = Modifier.width(48.dp))
            }

            // Center: Title + Subtitle (+ optional logo)
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (logo != null) {
                    logo()
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Column(
                    modifier = Modifier.weight(1f, fill = false),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 2
                        )
                    }
                }
            }

                // Trailing Actions (capped at <= 45% of bar width so the title never collapses)
                FlowRow(
                    modifier = Modifier.widthIn(max = maxActionsWidth),
                    horizontalArrangement = Arrangement.End,
                    verticalArrangement = Arrangement.Center
                ) {
                    IconButton(
                        onClick = effectiveOnZoomClick,
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .testTag("top_bar_zoom_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ZoomIn,
                            contentDescription = stringResource(id = R.string.action_ui_scale),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    actions()
                }
            }
        }
    }
}
