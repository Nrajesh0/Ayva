package com.focusbyrj.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.focusbyrj.app.data.bills.Bill
import com.focusbyrj.app.data.bills.BillKind
import com.focusbyrj.app.data.bills.BillRepeat
import com.focusbyrj.app.ui.screens.bills.BillEditor
import com.focusbyrj.app.ui.theme.FocusByRjTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BillStatementDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun creditCardOffersAnEditableEstimateAndKeepsManualDatesAvailable() {
        val card = Bill(kind = BillKind.CARD, title = "Coral", bank = "ICICI Bank",
            cardProduct = "icici_coral", repeat = BillRepeat.MONTHLY)
        compose.setContent { FocusByRjTheme { Surface { BillEditor(BillKind.CARD, card, close = {}) } } }
        compose.onNodeWithContentDescription("ICICI Bank Coral card design").assertExists()
        compose.onNodeWithText("Estimate from statement").performScrollTo().performClick()
        compose.onNodeWithText("Use estimate").assertIsNotEnabled()
        compose.onNodeWithText("Bill generated on").performClick()
        compose.onNodeWithText("Set date").performClick()
        compose.onNodeWithText("Use estimate").assertIsEnabled().performClick()
        compose.onNodeWithText("Monthly · 18 days after billing").assertExists()
        compose.onNodeWithText("Estimated due date").performScrollTo().performClick()
        compose.onNodeWithText("Set date").performClick()
        compose.onNodeWithText("Next & future due dates").assertExists()
    }
}
