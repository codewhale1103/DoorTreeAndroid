package codewhale.doortreeandroid

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import codewhale.doortreeandroid.ui.theme.DoorTreeTheme
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.util.UUID

const val MAX_CHAT_ATTACHMENTS = 5
const val MAX_CHAT_ATTACHMENT_BYTES = 20 * 1024 * 1024

data class ChatAttachment(val id: String, val name: String, val contentType: String, val size: Long, val storagePath: String) {
    val isImage: Boolean get() = contentType in setOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/heic", "image/heif")
    fun payload(): Map<String, Any> = mapOf("id" to id, "name" to name, "contentType" to contentType, "size" to size, "storagePath" to storagePath)
    fun json(): JsonObject = buildJsonObject {
        put("id", id); put("name", name); put("contentType", contentType); put("size", size); put("storagePath", storagePath)
    }
    companion object {
        fun parse(value: Any?): List<ChatAttachment> {
            val entries: Map<*, *> = when (value) {
                is JsonObject -> value.mapValues { (_, item) -> (item as? JsonObject)?.mapValues { (_, field) -> (field as? JsonPrimitive)?.contentOrNull } }
                is Map<*, *> -> value
                else -> return emptyList()
            }
            return entries.entries.sortedBy { it.key.toString() }.mapNotNull { (_, raw) ->
                val item = raw as? Map<*, *> ?: return@mapNotNull null
                val id = item["id"] as? String ?: return@mapNotNull null
                val name = item["name"] as? String ?: return@mapNotNull null
                val type = item["contentType"] as? String ?: return@mapNotNull null
                val path = item["storagePath"] as? String ?: return@mapNotNull null
                val size = item["size"].toString().toDoubleOrNull()?.toLong() ?: return@mapNotNull null
                if (size !in 1..MAX_CHAT_ATTACHMENT_BYTES.toLong() || !path.startsWith("chatAttachments/") || path.split('/').size != 5) return@mapNotNull null
                ChatAttachment(id, name, type, size, path)
            }.take(MAX_CHAT_ATTACHMENTS)
        }
    }
}

data class PendingChatAttachment(val id: String = UUID.randomUUID().toString(), val name: String, val contentType: String, val bytes: ByteArray)

object ChatAttachmentService {
    private val storage get() = FirebaseStorage.getInstance("gs://${FirebaseConfig.storageBucket}")
    suspend fun prepare(context: Context, uri: Uri): PendingChatAttachment = withContext(Dispatchers.IO) {
        var name = "attachment"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex) && cursor.getLong(sizeIndex) > MAX_CHAT_ATTACHMENT_BYTES) error(L("chat.attachments.size_error"))
            }
        }
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (output.size() <= MAX_CHAT_ATTACHMENT_BYTES) {
                val count = input.read(buffer, 0, minOf(buffer.size, MAX_CHAT_ATTACHMENT_BYTES + 1 - output.size()))
                if (count < 0) break
                output.write(buffer, 0, count)
            }
            output.toByteArray() }
            ?: error(L("chat.attachments.read_error"))
        validate(bytes)
        PendingChatAttachment(name = name.take(255), contentType = context.contentResolver.getType(uri) ?: "application/octet-stream", bytes = bytes)
    }
    private fun validate(bytes: ByteArray) { require(bytes.isNotEmpty() && bytes.size <= MAX_CHAT_ATTACHMENT_BYTES) { L("chat.attachments.size_error") } }
    suspend fun upload(files: List<PendingChatAttachment>, senderId: String, recipientId: String, messageId: String): List<ChatAttachment> {
        require(files.size <= MAX_CHAT_ATTACHMENTS) { L("chat.attachments.count_error") }
        files.forEach { validate(it.bytes) }
        val uploaded = mutableListOf<ChatAttachment>()
        try {
            for (file in files) {
                val path = "chatAttachments/$senderId/$recipientId/$messageId/${file.id}"
                storage.getReference(path).putBytes(file.bytes, StorageMetadata.Builder().setContentType(file.contentType).setContentDisposition("attachment").build()).await()
                uploaded += ChatAttachment(file.id, file.name, file.contentType, file.bytes.size.toLong(), path)
            }
            return uploaded
        } catch (error: Exception) {
            uploaded.forEach { runCatching { storage.getReference(it.storagePath).delete().await() } }
            throw error
        }
    }
    private var attachmentCache: ChatAttachmentDiskCache? = null
    private fun cache(context: Context): ChatAttachmentDiskCache = synchronized(this) {
        attachmentCache ?: ChatAttachmentDiskCache(File(context.applicationContext.cacheDir, "chat_attachments"))
            .also { attachmentCache = it }
    }

    suspend fun download(context: Context, attachment: ChatAttachment): File {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: error(L("chat.attachments.download_error"))
        val parts = attachment.storagePath.split('/')
        check(parts.size == 5 && parts[0] == "chatAttachments" && (parts[1] == uid || parts[2] == uid)
            && attachment.size in 1..MAX_CHAT_ATTACHMENT_BYTES.toLong()) { L("chat.attachments.download_error") }
        val file = cache(context).get(uid, attachment.storagePath, attachment.name, attachment.size) {
            storage.getReference(attachment.storagePath).getBytes(MAX_CHAT_ATTACHMENT_BYTES.toLong()).await()
        }
        check(FirebaseAuth.getInstance().currentUser?.uid == uid) { L("chat.attachments.download_error") }
        return file
    }
    fun preview(text: String, attachments: List<ChatAttachment>): String = text.ifBlank { attachments.joinToString(", ") { it.name } }
}

@Composable
fun ChatAttachmentPicker(files: List<PendingChatAttachment>, onFilesChanged: (List<PendingChatAttachment>) -> Unit, disabled: Boolean, onPreparingChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var cameraUri by rememberSaveable { mutableStateOf<String?>(null) }
    fun prepare(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (files.size + uris.size > MAX_CHAT_ATTACHMENTS) { errorMessage = L("chat.attachments.count_error"); return }
        preparing = true
        onPreparingChange(true)
        scope.launch {
            try { onFilesChanged(files + uris.map { ChatAttachmentService.prepare(context, it) }) }
            catch (error: Exception) { errorMessage = error.localizedMessage ?: L("chat.attachments.read_error") }
            finally { preparing = false; onPreparingChange(false) }
        }
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_CHAT_ATTACHMENTS)) { prepare(it) }
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { prepare(it) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val uri = cameraUri?.let(Uri::parse)
        if (success && uri != null) {
            preparing = true
            onPreparingChange(true)
            scope.launch {
                try {
                    val file = ChatAttachmentService.prepare(context, uri).copy(name = "photo-${UUID.randomUUID().toString().take(8)}.jpg", contentType = "image/jpeg")
                    if (files.size >= MAX_CHAT_ATTACHMENTS) error(L("chat.attachments.count_error"))
                    onFilesChanged(files + file)
                } catch (error: Exception) { errorMessage = error.localizedMessage ?: L("chat.attachments.read_error") }
                finally {
                    context.contentResolver.delete(uri, null, null)
                    cameraUri = null
                    preparing = false
                    onPreparingChange(false)
                }
            }
        } else { if (uri != null) context.contentResolver.delete(uri, null, null); cameraUri = null }
    }
    fun launchCamera() {
        runCatching {
            val directory = File(context.cacheDir, "chat_captures").apply { mkdirs() }
            val file = File.createTempFile("photo-", ".jpg", directory)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            cameraUri = uri.toString()
            camera.launch(uri)
        }.onFailure { errorMessage = L("chat.attachments.camera_unavailable") }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else errorMessage = L("chat.attachments.camera_denied")
    }
    Box {
        IconButton(onClick = { expanded = true }, enabled = !disabled && !preparing && files.size < MAX_CHAT_ATTACHMENTS) {
            if (preparing) CircularProgressIndicator(Modifier.size(20.dp)) else Icon(Icons.Outlined.AttachFile, contentDescription = L("chat.attachments.add"), tint = DoorTreeTheme.textPrimary)
        }
        // Match the app's light surfaces even when the system uses a dark Material scheme.
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = DoorTreeTheme.backgroundPrimary
        ) {
            val itemColors = MenuDefaults.itemColors(
                textColor = DoorTreeTheme.textPrimary,
                leadingIconColor = DoorTreeTheme.textPrimary
            )
            DropdownMenuItem(text = { Text(L("chat.attachments.photos")) },
                leadingIcon = { Icon(Icons.Outlined.Photo, contentDescription = null) },
                colors = itemColors,
                onClick = { expanded = false; photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
            DropdownMenuItem(text = { Text(L("chat.attachments.files")) },
                leadingIcon = { Icon(Icons.Outlined.Folder, contentDescription = null) },
                colors = itemColors,
                onClick = { expanded = false; documents.launch(arrayOf("*/*")) })
            DropdownMenuItem(text = { Text(L("chat.attachments.camera")) },
                leadingIcon = { Icon(Icons.Outlined.PhotoCamera, contentDescription = null) },
                colors = itemColors, onClick = {
                expanded = false
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launchCamera()
                else cameraPermission.launch(Manifest.permission.CAMERA)
            })
        }
    }
    if (errorMessage != null) AlertDialog(onDismissRequest = { errorMessage = null }, title = { Text(L("chat.attachments.error")) }, text = { Text(errorMessage.orEmpty()) }, confirmButton = { TextButton(onClick = { errorMessage = null }) { Text(L("common.ok")) } })
}

@Composable
fun ChatAttachmentDrafts(files: List<PendingChatAttachment>, disabled: Boolean, onRemove: (String) -> Unit) {
    if (files.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        files.forEach { file -> InputChip(selected = false, onClick = {}, label = { Text(file.name.take(35)) }, trailingIcon = {
            IconButton(onClick = { onRemove(file.id) }, enabled = !disabled, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.Close, contentDescription = "${L("chat.attachments.remove")}: ${file.name}") }
        }) }
    }
}

@Composable
fun ChatAttachmentsView(attachments: List<ChatAttachment>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    attachments.forEach { attachment ->
        key(attachment.storagePath) {
            var downloaded by remember { mutableStateOf<File?>(null) }
            var loading by remember { mutableStateOf(false) }
            var failed by remember { mutableStateOf(false) }
            LaunchedEffect(attachment.storagePath) {
                if (attachment.isImage) {
                    loading = true
                    try { downloaded = ChatAttachmentService.download(context, attachment) }
                    catch (exception: Exception) {
                        if (exception is kotlinx.coroutines.CancellationException) throw exception
                        failed = true
                    }
                    finally { loading = false }
                }
            }
            Column(Modifier.widthIn(max = 260.dp).padding(vertical = 4.dp)) {
                if (attachment.isImage && downloaded != null) {
                    val model = remember(context, downloaded) {
                        ImageRequest.Builder(context).data(downloaded).memoryCacheKey(downloaded?.absolutePath).build()
                    }
                    AsyncImage(model = model, contentDescription = attachment.name, modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp))
                }
                TextButton(enabled = !loading, onClick = {
                    scope.launch {
                        loading = true
                        failed = false
                        try {
                            val file = downloaded?.takeIf { it.isFile } ?: ChatAttachmentService.download(context, attachment).also { downloaded = it }
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, attachment.contentType)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri(attachment.name, uri) }
                            context.startActivity(Intent.createChooser(intent, L("chat.attachments.open")))
                        } catch (exception: Exception) {
                            if (exception is kotlinx.coroutines.CancellationException) throw exception
                            failed = true
                        }
                        finally { loading = false }
                    }
                }) {
                    Icon(Icons.Outlined.Description, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(attachment.name, maxLines = 2, modifier = Modifier.weight(1f, fill = false))
                    if (loading) CircularProgressIndicator(Modifier.size(18.dp))
                }
                if (failed) Text(L("chat.attachments.download_error"), color = DoorTreeTheme.destructive)
            }
        }
    }
}
