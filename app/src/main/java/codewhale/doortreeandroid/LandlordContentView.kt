package codewhale.doortreeandroid

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import codewhale.doortreeandroid.ui.theme.DoorTreeTheme
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Currency
import java.util.Locale

private enum class LandlordRoute(val icon: String) {
    Rent("dollarsign.circle.fill"),
    Tenants("person.crop.rectangle.stack.fill"),
    Messages("bubble.left.and.bubble.right.fill"),
    Inbox("checklist"),
    Calendar("calendar"),
    Properties("building.2.fill"),
    Maintenance("wrench.and.screwdriver.fill");
    val title: String get() = L("landlord.route." + name.lowercase())
    val subtitle: String get() = L("landlord.subtitle." + name.lowercase())
    val accent: Color get() = when (this) {
        Rent -> DoorTreeTheme.gradientStart
        Tenants -> DoorTreeTheme.leaseAccent
        Messages -> DoorTreeTheme.chatAccent
        Inbox, Maintenance -> Color(0xFFFFA940)
        Calendar -> Color(0xFF5C98E8)
        Properties -> Color(0xFF22B6A5)
    }
}

private fun LandlordDataStore.badgeCount(route: LandlordRoute): Int = when (route) {
    LandlordRoute.Maintenance -> openMaintenanceCount
    LandlordRoute.Inbox -> openInboxCount
    LandlordRoute.Messages -> unreadMessageCount
    else -> 0
}

@Composable
private fun LandlordNotificationBadge(count: Int) {
    if (count > 0) Badge(containerColor = DoorTreeTheme.destructive, contentColor = Color.White) {
        Text(if (count > 99) "99+" else count.toString())
    }
}

@Composable
private fun LandlordWorkspaceMenuRow(title: String, icon: String, count: Int = 0, destructive: Boolean = false, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.textButtonColors(containerColor = DoorTreeTheme.rowSurface,
            contentColor = if (destructive) DoorTreeTheme.destructive else DoorTreeTheme.textPrimary)) {
        Icon(systemIcon(icon), null, tint = if (destructive) DoorTreeTheme.destructive else DoorTreeTheme.gradientStart)
        Spacer(Modifier.width(14.dp))
        Text(title, modifier = Modifier.weight(1f))
        LandlordNotificationBadge(count)
    }
}

private data class LandlordDetail(val type: LandlordRoute, val id: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LandlordContentView(landlordDataStore: LandlordDataStore, onSignOut: () -> Unit) {
    val notifications = remember { LandlordNotificationStore() }
    var showNotifications by remember { mutableStateOf(false) }
    var notificationKey by remember { mutableStateOf("") }
    var notificationSettings by remember { mutableStateOf(false) }
    val uid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
    uid?.let { TenantPushPermission(it, role = "landlord") }
    DisposableEffect(uid) { notifications.start(); onDispose { notifications.stop() } }
    val push = TenantPushNotifications.destination
    LaunchedEffect(push) {
        if (push?.role == "landlord") {
            TenantPushNotifications.consume()
            if (push.uid == uid) { notificationKey = push.notificationKey; notificationSettings = false; showNotifications = true }
        }
    }
    if (showNotifications) {
        LandlordNotificationsView(notifications, landlordDataStore, notificationKey, notificationSettings, onBack = { showNotifications = false })
        return
    }
    var route by remember { mutableStateOf<LandlordRoute?>(null) }
    var detailStack by remember { mutableStateOf<List<LandlordDetail>>(emptyList()) }
    val detail = detailStack.lastOrNull()
    var confirmSignOut by remember { mutableStateOf(false) }
    var showingMenu by remember { mutableStateOf(false) }
    val primary = listOf(null, LandlordRoute.Properties, LandlordRoute.Tenants, LandlordRoute.Rent, LandlordRoute.Messages)
    val activeTab = route.takeIf { it in primary }
    fun select(destination: LandlordRoute?) { route = destination; detailStack = emptyList(); showingMenu = false }

    BackHandler(route != null || detail != null) {
        if (detail != null) detailStack = detailStack.dropLast(1) else route = null
    }
    Column(Modifier.fillMaxSize().background(DoorTreeTheme.backgroundPrimary).topSafeAreaPadding()) {
        RefreshableScreen(onRefresh = { landlordDataStore.reload() }, modifier = Modifier.weight(1f)) {
            if (route == null) {
                LandlordDashboard(store = landlordDataStore, onOpen = { select(it) }, onMenu = { showingMenu = true }, notificationCount = notifications.unreadCount, onNotifications = { notificationKey = ""; notificationSettings = false; showNotifications = true })
            } else {
                Column {
                    LandlordTopBar(title = detail?.let { detailTitle(it, landlordDataStore) } ?: route!!.title,
                        onBack = { if (detail != null) detailStack = detailStack.dropLast(1) else route = null },
                        onMenu = { showingMenu = true }, pendingCount = landlordDataStore.openRequestCount + landlordDataStore.unreadMessageCount,
                        showBack = detail != null || route !in primary)
                    if (detail == null) {
                        if (route == LandlordRoute.Rent) LandlordRentDashboardScreen(landlordDataStore)
                        else if (route == LandlordRoute.Inbox || route == LandlordRoute.Maintenance)
                            LandlordRequestsScreen(if (route == LandlordRoute.Maintenance) "maintenance" else "inbox", landlordDataStore)
                        else LandlordSection(route = route!!, store = landlordDataStore,
                            onOpen = { detailStack = detailStack + LandlordDetail(route!!, it) })
                    } else LandlordDetailScreen(detail, landlordDataStore, onOpen = { detailStack = detailStack + it })
                }
            }
        }
        NavigationBar(containerColor = DoorTreeTheme.tabBarOverlay) {
            primary.forEach { tab ->
                val selected = tab == activeTab
                NavigationBarItem(selected = selected, onClick = { select(tab) }, icon = {
                    BadgedBox(badge = {
                        LandlordNotificationBadge(if (tab == LandlordRoute.Messages) landlordDataStore.unreadMessageCount else if (tab == null) landlordDataStore.openRequestCount else 0)
                    }) { Icon(systemIcon(tab?.icon ?: "house.fill"), contentDescription = null,
                        tint = if (selected) DoorTreeTheme.gradientStart else DoorTreeTheme.textSecondary) }
                }, label = { Text(tab?.title ?: L("landlord.home"), maxLines = 1) },
                    colors = NavigationBarItemDefaults.colors(selectedIconColor = DoorTreeTheme.gradientStart,
                        selectedTextColor = DoorTreeTheme.textPrimary, indicatorColor = DoorTreeTheme.gradientStart.copy(alpha = 0.14f),
                        unselectedIconColor = DoorTreeTheme.textSecondary, unselectedTextColor = DoorTreeTheme.textSecondary))
            }
        }
    }
    if (showingMenu) ModalBottomSheet(onDismissRequest = { showingMenu = false }, containerColor = DoorTreeTheme.backgroundPrimary,
        contentColor = DoorTreeTheme.textPrimary, dragHandle = { BottomSheetDefaults.DragHandle(color = DoorTreeTheme.textSecondary) }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                DoorTreeLogoLockup(width = 65.dp)
                Column {
                    Text(landlordDataStore.firstName.ifBlank { L("landlord.workspace") }, color = DoorTreeTheme.textPrimary, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Text(L("landlord.workspace_badge"), color = DoorTreeTheme.gradientStart, fontSize = 11.sp)
                }
            }
            Text(L("landlord.menu"), color = DoorTreeTheme.textSecondary, fontSize = 13.sp)
            LandlordWorkspaceMenuRow(L("landlord.home"), "house.fill", onClick = { select(null) })
            LandlordRoute.entries.forEach { destination ->
                LandlordWorkspaceMenuRow(destination.title, destination.icon, count = landlordDataStore.badgeCount(destination), onClick = { select(destination) })
            }
            LandlordWorkspaceMenuRow(L("notification_settings.title"), "bell", count = notifications.unreadCount, onClick = { showingMenu = false; notificationKey = ""; notificationSettings = false; showNotifications = true })
            LandlordWorkspaceMenuRow(L("landlord_notifications.settings"), "gearshape", onClick = { showingMenu = false; notificationKey = ""; notificationSettings = true; showNotifications = true })
            LandlordWorkspaceMenuRow(L("landlord.refresh"), "arrow.clockwise", onClick = { landlordDataStore.reload(); showingMenu = false })
            LandlordWorkspaceMenuRow(L("landlord.sign_out"), "rectangle.portrait.and.arrow.right", destructive = true,
                onClick = { showingMenu = false; confirmSignOut = true })
        }
    }
    if (confirmSignOut) AlertDialog(onDismissRequest = { confirmSignOut = false }, title = { Text(L("landlord.sign_out_confirm")) },
        confirmButton = { TextButton(onClick = { confirmSignOut = false; onSignOut() }) { Text(L("landlord.sign_out")) } },
        dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text(L("common.cancel")) } })
}

@Composable
private fun LandlordDashboard(store: LandlordDataStore, onOpen: (LandlordRoute) -> Unit, onMenu: () -> Unit, notificationCount: Int, onNotifications: () -> Unit) {
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(18.dp),
        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 20.dp)
    ) {
        item {
            Box(Modifier.fillMaxWidth()) {
                DoorTreeLogoLockup(width = 75.dp, modifier = Modifier.align(Alignment.Center))
                IconButton(onClick = onMenu, modifier = Modifier.align(Alignment.CenterStart)) {
                    BadgedBox(badge = { LandlordNotificationBadge(store.openRequestCount + store.unreadMessageCount) }) {
                        Icon(systemIcon("line.3.horizontal"), L("landlord.menu"), tint = DoorTreeTheme.gradientStart)
                    }
                }
                Row(modifier = Modifier.align(Alignment.CenterEnd)) {
                    IconButton(onClick = onNotifications) { BadgedBox(badge = { LandlordNotificationBadge(notificationCount) }) { Icon(systemIcon("bell"), L("notification_settings.title"), tint = DoorTreeTheme.textPrimary) } }
                IconButton(onClick = { store.reload() }) {
                    Icon(systemIcon("arrow.clockwise"), L("landlord.refresh"), tint = DoorTreeTheme.textPrimary)
                }
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(L("landlord.workspace_badge"), color = DoorTreeTheme.gradientStart, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(if (store.firstName.isBlank()) L("landlord.welcome") else LF("landlord.greeting", store.firstName), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = DoorTreeTheme.textPrimary)
                    Text(L("landlord.intro"), fontSize = 14.sp, color = DoorTreeTheme.textSecondary)
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().glassCard(cornerRadius = 22.dp).padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(L("landlord.portfolio"), fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = DoorTreeTheme.textPrimary, modifier = Modifier.weight(1f))
                    if (store.isLoading) Text(L("landlord.loading"), fontSize = 12.sp, color = DoorTreeTheme.textSecondary)
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OverviewMetric(if (store.isLoading) "—" else store.properties.size.toString(), L("landlord.route.properties"), Modifier.weight(1f))
                    OverviewMetric(if (store.isLoading) "—" else store.activeTenantCount.toString(), L("landlord.active_tenants"), Modifier.weight(1f))
                    OverviewMetric(if (store.isLoading) "—" else store.totalUnitCount.toString(), L("landlord.units"), Modifier.weight(1f))
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(L("landlord.occupancy"), color = DoorTreeTheme.textSecondary, fontSize = 12.sp)
                    Text(if (store.isLoading) "—" else "${store.occupiedUnitCount}/${store.totalUnitCount} · ${store.occupancyPercent}%", color = DoorTreeTheme.textSecondary, fontSize = 12.sp)
                }
                LinearProgressIndicator(progress = { if (store.totalUnitCount > 0) store.occupiedUnitCount.toFloat() / store.totalUnitCount else 0f },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp), color = DoorTreeTheme.gradientStart, trackColor = DoorTreeTheme.divider)
                Spacer(Modifier.height(16.dp))
                val month = LocalDate.now().toString().take(7)
                val charges = store.rentCharges.filter { it.dueDate.startsWith(month) && !it.status.equals("void", true) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OverviewMetric(if (store.isLoading) "—" else money(charges.sumOf { it.amount }), L("landlord.expected_month"), Modifier.weight(1f))
                    OverviewMetric(if (store.isLoading) "—" else money(charges.sumOf { it.balance.coerceAtLeast(0.0) }), L("landlord.outstanding_month"), Modifier.weight(1f))
                }
            }
        }
        if (store.loadError != null) {
            item {
                Column { Text(store.loadError.orEmpty(), color = DoorTreeTheme.destructive, fontSize = 13.sp)
                    TextButton(onClick = { store.reload() }) { Text(L("landlord.retry")) } }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(L("landlord.attention"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = DoorTreeTheme.textPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(LandlordRoute.Maintenance to store.openMaintenanceCount, LandlordRoute.Inbox to store.openInboxCount, LandlordRoute.Messages to store.unreadMessageCount).forEach { (destination, count) ->
                        Column(Modifier.weight(1f).glassCard(cornerRadius = 17.dp).clickable { onOpen(destination) }.padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Icon(systemIcon(destination.icon), null, tint = destination.accent)
                                LandlordNotificationBadge(count)
                            }
                            Text(if (store.isLoading) "—" else count.toString(), color = DoorTreeTheme.textPrimary, fontWeight = FontWeight.Bold, fontSize = 24.sp)
                            Text(destination.title, color = DoorTreeTheme.textSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        item { Text(L("landlord.workspace"), color = DoorTreeTheme.textPrimary, fontWeight = FontWeight.Bold, fontSize = 20.sp) }
        items(LandlordRoute.entries.chunked(2)) { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { section ->
                    LandlordDashboardCard(section, Modifier.weight(1f), badgeCount = store.badgeCount(section), onClick = { onOpen(section) })
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        val today = LocalDate.now().toString()
        val upcoming = store.events.filter { it.startDate >= today && it.status.lowercase() !in setOf("cancelled", "canceled") }.take(3)
        if (upcoming.isNotEmpty()) {
            item { Text(L("landlord.up_next"), color = DoorTreeTheme.textPrimary, fontWeight = FontWeight.Bold, fontSize = 20.sp) }
            items(upcoming, key = { "upcoming-${it.id}" }) { event ->
                LandlordListCard(event.title, "${dateLabel(event.startDate)} · ${location(event.property, event.unit)}", onClick = { onOpen(LandlordRoute.Calendar) })
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun OverviewMetric(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, fontSize = 25.sp, fontWeight = FontWeight.Bold, color = DoorTreeTheme.textPrimary)
        Text(label, fontSize = 12.sp, lineHeight = 15.sp, color = DoorTreeTheme.textSecondary)
    }
}

@Composable
private fun LandlordDashboardCard(section: LandlordRoute, modifier: Modifier = Modifier, badgeCount: Int = 0, onClick: () -> Unit) {
    Column(
        modifier
            .height(154.dp)
            .glassCard(cornerRadius = 20.dp)
            .clickable(onClick = onClick)
            .padding(15.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
            Box(Modifier.size(44.dp).background(section.accent.copy(alpha = 0.14f), RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                Icon(systemIcon(section.icon), contentDescription = null, tint = section.accent, modifier = Modifier.size(23.dp))
            }
            LandlordNotificationBadge(badgeCount)
        }
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(section.title, color = DoorTreeTheme.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                Icon(systemIcon("chevron.right"), contentDescription = null, tint = DoorTreeTheme.textSecondary, modifier = Modifier.size(14.dp))
            }
            Text(section.subtitle, color = DoorTreeTheme.textSecondary, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 2)
        }
    }
}

@Composable
private fun LandlordTopBar(title: String, onBack: () -> Unit, onMenu: () -> Unit, pendingCount: Int, showBack: Boolean) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (showBack) {
            IconButton(onClick = onBack) { Icon(systemIcon("chevron.left"), contentDescription = "Back", tint = DoorTreeTheme.textPrimary) }
        }
        IconButton(onClick = onMenu) {
            BadgedBox(badge = { LandlordNotificationBadge(pendingCount) }) {
                Icon(systemIcon("line.3.horizontal"), L("landlord.menu"), tint = DoorTreeTheme.gradientStart)
            }
        }
        Text(title, color = DoorTreeTheme.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun LandlordSection(route: LandlordRoute, store: LandlordDataStore, onOpen: (String) -> Unit) {
    var search by remember(route) { mutableStateOf("") }
    var showAll by remember(route) { mutableStateOf(false) }
    var selectedMonth by remember(route) { mutableStateOf("") }
    val months = remember(store.rentCharges) { store.rentCharges.map { it.dueDate.take(7) }.distinct().sortedDescending() }
    val currentMonth = LocalDate.now().toString().take(7)
    val month = selectedMonth.ifBlank { if (currentMonth in months) currentMonth else months.firstOrNull().orEmpty() }
    val query = search.trim()
    val charges = store.rentCharges.filter { it.dueDate.startsWith(month) && !it.status.equals("void", true) }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(11.dp),
        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 26.dp)
    ) {
        item { SectionHeader(route) }
        if (store.isLoading) item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
        store.loadError?.let { error -> item {
            Column { Text(error, color = DoorTreeTheme.destructive, fontSize = 13.sp)
                TextButton(onClick = { store.reload() }) { Text(L("landlord.retry")) } }
        } }
        if (route == LandlordRoute.Tenants || route == LandlordRoute.Messages || route == LandlordRoute.Inbox || route == LandlordRoute.Maintenance || route == LandlordRoute.Properties) {
            item {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text(LF("landlord.search", route.title)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                )
            }
        }
        when (route) {
            LandlordRoute.Rent -> {
                if (months.isNotEmpty()) {
                    item {
                        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(months) { item ->
                                FilterChip(selected = item == month, onClick = { selectedMonth = item }, label = { Text(item) })
                            }
                        }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MoneyTile("Expected", charges.sumOf { it.amount }, Modifier.weight(1f))
                        MoneyTile("Outstanding", charges.sumOf { it.balance }, Modifier.weight(1f))
                    }
                }
                item { FilterChip(selected = showAll, onClick = { showAll = !showAll }, label = { Text("Show paid charges") }) }
                val visible = if (showAll) charges else charges.filter { it.balance > 0 }
                if (visible.isEmpty() && !store.isLoading) item { EmptySection("No rent charges for this view", "dollarsign.circle.fill") }
                items(visible, key = { it.id }) { charge ->
                    LandlordListCard(charge.tenantName.ifBlank { "Tenant" }, "Due ${dateLabel(charge.dueDate)} · ${charge.status.replaceFirstChar(Char::uppercase)}", money(if (charge.balance > 0) charge.balance else charge.amount))
                }
            }
            LandlordRoute.Tenants -> {
                item { FilterChip(selected = showAll, onClick = { showAll = !showAll }, label = { Text("Include unassigned and former tenants") }) }
                val visible = store.tenants.filter { (showAll || it.active) && (query.isBlank() || "${it.name} ${it.propertyName} ${it.unit}".contains(query, true)) }
                if (visible.isEmpty() && !store.isLoading) item { EmptySection("No tenants found", "person.crop.rectangle.stack.fill") }
                items(visible, key = { it.id }) { tenant ->
                    LandlordListCard(tenant.name, location(tenant.propertyName, tenant.unit), if (tenant.monthlyRent > 0) money(tenant.monthlyRent) else null) { onOpen(tenant.id) }
                }
            }
            LandlordRoute.Messages -> {
                val visible = store.conversations.filter { query.isBlank() || "${it.name} ${it.propertyName}".contains(query, true) }
                if (visible.isEmpty() && !store.isLoading) item { EmptySection("No conversations yet", "bubble.left.fill") }
                items(visible, key = { it.id }) { conversation ->
                    LandlordListCard(conversation.name, conversation.preview.ifBlank { location(conversation.propertyName, conversation.unit) }, if (conversation.unreadCount > 0) "${conversation.unreadCount} new" else null) { onOpen(conversation.id) }
                }
            }
            LandlordRoute.Inbox, LandlordRoute.Maintenance -> Unit
            LandlordRoute.Calendar -> {
                item { FilterChip(selected = showAll, onClick = { showAll = !showAll }, label = { Text("Show past events") }) }
                val today = LocalDate.now().toString()
                val visible = store.events.filter { showAll || it.startDate >= today }.take(if (showAll) 100 else 50)
                if (visible.isEmpty() && !store.isLoading) item { EmptySection("Nothing on the calendar", "calendar") }
                items(visible, key = { it.id }) { event ->
                    LandlordListCard(event.title, location(event.property, event.unit), dateLabel(event.startDate)) { onOpen(event.id) }
                }
            }
            LandlordRoute.Properties -> {
                val visible = store.properties.filter { query.isBlank() || "${it.name} ${it.address}".contains(query, true) }
                if (visible.isEmpty() && !store.isLoading) item { EmptySection("No properties found", "building.2.fill") }
                items(visible, key = { it.id }) { property ->
                    LandlordListCard(property.name, property.address, "${property.occupiedCount}/${property.unitCount} units") { onOpen(property.id) }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(route: LandlordRoute) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(48.dp).background(route.accent.copy(alpha = 0.14f), RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) {
            Icon(systemIcon(route.icon), contentDescription = null, tint = route.accent)
        }
        Column {
            Text(route.title, fontSize = 23.sp, fontWeight = FontWeight.Bold, color = DoorTreeTheme.textPrimary)
            Text(route.subtitle, fontSize = 14.sp, color = DoorTreeTheme.textSecondary)
        }
    }
}

@Composable
private fun MoneyTile(title: String, amount: Double, modifier: Modifier = Modifier) {
    Column(modifier.glassCard(cornerRadius = 17.dp).padding(14.dp)) {
        Text(title, color = DoorTreeTheme.textSecondary, fontSize = 12.sp)
        Text(money(amount), color = DoorTreeTheme.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun LandlordListCard(title: String, subtitle: String, trailing: String? = null, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().glassCard(cornerRadius = 18.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = DoorTreeTheme.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle.ifBlank { "—" }, color = DoorTreeTheme.textSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) Text(trailing, color = DoorTreeTheme.gradientStart, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        if (onClick != null) Icon(systemIcon("chevron.right"), contentDescription = null, tint = DoorTreeTheme.textSecondary, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun EmptySection(title: String, icon: String) {
    Column(Modifier.fillMaxWidth().height(170.dp).glassCard(cornerRadius = 18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(systemIcon(icon), contentDescription = null, tint = DoorTreeTheme.textSecondary)
        Spacer(Modifier.height(9.dp))
        Text(title, color = DoorTreeTheme.textSecondary, fontSize = 14.sp)
    }
}

@Composable
private fun LandlordDetailScreen(detail: LandlordDetail, store: LandlordDataStore, onOpen: (LandlordDetail) -> Unit) {
    when (detail.type) {
        LandlordRoute.Messages -> LandlordConversationScreen(detail.id, store)
        LandlordRoute.Properties -> LandlordPropertyWorkspaceScreen(detail.id, store, onOpenTenant = { onOpen(LandlordDetail(LandlordRoute.Tenants, it)) })
        LandlordRoute.Tenants -> TenantProfileScreen(
            tenantId = detail.id,
            cachedTenant = store.tenantRecords[detail.id],
            onOpenConversation = { store.conversationId(detail.id)?.let { onOpen(LandlordDetail(LandlordRoute.Messages, it)) } },
            hasConversation = store.conversationId(detail.id) != null
        )
        else -> {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(13.dp),
                modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 20.dp)
            ) {
                when (detail.type) {
                    LandlordRoute.Properties -> store.properties.firstOrNull { it.id == detail.id }?.let { property ->
                        item { DetailHeader(property.name, "building.2.fill") }
                        item { DetailCard {
                            DetailLine("Address", property.address)
                            DetailLine("Occupied units", "${property.occupiedCount} of ${property.unitCount}")
                        } }
                        item { Text("Tenants", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = DoorTreeTheme.textPrimary) }
                        items(store.tenants.filter { it.propertyName == property.name && it.active }, key = { it.id }) { tenant ->
                            LandlordListCard(tenant.name, location(tenant.propertyName, tenant.unit)) { onOpen(LandlordDetail(LandlordRoute.Tenants, tenant.id)) }
                        }
                    }
                    LandlordRoute.Calendar -> store.events.firstOrNull { it.id == detail.id }?.let { event ->
                        item { DetailHeader(event.title, "calendar") }
                        item { DetailCard {
                            DetailLine("When", dateLabel(event.startDate))
                            DetailLine("Status", event.status)
                            DetailLine("Property", location(event.property, event.unit))
                            DetailLine("Tenant", event.tenant)
                            if (event.notes.isNotBlank()) {
                                Text("Notes", fontWeight = FontWeight.SemiBold, color = DoorTreeTheme.textPrimary)
                                Text(event.notes, color = DoorTreeTheme.textPrimary)
                            }
                        } }
                    }
                    else -> Unit
                }
            }
        }
    }
}

@Composable
internal fun LandlordConversationScreen(id: String, store: LandlordDataStore) {
    val conversation = store.conversations.firstOrNull { it.id == id }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var files by remember(id) { mutableStateOf<List<PendingChatAttachment>>(emptyList()) }
    var isPreparingAttachments by remember(id) { mutableStateOf(false) }
    var draft by remember(id) { mutableStateOf("") }
    var isSending by remember(id) { mutableStateOf(false) }
    var error by remember(id) { mutableStateOf<String?>(null) }

    LaunchedEffect(id, conversation?.unreadCount) {
        if ((conversation?.unreadCount ?: 0) > 0) conversation?.let(store::markConversationRead)
    }
    LaunchedEffect(conversation?.messages?.size) {
        val count = conversation?.messages?.size ?: 0
        if (count > 0) listState.animateScrollToItem(count - 1)
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp)
        ) {
            items(conversation?.messages.orEmpty(), key = { it.id }) { message ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.isIncoming) Arrangement.Start else Arrangement.End) {
                    Column(Modifier.fillMaxWidth(0.82f)
                        .background(if (message.isIncoming) DoorTreeTheme.backgroundSecondary else DoorTreeTheme.gradientStart.copy(alpha = 0.22f), RoundedCornerShape(17.dp))
                        .padding(12.dp)) {
                        if (message.text.isNotBlank()) SelectionContainer { Text(message.text, color = DoorTreeTheme.textPrimary) }
                        ChatAttachmentsView(message.attachments)
                    }
                }
            }
        }
        ChatAttachmentDrafts(files, isSending) { attachmentId -> files = files.filterNot { it.id == attachmentId } }
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChatAttachmentPicker(files, { files = it }, isSending) { isPreparingAttachments = it }
            OutlinedTextField(enabled = !isSending, value = draft, onValueChange = { draft = it }, placeholder = { Text("Message") }, modifier = Modifier.weight(1f), maxLines = 4, shape = RoundedCornerShape(14.dp))
            IconButton(enabled = !isSending && !isPreparingAttachments && (draft.isNotBlank() || files.isNotEmpty()), onClick = {
                val text = draft
                isSending = true
                scope.launch {
                    runCatching { store.sendMessage(id, text, files) }
                        .onSuccess { draft = ""; files = emptyList() }
                        .onFailure { error = it.localizedMessage ?: "Please try again." }
                    isSending = false
                }
            }) {
                if (isSending) androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp))
                else Icon(systemIcon("paperplane.fill"), contentDescription = "Send message", tint = DoorTreeTheme.gradientStart)
            }
        }
    }
    if (error != null) {
        AlertDialog(onDismissRequest = { error = null }, title = { Text("Message not sent") }, text = { Text(error.orEmpty()) }, confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } })
    }
}

@Composable
private fun DetailHeader(title: String, icon: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(systemIcon(icon), contentDescription = null, tint = DoorTreeTheme.gradientStart, modifier = Modifier.size(36.dp))
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = DoorTreeTheme.textPrimary)
    }
}

@Composable
private fun DetailCard(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().glassCard(cornerRadius = 20.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) { content() }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, color = DoorTreeTheme.textSecondary, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(value.ifBlank { "—" }, color = DoorTreeTheme.textPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f))
    }
}

private fun detailTitle(detail: LandlordDetail, store: LandlordDataStore): String = when (detail.type) {
    LandlordRoute.Tenants -> store.tenants.firstOrNull { it.id == detail.id }?.name ?: "Tenant"
    LandlordRoute.Messages -> store.conversations.firstOrNull { it.id == detail.id }?.name ?: "Messages"
    LandlordRoute.Inbox -> L("landlord.request")
    LandlordRoute.Maintenance -> detail.type.title
    LandlordRoute.Calendar -> store.events.firstOrNull { it.id == detail.id }?.title ?: "Event"
    LandlordRoute.Properties -> store.properties.firstOrNull { it.id == detail.id }?.name ?: "Property"
    LandlordRoute.Rent -> "Rent"
}

private fun location(property: String, unit: String): String = listOf(property, if (unit.isBlank()) "" else "Unit $unit").filter(String::isNotBlank).joinToString(" · ").ifBlank { "Unassigned" }

private fun money(amount: Double): String = NumberFormat.getCurrencyInstance(Locale.CANADA).apply { currency = Currency.getInstance("CAD") }.format(amount)

private fun dateLabel(raw: String): String {
    if (raw.isBlank()) return "—"
    val date = runCatching { Instant.parse(raw).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MMM d, yyyy · h:mm a")) }.getOrNull()
    if (date != null) return date
    return runCatching { LocalDate.parse(raw.take(10)).format(DateTimeFormatter.ofPattern("MMM d, yyyy")) }.getOrDefault(raw)
}
