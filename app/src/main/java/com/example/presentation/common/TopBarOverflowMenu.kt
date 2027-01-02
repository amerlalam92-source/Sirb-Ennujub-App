package com.example.presentation.common

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.example.R

const val TOP_BAR_OVERFLOW_MENU_BUTTON_TAG = "top_bar_overflow_menu_button"

data class TopBarMenuItem(
    val label: String,
    val icon: ImageVector? = null,
    val testTag: String,
    val onClick: () -> Unit,
    val destructive: Boolean = false,
    val enabled: Boolean = true
)

/**
 * Reusable overflow menu button (MoreVert + DropdownMenu) for [CustomTopAppBar].
 * Contains no business logic; callers supply labels, icons, testTags, and callbacks.
 */
@Composable
fun TopBarOverflowMenu(
    items: List<TopBarMenuItem>,
    modifier: Modifier = Modifier,
    buttonTestTag: String = TOP_BAR_OVERFLOW_MENU_BUTTON_TAG
) {
    if (items.isEmpty()) return

    var expanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.testTag(buttonTestTag)
        ) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(id = R.string.action_more_options),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            items.forEach { item ->
                val itemColor = if (item.destructive) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
                val iconColor = if (item.destructive) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                DropdownMenuItem(
                    text = { Text(text = item.label) },
                    leadingIcon = item.icon?.let { icon ->
                        {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = iconColor
                            )
                        }
                    },
                    enabled = item.enabled,
                    colors = MenuDefaults.itemColors(
                        textColor = itemColor,
                        leadingIconColor = iconColor
                    ),
                    onClick = {
                        expanded = false
                        item.onClick()
                    },
                    modifier = Modifier.testTag(item.testTag)
                )
            }
        }
    }
}
