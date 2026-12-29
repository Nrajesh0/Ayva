package com.focusbyrj.app.ui.screens.bills

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.focusbyrj.app.data.bills.*
import com.focusbyrj.app.ui.theme.FocusByRjTheme
import com.focusbyrj.app.util.AppThemeManager
import com.focusbyrj.app.util.ThemeMode
import java.io.File
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-rIN-w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BillCalendarUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun walletShowsVariantFacesAndSwipesToNextCard() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        AppThemeManager.init(app)
        AppThemeManager.setThemeMode(app, ThemeMode.OLED)
        val cards = listOf(
            Bill(kind = BillKind.CARD, title = "Shopping", bank = "Axis Bank", cardProduct = "axis_flipkart", lastFour = "4321"),
            Bill(kind = BillKind.CARD, title = "Travel", bank = "IndusInd Bank", cardProduct = "indusind_legend"),
            Bill(kind = BillKind.CARD, title = "Everyday", bank = "ICICI Bank", cardProduct = "icici_amazon")
        )
        lateinit var view: android.view.View
        compose.setContent {
            view = LocalView.current
            FocusByRjTheme {
                Surface {
                    Column(Modifier.fillMaxSize().padding(16.dp)) {
                        BillCardStack(cards, LocalDate.of(2026, 12, 17), {}, null, {})
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("Show Shopping").assertIsSelected()
        fun captureWallet(name: String) = compose.runOnIdle {
            val root = view.rootView
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            File("build/test-results/testDebugUnitTest/$name.png").apply {
                parentFile!!.mkdirs()
                outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            bitmap.recycle()
        }
        captureWallet("bills-wallet")
        compose.runOnIdle { AppThemeManager.setThemeMode(app, ThemeMode.LIGHT) }
        compose.waitForIdle()
        captureWallet("bills-wallet-light")
        compose.runOnIdle { AppThemeManager.setThemeMode(app, ThemeMode.OLED) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Axis Bank Flipkart card design", useUnmergedTree = true)
            .performTouchInput { swipeLeft() }
        compose.onNodeWithContentDescription("Show Travel").assertIsSelected()
        compose.onNodeWithText("Spread cards").performClick()
        compose.onNodeWithText("Stack cards").assertExists()
        compose.waitForIdle()
        captureWallet("bills-wallet-spread")
    }

    @Test fun issuerArtworkMasksThePreviousCardAndKeepsPersonalDetailsOutside() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        AppThemeManager.init(app)
        AppThemeManager.setThemeMode(app, ThemeMode.LIGHT)
        lateinit var view: android.view.View
        compose.setContent {
            view = LocalView.current
            FocusByRjTheme {
                Surface {
                    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        fun card(bank: String, name: String, product: String) = Bill(kind = BillKind.CARD,
                            title = name, bank = bank, cardProduct = product, lastFour = "1234")
                        BillCardFace(card("Axis Bank", "Flipkart", "axis_flipkart"), Modifier.fillMaxWidth())
                        BillCardFace(card("ICICI Bank", "Amazon Pay", "icici_amazon"), Modifier.fillMaxWidth())
                        BillCardFace(card("Axis Bank", "Travel", "axis_magnus"),
                            Modifier.fillMaxWidth().background(Color.Magenta).testTag("portrait"))
                    }
                }
            }
        }
        val bounds = compose.onNodeWithTag("portrait").fetchSemanticsNode().boundsInRoot
        val image = compose.onNodeWithContentDescription("Axis Bank Magnus card design").fetchSemanticsNode().boundsInRoot
        val label = compose.onNodeWithText("Travel").fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(label.top >= image.bottom)
        compose.runOnIdle {
            val root = view.rootView
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            val y = image.center.y.toInt()
            val surface = bitmap.getPixel(4, y)
            org.junit.Assert.assertEquals(surface, bitmap.getPixel(bounds.left.toInt() + 20, y))
            org.junit.Assert.assertNotEquals(surface, bitmap.getPixel(image.center.x.toInt(), y))
            File("build/test-results/testDebugUnitTest/bills-variants.png").apply {
                parentFile!!.mkdirs()
                outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            bitmap.recycle()
        }
    }

    @Test fun calendarShowsRealPaymentsFiltersDaysAndPagesAcrossYears() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        AppThemeManager.init(app)
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        AppThemeManager.setThemeMode(app, ThemeMode.LIGHT)
        val today = LocalDate.of(2026, 12, 17)
        fun plan(id: String, day: Int, price: Long) {
            val due = today.withDayOfMonth(day)
            val bill = Bill(kind = BillKind.SUBSCRIPTION, title = SubscriptionCatalog.find(id)!!.name, service = id,
                repeat = BillRepeat.MONTHLY, start = due, amount = price,
                completions = if (day < 17) listOf(BillCompletion(0, due, due, price)) else emptyList())
            BillsStore.save(app, bill, null)
        }
        val paidDate = today.withDayOfMonth(10)
        BillsStore.save(app, Bill(kind = BillKind.CARD, title = "Shopping", bank = "Axis Bank",
            cardProduct = "axis_flipkart", start = paidDate,
            completions = listOf(BillCompletion(0, paidDate, paidDate, null))), null)
        fun paidCard(day: Int, product: String, name: String) {
            val date = today.withDayOfMonth(day)
            BillsStore.save(app, Bill(kind = BillKind.CARD, title = name, bank = "IndusInd Bank",
                cardProduct = product, start = date,
                completions = listOf(BillCompletion(0, date, date, null))), null)
        }
        paidCard(18, "indusind_legend", "Legend")
        paidCard(18, "indusind_tiger", "Tiger")
        paidCard(21, "indusind_pinnacle", "Pinnacle")
        plan("youtube", 2, 14900)
        plan("google_one", 6, 13000)
        plan("spotify", 18, 11900)
        plan("apple_music", 21, 9900)
        plan("dropbox", 24, 69900)
        plan("netflix", 28, 19900)
        lateinit var view: android.view.View
        compose.setContent {
            view = LocalView.current
            FocusByRjTheme {
                Surface { BillsScreen({ _, _ -> }, {}, {}, {}, {}, today) }
            }
        }
        fun waitFor(label: String) = compose.waitUntil(10_000) {
            compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        }
        waitFor("₹1,116.00")
        compose.waitForIdle()
        fun capture(filename: String) = compose.runOnIdle {
            val root = view.rootView
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            File("build/test-results/testDebugUnitTest/$filename.png").apply {
                parentFile!!.mkdirs()
                outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            bitmap.recycle()
        }
        compose.onNodeWithContentDescription("Axis Bank Flipkart card design", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("+1").assertIsDisplayed()
        compose.onNodeWithContentDescription("1 open, 2 paid", substring = true).assertIsDisplayed()
        capture("bills-calendar")
        compose.onNodeWithText("By date").performClick()
        compose.onNodeWithText("By amount").performClick()
        compose.onNodeWithContentDescription("18 December 2026", substring = true).performClick()
        waitFor("Show full month")
        compose.onNodeWithText("Spotify").assertExists()
        compose.onNodeWithTag("bills-list").performScrollToNode(hasText("Tiger"))
        compose.onNodeWithText("Legend").assertIsDisplayed()
        compose.onNodeWithText("Tiger").assertExists()
        capture("bills-shared-day")
        compose.onNodeWithTag("bills-list").performScrollToIndex(0)
        compose.onNodeWithText("Show full month").performClick()
        compose.onNodeWithContentDescription("Next month").performClick()
        waitFor("January")
        compose.onNodeWithText("Back to this month").performClick()
        waitFor("December")

        compose.runOnIdle { AppThemeManager.setThemeMode(app, ThemeMode.OLED) }
        compose.onNodeWithText("4 unpaid", substring = true).assertIsDisplayed()
        capture("bills-oled")
        compose.onNodeWithContentDescription("18 December 2026", substring = true).performClick()
        waitFor("Show full month")
        compose.onNodeWithTag("bill-month-pages").performTouchInput { swipeLeft() }
        waitFor("January")
        waitFor("₹1,395.00")
        compose.onNodeWithText("Show full month").assertDoesNotExist()
        compose.onNodeWithText("6 unpaid", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("bill-month-pages").performTouchInput { swipeRight() }
        waitFor("December")
        waitFor("₹1,116.00")
        compose.onNodeWithText("Back to this month").assertDoesNotExist()
        compose.onNodeWithTag("bills-list").performScrollToNode(hasText("EMIs & loans"))
        compose.onNodeWithText("Manage bills").assertIsDisplayed()
        compose.onNodeWithText("Subscriptions").assertHasClickAction()
        capture("bills-agenda")
        compose.runOnIdle { AppThemeManager.setThemeMode(app, ThemeMode.LIGHT) }
        compose.waitForIdle()
        capture("bills-agenda-light")
    }
}
