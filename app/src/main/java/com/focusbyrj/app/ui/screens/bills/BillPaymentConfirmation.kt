package com.focusbyrj.app.ui.screens.bills

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.focusbyrj.app.data.bills.Bill
import com.focusbyrj.app.data.bills.BillCompletion
import com.focusbyrj.app.data.bills.BillKind
import com.focusbyrj.app.data.bills.BillOccurrence
import com.focusbyrj.app.data.bills.BillsStore
import com.focusbyrj.app.service.BillReminders
import java.time.LocalDate

internal data class BillPaymentReceipt(val bill: Bill, val completion: BillCompletion) {
    fun nextDue(today: LocalDate): LocalDate? = bill.copy(completions = bill.completions + completion).next(today)?.due
}

internal suspend fun recordBillPayment(context: Context, item: BillOccurrence, today: LocalDate): BillPaymentReceipt? {
    var completion: BillCompletion? = null
    if (!billWrite(context) {
        completion = BillsStore.complete(context, item, today)
    }) return null
    return completion?.let {
        runCatching { BillReminders.cancelOccurrence(context, item) }
        BillPaymentReceipt(item.bill, it)
    }
}

@Composable
internal fun BillPaymentConfirmation(
    payment: BillPaymentReceipt, nextDue: LocalDate?, showBillName: Boolean,
    onUndo: () -> Unit, onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val label = when (payment.bill.kind) {
        BillKind.SUBSCRIPTION -> "Renewal confirmed"
        BillKind.EMI -> "Installment recorded"
        else -> "Marked paid"
    }
    val details = listOfNotNull(
        payment.bill.title.takeIf { showBillName },
        nextDue?.let { "Next due ${shortBillDate(it)}" },
    ).joinToString(" · ")
    Surface(shape = BillPanelShape, modifier = Modifier.fillMaxWidth(), color = colors.surfaceContainerHigh) {
        Row(
            Modifier.padding(start = 14.dp, top = 10.dp, end = 4.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(36.dp).background(colors.tertiaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Check, null, Modifier.size(20.dp), tint = colors.onTertiaryContainer)
            }
            Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(label, color = colors.onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (details.isNotEmpty()) Text(details, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onUndo) { Text("Undo") }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, "Dismiss payment confirmation", Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                }
            }
        }
    }
}
