package com.example.ui.sheets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.example.data.local.DraftEntity
import com.example.data.model.ActionSubmitState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.snapshotFlow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryComposerBottomSheet(
    topicTitle: String,
    submitState: ActionSubmitState,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
    topicId: String = "",
    drafts: List<DraftEntity> = emptyList(),
    onSaveDraft: (contentHtml: String, contentText: String) -> Unit = { _, _ -> },
    onDeleteDraft: (Long) -> Unit = {},
    onDeleteDraftsForTopic: () -> Unit = {}
) {
    var value by remember { mutableStateOf(TextFieldValue("")) }
    var showDraftsSheet by remember { mutableStateOf(false) }
    var draftBannerDismissed by remember { mutableStateOf(false) }
    val isSubmitting = submitState is ActionSubmitState.Submitting
    val error = (submitState as? ActionSubmitState.Error)?.message

    val topicDrafts = remember(drafts, topicId) {
        if (topicId.isBlank()) emptyList() else drafts.filter { it.topicId == topicId }
    }
    val latestTopicDraft = topicDrafts.firstOrNull()

    // 2 saniye debounce ile otomatik taslak kaydı
    LaunchedEffect(topicId) {
        if (topicId.isBlank()) return@LaunchedEffect
        snapshotFlow { value.text }
            .collectLatest { text ->
                if (text.isBlank()) return@collectLatest
                delay(2000L)
                onSaveDraft(text, text)
            }
    }

    // Submit başarılı olunca taslakları temizle
    LaunchedEffect(submitState) {
        if (submitState is ActionSubmitState.Success) {
            onDeleteDraftsForTopic()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = topicTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { showDraftsSheet = true }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.List,
                        contentDescription = "Taslaklar"
                    )
                }
            }
            if (latestTopicDraft != null && !draftBannerDismissed && value.text.isBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.medium
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Önceki taslak (${minutesAgo(latestTopicDraft.savedAtMs)} dk önce)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            value = TextFieldValue(latestTopicDraft.contentText)
                            draftBannerDismissed = true
                        }) { Text("Geri Yükle") }
                        TextButton(onClick = {
                            onDeleteDraft(latestTopicDraft.id)
                            draftBannerDismissed = true
                        }) { Text("Sil") }
                        TextButton(onClick = { draftBannerDismissed = true }) { Text("Yoksay") }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FormatChip("bkz") { value = value.insert("bkz ", "") }
                FormatChip("hede") { value = value.insert("hede ", "") }
                FormatChip("gizli bkz") { value = value.insert("(bkz: ", ")") }
                FormatChip("link") { value = value.insert("[", "]") }
                FormatChip("spoiler") { value = value.insert("spoiler: ", "") }
            }
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp),
                placeholder = {
                    Text(
                        "Entry içeriğini yaz...",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                maxLines = 12,
                textStyle = MaterialTheme.typography.bodyLarge,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline
                )
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "${value.text.length} karakter",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (error != null) {
                    Text(
                        error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss, enabled = !isSubmitting) {
                    Text("İptal")
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { onSubmit(value.text) },
                    enabled = value.text.isNotBlank() && !isSubmitting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text("Entry Gönder")
                    }
                }
            }
        }
    }

    if (showDraftsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDraftsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Taslaklar",
                    style = MaterialTheme.typography.titleMedium
                )
                if (drafts.isEmpty()) {
                    Text(
                        text = "Kayıtlı taslak yok.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 400.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(drafts, key = { it.id }) { draft ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = draft.topicTitle,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = "${minutesAgo(draft.savedAtMs)} dk önce",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(onClick = {
                                        value = TextFieldValue(draft.contentText)
                                        showDraftsSheet = false
                                    }) { Text("Geri Yükle") }
                                    TextButton(onClick = { onDeleteDraft(draft.id) }) { Text("Sil") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun minutesAgo(savedAtMs: Long): Long {
    val diff = System.currentTimeMillis() - savedAtMs
    return (diff / 60_000L).coerceAtLeast(0L)
}

@Composable
private fun FormatChip(label: String, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text(label) },
        colors = AssistChipDefaults.assistChipColors(
            labelColor = MaterialTheme.colorScheme.onSurfaceVariant
        )
    )
}

private fun TextFieldValue.insert(prefix: String, suffix: String): TextFieldValue {
    val start = selection.start.coerceAtLeast(0)
    val end = selection.end.coerceAtLeast(start)
    val newText = text.substring(0, start) + prefix +
        text.substring(start, end) + suffix + text.substring(end)
    return copy(
        text = newText,
        selection = TextRange(start + prefix.length + (end - start))
    )
}
