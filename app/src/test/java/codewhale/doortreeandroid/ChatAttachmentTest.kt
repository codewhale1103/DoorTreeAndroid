package codewhale.doortreeandroid

import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.*
import org.junit.Test

class ChatAttachmentTest {
    private val attachment = ChatAttachment("file", "lease.pdf", "application/pdf", 4, "chatAttachments/landlord/tenant/message/file")
    @Test fun parsesWebAndIosMetadataWithoutPublicDownloadUrls() {
        assertEquals(listOf(attachment), ChatAttachment.parse(mapOf("attachment0" to attachment.payload())))
        assertEquals(listOf(attachment), ChatAttachment.parse(buildJsonObject { put("attachment0", attachment.json()) }))
        assertEquals("lease.pdf", ChatAttachmentService.preview("", listOf(attachment)))
    }
    @Test fun rejectsInvalidPathsAndSizesAndSupportsLegacyMessages() {
        assertTrue(ChatAttachment.parse(null).isEmpty())
        assertTrue(ChatAttachment.parse(mapOf("attachment0" to attachment.copy(storagePath = "https://example.test/file").payload())).isEmpty())
        assertTrue(ChatAttachment.parse(mapOf("attachment0" to attachment.copy(size = 0).payload())).isEmpty())
        assertTrue(ChatAttachment.parse(mapOf("attachment0" to attachment.copy(size = MAX_CHAT_ATTACHMENT_BYTES + 1L).payload())).isEmpty())
        assertEquals("Hello", ChatAttachmentService.preview("Hello", emptyList()))
    }
}
