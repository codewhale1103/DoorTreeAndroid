package codewhale.doortreeandroid

import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.test.ext.junit.runners.AndroidJUnit4
import codewhale.doortreeandroid.ui.theme.DoorTreeAndroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InteracTransferSheetViewTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun copyButtonsRespondToTouchAndCopyExactPaymentValues() {
        lateinit var clipboard: ClipboardManager
        val details = InteracTransferDetails(
            id = "test-intent", chargeId = "test-charge", invoiceNumber = "RENT-test-charge",
            rentMonth = "November 2026", recipientEmail = "rent-payment0147@etransfer.doortree.co",
            recipientName = "Test Company", amount = "$1.00", amountEntry = "1.00",
            dueDate = "November 5, 2026", reference = "DoorTree Unit 1 2026-11",
            propertyName = "Maralago", unitNumber = "1", autodepositEnabled = true, status = "prepared"
        )
        compose.setContent {
            clipboard = LocalClipboardManager.current
            DoorTreeAndroidTheme {
                InteracTransferSheetView(details = details, onMarkSent = {}, onDismiss = {})
            }
        }

        val emailButton = compose.onNodeWithTag("interac.copyEmail")
        emailButton.performScrollTo().performTouchInput { click() }
        emailButton.assertTextContains("Payment email copied")
        compose.runOnIdle { assertEquals(details.recipientEmail, clipboard.getText()?.text) }

        val amountButton = compose.onNodeWithTag("interac.copyAmount")
        amountButton.performScrollTo().performTouchInput { click() }
        amountButton.assertTextContains("Amount copied")
        compose.runOnIdle { assertEquals("1.00", clipboard.getText()?.text) }

        // Repeated taps still copy and respond after the label changes.
        amountButton.performTouchInput { click() }
        amountButton.assertTextContains("Amount copied")
        compose.runOnIdle { assertEquals("1.00", clipboard.getText()?.text) }
        emailButton.performScrollTo().performTouchInput { click() }
        emailButton.assertTextContains("Payment email copied")
        compose.runOnIdle { assertEquals(details.recipientEmail, clipboard.getText()?.text) }
    }
}
