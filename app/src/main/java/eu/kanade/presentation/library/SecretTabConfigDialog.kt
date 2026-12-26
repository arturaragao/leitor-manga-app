package eu.kanade.presentation.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.category.visualName
import eu.kanade.tachiyomi.extension.model.Extension
import tachiyomi.domain.category.model.Category
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource

// KMK -->
@Composable
fun SecretTabConfigDialog(
    categories: List<Category>,
    selectedCategoryIds: Set<Long>,
    installedExtensions: List<Extension.Installed>,
    selectedExtensionPkgs: Set<String>,
    onDismissRequest: () -> Unit,
    onConfirm: (Set<String>, Set<String>) -> Unit,
) {
    val userCategories = remember(categories) { categories.filterNot(Category::isSystemCategory) }
    val sortedExtensions = remember(installedExtensions) {
        installedExtensions.sortedBy { it.name.lowercase() }
    }
    val selectedIds = remember(selectedCategoryIds) {
        selectedCategoryIds.toMutableStateList()
    }
    val selectedPkgs = remember(selectedExtensionPkgs) {
        selectedExtensionPkgs.toMutableStateList()
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Text(text = stringResource(KMR.strings.action_configure_secret_tab))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(KMR.strings.secret_tab_config_description),
                    style = MaterialTheme.typography.bodyMedium,
                )
                HorizontalDivider()
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    item(key = "header_categories") {
                        Text(
                            text = stringResource(KMR.strings.secret_tab_categories_section),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    if (userCategories.isEmpty()) {
                        item(key = "empty_categories") {
                            Text(
                                text = stringResource(MR.strings.information_empty_category),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 4.dp),
                            )
                        }
                    } else {
                        items(userCategories, key = { "cat_${it.id}" }) { category ->
                            val isChecked = category.id in selectedIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (isChecked) {
                                            selectedIds.remove(category.id)
                                        } else {
                                            selectedIds.add(category.id)
                                        }
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { checked ->
                                        if (checked) {
                                            if (!isChecked) selectedIds.add(category.id)
                                        } else {
                                            selectedIds.remove(category.id)
                                        }
                                    },
                                )
                                Text(
                                    text = category.visualName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        }
                    }

                    item(key = "header_extensions") {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                        Text(
                            text = stringResource(KMR.strings.secret_tab_extensions_section),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    items(sortedExtensions, key = { "ext_${it.pkgName}" }) { ext ->
                        val isChecked = ext.pkgName in selectedPkgs
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (isChecked) {
                                        selectedPkgs.remove(ext.pkgName)
                                    } else {
                                        selectedPkgs.add(ext.pkgName)
                                    }
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = { checked ->
                                    if (checked) {
                                        if (!isChecked) selectedPkgs.add(ext.pkgName)
                                    } else {
                                        selectedPkgs.remove(ext.pkgName)
                                    }
                                },
                            )
                            Text(
                                text = ext.name,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(
                        selectedIds.map { it.toString() }.toSet(),
                        selectedPkgs.toSet(),
                    )
                    onDismissRequest()
                },
            ) {
                Text(text = stringResource(MR.strings.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
    )
}
// KMK <--
