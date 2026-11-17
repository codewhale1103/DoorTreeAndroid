package codewhale.doortreeandroid

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

internal data class TenantPushDestination(val eventId: String, val uid: String, val route: String, val role: String = "tenant", val notificationKey: String = "")

internal object TenantPushNotifications {
    const val CHANNEL = "tenant_updates"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeUid: String? = null
    private var activeRole = "tenant"
    private var registration: Job? = null
    private var reset: Job? = null
    var destination by mutableStateOf<TenantPushDestination?>(null)
        private set

    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "DoorTree updates", NotificationManager.IMPORTANCE_HIGH)
        )
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("landlord_updates", "Landlord updates", NotificationManager.IMPORTANCE_HIGH)
        )
    }
    fun allowed(context: Context) = NotificationManagerCompat.from(context).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    fun activate(context: Context, uid: String, role: String = "tenant") {
        activeUid = uid
        activeRole = role
        createChannel(context)
        registration?.cancel()
        registration = scope.launch {
            reset?.join()
            try {
                if (activeUid != uid || FirebaseAuth.getInstance().currentUser?.uid != uid) return@launch
                if (!allowed(context)) { unregister(context); return@launch }
                val token = FirebaseMessaging.getInstance().token.await()
                ensureActive()
                if (activeUid != uid) return@launch
                context.getSharedPreferences("tenant_push", Context.MODE_PRIVATE).edit().putString("token", token).apply()
                call(token, remove = false)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { Log.w("TenantPush", "Registration failed; will retry on resume") }
        }
    }
    fun tokenChanged(context: Context, token: String) {
        scope.launch {
            // Firebase may rotate tokens in a freshly started background process before
            // the tenant screen has been created. The server verifies the account role.
            if (FirebaseAuth.getInstance().currentUser == null || !allowed(context)) return@launch
            try {
                context.getSharedPreferences("tenant_push", Context.MODE_PRIVATE).edit().putString("token", token).apply()
                call(token, remove = false)
            } catch (_: Exception) { Log.w("TenantPush", "Token refresh registration failed; will retry on resume") }
        }
    }

    fun deactivate(context: Context) {
        activeUid = null
        registration?.cancel()
        destination = null
        NotificationManagerCompat.from(context).cancelAll()
        val user = FirebaseAuth.getInstance().currentUser
        val preferences = context.getSharedPreferences("tenant_push", Context.MODE_PRIVATE)
        val token = preferences.getString("token", null)
        preferences.edit().clear().apply()
        // Resolve the ID-token task before sign-out; deleting the FCM token also invalidates
        // the server's registration if the network is unavailable during logout.
        val idToken = user?.getIdToken(false)
        reset = scope.launch {
            try { if (token != null) idToken?.await()?.token?.let { call(token, true, it) } }
            catch (_: Exception) { Log.w("TenantPush", "Could not remove server registration") }
            try { FirebaseMessaging.getInstance().deleteToken().await() }
            catch (_: Exception) { Log.w("TenantPush", "Could not invalidate messaging token") }
        }
    }
    private suspend fun unregister(context: Context) {
        val preferences = context.getSharedPreferences("tenant_push", Context.MODE_PRIVATE)
        preferences.getString("token", null)?.let { call(it, true) }
        preferences.edit().clear().apply()
    }
    private suspend fun call(token: String, remove: Boolean, authorization: String? = null) {
        val idToken = authorization ?: FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.token ?: return
        FirebaseRestClient().callPaymentFunction("registerPushDevice", buildJsonObject {
            put("timeZone", JsonPrimitive(java.util.TimeZone.getDefault().id)); put("token", JsonPrimitive(token)); put("platform", JsonPrimitive("android")); put("remove", JsonPrimitive(remove))
        }, idToken)
    }
    fun open(intent: Intent?) {
        val uid = intent?.getStringExtra("recipientUid") ?: return
        val route = intent.getStringExtra("route") ?: return
        if (route !in setOf("chat", "requests", "payments", "notifications", "lease", "landlordNotification")) return
        destination = TenantPushDestination(intent.getStringExtra("eventId").orEmpty(), uid, route, intent.getStringExtra("role") ?: "tenant", intent.getStringExtra("notificationKey").orEmpty())
        intent.removeExtra("route")
    }
    fun consume() { destination = null }
}

@Composable
internal fun TenantPushPermission(uid: String, role: String = "tenant") {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        TenantPushNotifications.activate(context, uid, role)
    }
    LaunchedEffect(uid, role) {
        TenantPushNotifications.createChannel(context)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else TenantPushNotifications.activate(context, uid, role)
    }
    DisposableEffect(lifecycle, uid, role) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) TenantPushNotifications.activate(context, uid, role)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

class TenantMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) { TenantPushNotifications.tokenChanged(applicationContext, token) }
    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["recipientUid"] != FirebaseAuth.getInstance().currentUser?.uid || !TenantPushNotifications.allowed(this)) return
        TenantPushNotifications.createChannel(this)
        val eventId = message.data["eventId"] ?: message.messageId ?: return
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        message.data.forEach { (key, value) -> intent.putExtra(key, value) }
        val pending = PendingIntent.getActivity(this, eventId.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, if (message.data["role"] == "landlord") "landlord_updates" else TenantPushNotifications.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_doortree)
            .setContentTitle(message.notification?.title ?: "DoorTree")
            .setContentText(message.notification?.body ?: "You have a new update in DoorTree.")
            .setContentIntent(pending).setAutoCancel(true).build()
        try { NotificationManagerCompat.from(this).notify(eventId.hashCode(), notification) }
        catch (_: SecurityException) { /* OS permission may change between checking and posting. */ }
    }
}
