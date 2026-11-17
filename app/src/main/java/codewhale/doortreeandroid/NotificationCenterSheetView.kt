package codewhale.doortreeandroid

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.key
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import codewhale.doortreeandroid.ui.theme.DoorTreeTheme
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal fun notificationTrayNotices(notices: List<NoticeItem>, unreadOnly: Boolean): List<NoticeItem> =
    notices.filter { !unreadOnly || it.isUnread }
        .sortedWith(compareByDescending<NoticeItem> { it.isUnread }
            .thenByDescending { it.sortDate ?: LocalDate.MIN }.thenByDescending { it.sentAt }.thenBy { it.id })

@Composable
fun NotificationCenterSheetView(tenantDataStore: TenantDataStore, onDismiss: () -> Unit) {
    var unreadOnly by rememberSaveable { mutableStateOf(false) }
    var visibleNoticeCount by rememberSaveable { mutableStateOf(10) }
    var selectedDocument by remember { mutableStateOf<DocumentItem?>(null) }
    var openingId by remember { mutableStateOf<String?>(null) }
    var markingRead by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val signingRequests = tenantDataStore.visibleNotificationSigningRequests
    val notices = notificationTrayNotices(tenantDataStore.visibleNotificationNotices, unreadOnly)
    val visible = notices.take(visibleNoticeCount)
    val deleteNotification: (String) -> Unit = { id ->
        scope.launch {
            try { tenantDataStore.dismissNotification(id) }
            catch (_: Exception) { error = L("notifications.delete_error") }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(DoorTreeTheme.backgroundPrimary)
            .padding(horizontal = DoorTreeTheme.screenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(L("notifications.title"), color = DoorTreeTheme.textPrimary, fontWeight = FontWeight.Bold, fontSize = 24.sp)
                Text(
                    if (tenantDataStore.unreadNotificationCount == 0) L("notifications.caught_up")
                    else LF("notifications.unread_count", tenantDataStore.unreadNotificationCount),
                    color = DoorTreeTheme.textSecondary, fontSize = 14.sp
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(systemIcon("xmark"), contentDescription = L("notifications.close"), tint = DoorTreeTheme.textSecondary)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = !unreadOnly, onClick = { unreadOnly = false; visibleNoticeCount = 10 }, label = { Text(L("notifications.all")) })
            FilterChip(selected = unreadOnly, onClick = { unreadOnly = true; visibleNoticeCount = 10 }, label = { Text(L("notifications.unread")) })
        }
        if (tenantDataStore.visibleNotificationNotices.any { it.isUnread }) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(enabled = !markingRead, onClick = {
                    markingRead = true
                    error = null
                    scope.launch {
                        try { tenantDataStore.markAllNoticesRead() }
                        catch (_: Exception) { error = L("notifications.mark_read_error") }
                        finally { markingRead = false }
                    }
                }) {
                    if (markingRead) CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Text(L("notifications.mark_notices_read"), fontSize = 12.sp)
                }
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            (error ?: tenantDataStore.leaseSigningError)?.let { message ->
                item(key = "error") { Text(message, color = DoorTreeTheme.destructive, fontSize = 13.sp) }
            }
            if (signingRequests.isNotEmpty()) {
                item(key = "signing") {
                    NotificationTraySection(L("notifications.needs_action"), signingRequests.size) {
                        signingRequests.forEachIndexed { index, request ->
                            if (index > 0) NotificationTrayDivider()
                            NotificationSwipeRow(id = "lease-signing-${request.id}", onDelete = deleteNotification) {
                                NotificationTrayRow(
                                    icon = "signature", title = L("notifications.signature_title"), message = request.propertyLabel,
                                    detail = L("notifications.review_sign"), unread = true, accent = DoorTreeTheme.leaseAccent,
                                    loading = openingId == request.id, enabled = openingId == null,
                                    onClick = {
                                        openingId = request.id
                                        error = null
                                        scope.launch {
                                            try { uriHandler.openUri(tenantDataStore.openLeaseSigning(request)) }
                                            catch (exception: Exception) { error = exception.localizedMessage ?: L("notifications.open_error") }
                                            finally { openingId = null }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
            listOf(true, false).forEach { unread ->
                val group = visible.filter { it.isUnread == unread }
                if (group.isNotEmpty()) item(key = if (unread) "new" else "earlier") {
                    NotificationTraySection(L(if (unread) "notifications.new" else "notifications.earlier"), group.size) {
                        group.forEachIndexed { index, notice ->
                            if (index > 0) NotificationTrayDivider()
                            NotificationSwipeRow(id = "notice-${notice.id}", onDelete = deleteNotification) {
                                NotificationTrayRow(
                                    icon = "doc.text", title = notice.displayTitle,
                                    message = listOf(notice.propertyName, notice.unitNumber.takeIf { it.isNotBlank() }?.let { LF("notifications.unit", it) }.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "),
                                    detail = notice.sortDate?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault())) ?: notice.displayDate,
                                    unread = notice.isUnread, accent = DoorTreeTheme.gradientStart,
                                    onClick = {
                                        if (notice.url == null && notice.documentItem.storageReference.isBlank()) error = L("notifications.document_unavailable")
                                        else {
                                            tenantDataStore.markNoticeRead(notice)
                                            selectedDocument = notice.documentItem
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
            if (notices.size > visibleNoticeCount) item(key = "more") {
                TextButton(onClick = { visibleNoticeCount += 10 }, modifier = Modifier.fillMaxWidth()) { Text(L("notifications.show_more")) }
            }
            if (signingRequests.isEmpty() && notices.isEmpty()) item(key = "empty") {
                SectionPlaceholder(
                    systemName = if (unreadOnly) "checkmark.circle" else "bell.slash",
                    title = L(if (unreadOnly) "notifications.empty_unread.title" else "notifications.empty.title"),
                    message = L(if (unreadOnly) "notifications.empty_unread.message" else "notifications.empty.message")
                )
            }
        }
    }
    selectedDocument?.let { document ->
        PDFDocumentSheetView(document = document, onDismiss = { selectedDocument = null })
    }
}

@Composable
private fun NotificationTraySection(title: String, count: Int, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = DoorTreeTheme.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Spacer(Modifier.weight(1f))
            Text(count.toString(), color = DoorTreeTheme.textSecondary, fontSize = 12.sp)
        }
        Column(modifier = Modifier.fillMaxWidth().liquidGlassSurface(cornerRadius = 18.dp, tint = DoorTreeTheme.barGlassTint)) { content() }
    }
}

@Composable
private fun NotificationTrayDivider() {
    HorizontalDivider(modifier = Modifier.padding(start = 64.dp), color = DoorTreeTheme.divider)
}

@Composable
private fun NotificationTrayRow(
    icon: String, title: String, message: String, detail: String, unread: Boolean, accent: Color,
    loading: Boolean = false, enabled: Boolean = true, onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top
    ) {
        Box(modifier = Modifier.size(36.dp).background(accent.copy(alpha = 0.12f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(systemIcon(icon), contentDescription = null, modifier = Modifier.size(16.dp), tint = accent)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = DoorTreeTheme.textPrimary, fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Medium, fontSize = 14.sp)
            if (message.isNotBlank()) Text(message, color = DoorTreeTheme.textSecondary, fontSize = 12.sp, maxLines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (unread) Box(Modifier.size(6.dp).background(accent, CircleShape))
                Text(detail, color = DoorTreeTheme.textSecondary, fontSize = 11.sp)
            }
        }
        if (loading) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        else Icon(systemIcon("chevron.right"), contentDescription = null, modifier = Modifier.size(14.dp), tint = DoorTreeTheme.textSecondary)
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotificationSwipeRow(id: String, onDelete: (String) -> Unit, content: @Composable () -> Unit) {
    key(id) {
        val deleteLabel = L("notifications.delete")
        val state = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) onDelete(id)
            false
        })
        SwipeToDismissBox(
            state = state,
            enableDismissFromStartToEnd = false,
            backgroundContent = {
                Box(Modifier.fillMaxSize().background(Color(0xFFFF3B30)).padding(horizontal = 20.dp),
                    contentAlignment = Alignment.CenterEnd) {
                    Text(deleteLabel, color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            },
            modifier = Modifier.semantics {
                customActions = listOf(CustomAccessibilityAction(deleteLabel) { onDelete(id); true })
            }
        ) {
            Box(Modifier.fillMaxWidth().background(DoorTreeTheme.backgroundPrimary)) { content() }
        }
    }
}
