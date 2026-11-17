package codewhale.doortreeandroid

import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TenantPushNotifications.createChannel(this)
        TenantPushNotifications.open(intent)
        setContent {
            DoorTreeAndroidApp()
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        TenantPushNotifications.open(intent)
    }
}
