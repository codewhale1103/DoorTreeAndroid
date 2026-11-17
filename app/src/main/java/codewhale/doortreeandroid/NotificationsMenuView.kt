package codewhale.doortreeandroid

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import codewhale.doortreeandroid.ui.theme.DoorTreeTheme

@Composable
fun NotificationsMenuView(tenantDataStore: TenantDataStore, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxSize().background(DoorTreeTheme.backgroundPrimary)
            .topSafeAreaPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = DoorTreeTheme.screenHorizontalPadding, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(systemIcon("chevron.left"), contentDescription = L("notification_settings.back"), tint = DoorTreeTheme.textPrimary)
            }
            Text(L("notification_settings.title"), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = DoorTreeTheme.textPrimary)
        }
        Text(L("notification_settings.description"), color = DoorTreeTheme.textSecondary)
        Column(Modifier.fillMaxWidth().glassCard(cornerRadius = 20.dp).padding(horizontal = 16.dp)) {
            NotificationSettingKey.entries.forEachIndexed { index, key ->
                if (index > 0) HorizontalDivider(color = DoorTreeTheme.divider)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(L(key.titleKey), fontWeight = FontWeight.SemiBold, color = DoorTreeTheme.textPrimary)
                        Text(L("notification_settings.${key.firebaseKey}.description"), fontSize = 12.sp, color = DoorTreeTheme.textSecondary)
                    }
                    Switch(
                        checked = tenantDataStore.notificationPreferences.isEnabled(key),
                        onCheckedChange = { tenantDataStore.updateNotificationSetting(key, it) },
                        enabled = key !in tenantDataStore.notificationSettingsSaving,
                        colors = SwitchDefaults.colors(checkedThumbColor = DoorTreeTheme.gradientStart, checkedTrackColor = DoorTreeTheme.paidBackground),
                        modifier = Modifier.semantics { contentDescription = L(key.titleKey) }
                    )
                }
            }
        }
        if (tenantDataStore.notificationSettingsSaving.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(L("notification_settings.saving"), color = DoorTreeTheme.textSecondary, fontSize = 13.sp)
            }
        }
        tenantDataStore.notificationSettingsError?.let { Text(it, color = DoorTreeTheme.destructive, fontSize = 13.sp) }
        Text(L("notification_settings.push_only"), color = DoorTreeTheme.textSecondary, fontSize = 13.sp)
        OutlinedButton(onClick = {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }, modifier = Modifier.fillMaxWidth()) {
            Text(L("notification_settings.system_settings"))
        }
    }
}
