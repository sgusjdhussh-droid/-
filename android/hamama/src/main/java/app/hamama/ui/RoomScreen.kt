package app.hamama.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.hamama.net.BODY_MAX
import app.hamama.net.Message

/** Distinct pastel per anonymous author, stable for the session. */
private fun colorFor(seed: Int): Brush {
    val hue = (seed * 137.508f) % 360f
    return Brush.linearGradient(
        listOf(
            Color.hsl(hue, 0.62f, 0.62f),
            Color.hsl((hue + 28f) % 360f, 0.66f, 0.52f),
        ),
    )
}

@Composable
fun RoomScreen(
    state: UiState,
    onDraft: (String) -> Unit,
    onSend: () -> Unit,
    onReact: (String, String) -> Unit,
    onReply: (Message?) -> Unit,
    onReport: (String, String) -> Unit,
    onRotate: () -> Unit,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()

    // Which message is being reported, if any. The dialog collects a reason
    // because a report with no category cannot be triaged.
    var pendingReport by remember { mutableStateOf<Message?>(null) }

    // Stay pinned to the newest message as the room moves.
    LaunchedEffect(state.messages.size, state.typingWho) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {

            /* Header: who you are, who is here, and an escape hatch to a new name. */
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        state.lobby?.rooms?.firstOrNull()?.titleAr ?: "الغرفة العامة",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        buildString {
                            append(if (state.connected) "متصل" else "بيحاول يتصل…")
                            append(" · ")
                            append("${state.online} موجودين")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onRotate) {
                    Text(
                        state.me?.pseudonym?.let { "انت: $it" } ?: "اسم جديد",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                    )
                }
            }

            state.notice?.let { notice ->
                val bg = when (notice.kind) {
                    UiState.Notice.Kind.Support -> MaterialTheme.colorScheme.primaryContainer
                    UiState.Notice.Kind.Warning -> MaterialTheme.colorScheme.surfaceVariant
                    UiState.Notice.Kind.Error -> MaterialTheme.colorScheme.errorContainer
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(bg)
                        .padding(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        notice.text,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismissNotice, modifier = Modifier.size(24.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "إغلاق",
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            /* Feed */
            Box(Modifier.weight(1f)) {
                if (state.messages.isEmpty()) {
                    Text(
                        "الغرفة لسه فاضية. ابدأ انت — قول حاجة عن يومك.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    )
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.messages, key = { it.id }) { message ->
                        MessageBubble(
                            message = message,
                            mine = message.author?.id == state.me?.id,
                            onReact = onReact,
                            onReply = onReply,
                            onReport = { pendingReport = it },
                        )
                    }
                }
            }

            /* Composer */
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(
                    state.typingWho?.let { "$it بيكتب…" } ?: " ",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                state.replyTo?.let { replied ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "بترد على ${replied.author?.pseudonym ?: "مجهول"}: " +
                                replied.body.take(50),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { onReply(null) }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "إلغاء الرد", Modifier.size(16.dp))
                        }
                    }
                }

                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = state.draft,
                        onValueChange = onDraft,
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("اكتب اللي في دماغك…", style = MaterialTheme.typography.bodyMedium) },
                        shape = RoundedCornerShape(14.dp),
                        maxLines = 5,
                        isError = state.draft.length > BODY_MAX,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    )
                    IconButton(
                        onClick = onSend,
                        enabled = state.draft.isNotBlank() && state.draft.length <= BODY_MAX && state.connected,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (state.draft.isNotBlank() && state.connected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                            ),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = "إرسال",
                            tint = if (state.draft.isNotBlank() && state.connected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }
    }

    pendingReport?.let { target ->
        ReportDialog(
            excerpt = target.body.take(80),
            onDismiss = { pendingReport = null },
            onSubmit = { reason ->
                onReport(target.id, reason)
                pendingReport = null
            },
        )
    }
}

private val QUICK = listOf("🤍", "🫂", "😢", "💪", "😂")

@Composable
private fun MessageBubble(
    message: Message,
    mine: Boolean,
    onReact: (String, String) -> Unit,
    onReply: (Message?) -> Unit,
    onReport: (Message) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.Start else Arrangement.End,
    ) {
        Column(
            Modifier.widthIn(max = 300.dp),
            horizontalAlignment = if (mine) Alignment.Start else Alignment.End,
        ) {
            Text(
                if (mine) "انت" else message.author?.pseudonym ?: "مجهول",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )

            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colorFor(message.author?.avatarSeed ?: 0)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        (message.author?.pseudonym ?: "؟").trim().firstOrNull()?.toString() ?: "؟",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Column(
                    Modifier
                        .clip(
                            RoundedCornerShape(
                                topStart = 14.dp,
                                topEnd = 14.dp,
                                bottomStart = if (mine) 14.dp else 4.dp,
                                bottomEnd = if (mine) 4.dp else 14.dp,
                            ),
                        )
                        .background(
                            if (mine) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surface,
                        )
                        .clickable { onReply(message) }
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                ) {
                    message.replyTo?.let { parent ->
                        Text(
                            "${parent.pseudonym}: ${parent.excerpt}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    Text(message.body, style = MaterialTheme.typography.bodyLarge)
                }
            }

            Row(
                Modifier.padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                message.reactions.forEach { reaction ->
                    Text(
                        "${reaction.emoji} ${reaction.count}",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (reaction.mine) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surface,
                            )
                            .clickable { onReact(message.id, reaction.emoji) }
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
                QUICK.forEach { emoji ->
                    Text(
                        emoji,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onReact(message.id, emoji) }
                            .padding(horizontal = 3.dp, vertical = 2.dp),
                    )
                }

                // Reporting someone else's message is the one moderation tool a
                // user needs. It is deliberately quiet (a small flag, not a
                // prominent button) so it does not dominate a support space,
                // but it must be reachable: an unreportable room has no safety.
                if (!mine) {
                    Text(
                        "⚑",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onReport(message) }
                            .padding(horizontal = 3.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}

/**
 * Report reasons the server accepts.
 *
 * Kept in sync with the allow-list in server/src/hub.ts. An unknown reason is
 * rejected server-side, so the UI must never offer one that would be refused.
 */
private val REPORT_REASONS = listOf(
    "harassment" to "تحرّش أو تنمّر",
    "self_harm" to "حد في خطر على نفسه",
    "hate" to "كلام كراهية",
    "sexual" to "محتوى جنسي",
    "violence" to "تهديد أو عنف",
    "spam" to "سبام أو إعلانات",
    "other" to "حاجة تانية",
)

@Composable
private fun ReportDialog(
    excerpt: String,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("بلّغ عن الرسالة") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "«$excerpt»",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "اختار السبب. فريق المراجعة هيشوف البلاغ، وصاحب الرسالة مش هيعرف مين بلّغ.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    REPORT_REASONS.forEach { (code, label) ->
                        Text(
                            label,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(9.dp))
                                .clickable { onSubmit(code) }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        },
    )
}
