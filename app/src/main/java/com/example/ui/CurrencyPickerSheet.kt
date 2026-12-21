package com.example.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AppLanguage
import com.example.model.CurrencyInfo
import com.example.model.SupportedCurrencies
import com.example.ui.theme.JetBrainsMonoFamily
import java.text.Normalizer
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CurrencySelectorField(
    label: String,
    pickerTitle: String,
    selectedCode: String,
    currencies: List<CurrencyInfo>,
    appLanguage: AppLanguage,
    onCurrencySelected: (String) -> Unit,
    testTagPrefix: String,
) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    val selectedInfo = remember(selectedCode) { SupportedCurrencies.findByCode(selectedCode) }
    val fieldShape = RoundedCornerShape(16.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(fieldShape)
            .clickable(
                role = Role.Button,
                onClickLabel = pickerTitle,
                onClick = { showPicker = true },
            )
            .semantics(mergeDescendants = true) {}
            .testTag("${testTagPrefix}_dropdown"),
    ) {
        OutlinedTextField(
            value = "${selectedInfo.flag}  ${selectedInfo.code} — ${selectedInfo.displayName(appLanguage)}",
            onValueChange = {},
            enabled = false,
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = {
                Icon(
                    imageVector = Icons.Rounded.ArrowDropDown,
                    contentDescription = null,
                )
            },
            colors = OutlinedTextFieldDefaults.colors(
                disabledTextColor = MaterialTheme.colorScheme.onSurface,
                disabledBorderColor = MaterialTheme.colorScheme.outline,
                disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledContainerColor = MaterialTheme.colorScheme.surface,
            ),
            shape = fieldShape,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (showPicker) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showPicker = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            modifier = Modifier.testTag("${testTagPrefix}_picker_modal"),
        ) {
            CurrencyPickerSheetContent(
                title = pickerTitle,
                selectedCode = selectedCode,
                currencies = currencies,
                appLanguage = appLanguage,
                testTagPrefix = testTagPrefix,
                onCurrencySelected = { code ->
                    showPicker = false
                    onCurrencySelected(code)
                },
                onClose = { showPicker = false },
            )
        }
    }
}

@Composable
private fun CurrencyPickerSheetContent(
    title: String,
    selectedCode: String,
    currencies: List<CurrencyInfo>,
    appLanguage: AppLanguage,
    testTagPrefix: String,
    onCurrencySelected: (String) -> Unit,
    onClose: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    val filtered = remember(query, currencies, appLanguage) {
        filterCurrencies(currencies, query, appLanguage)
    }

    LaunchedEffect(Unit) {
        if (query.isEmpty()) {
            val selectedIndex = filtered.indexOfFirst { it.code.equals(selectedCode, ignoreCase = true) }
            if (selectedIndex > 0) {
                listState.scrollToItem(selectedIndex)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = pluralStringResource(
                        R.plurals.picker_count_label,
                        filtered.size,
                        filtered.size,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.testTag("${testTagPrefix}_picker_close"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.picker_close),
                )
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(32) },
            placeholder = { Text(stringResource(R.string.picker_search_hint)) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                )
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = { query = "" },
                        modifier = Modifier.testTag("${testTagPrefix}_search_clear"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Clear,
                            contentDescription = stringResource(R.string.picker_clear_search),
                        )
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .testTag("${testTagPrefix}_search_input"),
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 36.dp, horizontal = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.picker_empty_results),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 420.dp)
                    .testTag("${testTagPrefix}_picker_list"),
            ) {
                items(filtered, key = { it.code }) { currency ->
                    val isSelected = currency.code.equals(selectedCode, ignoreCase = true)
                    CurrencyPickerRow(
                        currency = currency,
                        appLanguage = appLanguage,
                        isSelected = isSelected,
                        onClick = { onCurrencySelected(currency.code) },
                        testTag = "${testTagPrefix}_option_${currency.code}",
                    )
                }
            }
        }
    }
}

@Composable
private fun CurrencyPickerRow(
    currency: CurrencyInfo,
    appLanguage: AppLanguage,
    isSelected: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    Surface(
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        modifier = Modifier
            .fillMaxWidth()
            .semantics { selected = isSelected }
            .clickable(onClick = onClick)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = currency.flag,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = currency.code,
                style = MaterialTheme.typography.titleMedium,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
            Text(
                text = currency.displayName(appLanguage),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            currency.symbol?.let { symbol ->
                Text(
                    text = symbol,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = JetBrainsMonoFamily,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")

internal fun normalizeForSearch(input: String): String {
    val decomposed = Normalizer.normalize(input.trim().lowercase(Locale.ROOT), Normalizer.Form.NFD)
    return DIACRITICS_REGEX.replace(decomposed, "")
}

internal fun filterCurrencies(
    currencies: List<CurrencyInfo>,
    rawQuery: String,
    appLanguage: AppLanguage,
): List<CurrencyInfo> {
    val needle = normalizeForSearch(rawQuery)
    if (needle.isEmpty()) return currencies
    return currencies.filter { currency ->
        currency.code.lowercase(Locale.ROOT).contains(needle) ||
            normalizeForSearch(currency.displayName(appLanguage)).contains(needle) ||
            normalizeForSearch(currency.nameEn).contains(needle) ||
            normalizeForSearch(currency.nameEs).contains(needle)
    }
}
