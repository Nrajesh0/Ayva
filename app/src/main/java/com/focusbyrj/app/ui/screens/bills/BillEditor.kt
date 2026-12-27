package com.focusbyrj.app.ui.screens.bills

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.focusbyrj.app.data.bills.*
import com.focusbyrj.app.service.BillReminders
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val banks = listOf("HDFC Bank", "SBI Card", "Axis Bank", "ICICI Bank", "Kotak Mahindra Bank",
    "IDFC FIRST Bank", "AU Small Finance Bank", "American Express", "Federal Bank", "HSBC",
    "IndusInd Bank", "Bank of Baroda", "Punjab National Bank", "YES Bank", "RBL Bank", "Standard Chartered",
    "OneCard", "Slice", "Unity Bank (Roar)")

@Composable
internal fun ExistingBillEditor(id: String, close: () -> Unit) {
    BillItems { items ->
        val bill = items.firstOrNull { it.id == id }
        if (bill == null) BillPage("Edit item", close) { Text("This item is unavailable.", Modifier.padding(20.dp)) }
        else {
            val reviewed = remember(id) { bill }
            val cardName = items.firstOrNull { it.kind == BillKind.CARD && it.id == reviewed.linkedCard }?.title
            BillEditor(reviewed.kind, reviewed, linkedCardName = cardName, close = close)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun BillEditor(
    kind: BillKind, original: Bill? = null, linkedCardName: String? = null,
    onAdded: ((String) -> Unit)? = null, close: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val today = todayForBills()
    val next = remember(original, today) { original?.next(if (kind == BillKind.SUBSCRIPTION) today else null) }
    val initialDate = rememberSaveable { (next?.due ?: original?.start)?.toString().orEmpty() }
        .takeIf(String::isNotEmpty)?.let(LocalDate::parse)
    val initialNumber = rememberSaveable { next?.number ?: -1 }.takeIf { it >= 0 }
    val originalFingerprint = rememberSaveable { original?.hashCode() ?: 0 }
    val startRepeat = original?.repeat ?: if (kind == BillKind.CARD || kind == BillKind.SUBSCRIPTION || kind == BillKind.EMI) BillRepeat.MONTHLY else BillRepeat.ONCE
    val startCurrency = original?.currency ?: "INR"
    val canChangeTerms = kind != BillKind.EMI || original?.completions.isNullOrEmpty()
    val id = rememberSaveable { original?.id ?: UUID.randomUUID().toString() }

    var title by rememberSaveable { mutableStateOf(original?.title.orEmpty()) }
    var bank by rememberSaveable { mutableStateOf(original?.bank.orEmpty()) }
    var cardType by rememberSaveable { mutableStateOf((original?.cardType ?: SavedCardType.CREDIT).name) }
    var lastFour by rememberSaveable { mutableStateOf(original?.lastFour.orEmpty()) }
    var product by rememberSaveable { mutableStateOf(CardArts.canonicalId(original?.cardProduct.orEmpty())) }
    var trial by rememberSaveable { mutableStateOf(next?.isTrial == true) }
    var autoPay by rememberSaveable { mutableStateOf(original?.autoPay == true) }
    var showProducts by rememberSaveable { mutableStateOf(false) }
    var design by rememberSaveable { mutableIntStateOf(original?.design ?: 0) }
    var service by rememberSaveable { mutableStateOf(original?.service.orEmpty()) }
    var linkedCard by rememberSaveable { mutableStateOf(original?.linkedCard) }
    var billingCardLabel by rememberSaveable { mutableStateOf(linkedCardName) }
    var due by rememberSaveable { mutableStateOf(initialDate?.toString().orEmpty()) }
    var statementDays by rememberSaveable { mutableStateOf(original?.statementDays) }
    var showStatement by rememberSaveable { mutableStateOf(false) }
    var repeat by rememberSaveable { mutableStateOf(startRepeat.name) }
    var showMore by rememberSaveable { mutableStateOf(false) }
    val currency = startCurrency
    var amount by rememberSaveable { mutableStateOf((next?.amount?.takeIf { kind == BillKind.SUBSCRIPTION } ?: original?.amount)?.let { billAmountInput(it, startCurrency) }.orEmpty()) }
    var installments by rememberSaveable { mutableStateOf(original?.installments?.toString().orEmpty()) }
    var endDate by rememberSaveable { mutableStateOf(original?.finalDue?.toString().orEmpty()) }
    var alreadyPaid by rememberSaveable { mutableStateOf(original?.previouslyPaid?.takeIf { it > 0 }?.toString().orEmpty()) }
    var total by rememberSaveable { mutableStateOf(original?.repaymentTotal?.let { billAmountInput(it, startCurrency) }.orEmpty()) }
    var leads by rememberSaveable { mutableStateOf((original?.leads ?: setOf(3, 0)).toIntArray()) }
    var time by rememberSaveable { mutableStateOf((original?.remindAt ?: LocalTime.of(9, 0)).toString()) }
    var showBank by rememberSaveable { mutableStateOf(false) }
    var showServices by rememberSaveable { mutableStateOf(false) }
    var showDesign by rememberSaveable { mutableStateOf(false) }
    var showFinalDate by rememberSaveable { mutableStateOf(false) }
    var showCardLink by rememberSaveable { mutableStateOf(false) }
    var showDate by rememberSaveable { mutableStateOf(false) }
    var showReminders by rememberSaveable { mutableStateOf(false) }
    var showDiscard by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var duplicate by remember { mutableStateOf<Bill?>(null) }

    val creditOrBill = kind != BillKind.CARD || cardType == SavedCardType.CREDIT.name
    val date = if (creditOrBill) due.takeIf { it.isNotEmpty() }?.let(LocalDate::parse) else null
    val chosenRepeat = BillRepeat.valueOf(repeat)
    val window = statementDays.takeIf { creditOrBill && chosenRepeat == BillRepeat.MONTHLY && date != null }
    val snapshot = listOf(statementDays, title, bank, cardType, lastFour, design, product, trial, autoPay, service, linkedCard, due, repeat, currency, amount, installments, alreadyPaid, endDate,
        total, leads.sorted().joinToString(","), time).joinToString("\u0001")
    val savedInputs = rememberSaveable { snapshot }
    LaunchedEffect(snapshot) { error = null }
    fun finish() {
        if (original == null && onAdded != null) onAdded(id) else close()
    }

    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        runCatching { BillReminders.enqueue(context) }
        finish()
    }

    fun back() {
        when {
            saving -> Unit
            showServices -> showServices = false
            snapshot != savedInputs -> showDiscard = true
            else -> close()
        }
    }

    fun currentDraft(): Bill {
        val paid = if (kind == BillKind.EMI) alreadyPaid.ifBlank { "0" }.toIntOrNull() ?: error("Enter the number of installments already paid.") else 0
        val count = if (kind == BillKind.EMI) installments.toIntOrNull() ?: error("Enter the total number of installments.") else null
        val price = if (kind.requiresPrice || (kind == BillKind.BILL && amount.isNotBlank())) {
            parseBillAmount(amount, currency) ?: error("Enter a valid amount.")
        } else null
        val newTotal = if (kind == BillKind.EMI && total.isNotBlank()) parseBillAmount(total, currency) ?: error("Enter a valid total.") else null
        val changedDate = original == null || original.statementDays != window || date != initialDate || chosenRepeat != startRepeat || original.previouslyPaid != paid
        val number = when {
            original == null -> paid
            !changedDate -> original.startNumber
            else -> original.nextScheduleNumber(initialNumber, paid)
        }
        require(!changedDate || date == null || original?.completions?.none { it.number >= number } != false) {
            "Undo payments after this due date before changing future dates."
        }
        return (original ?: Bill(id = id, kind = kind, title = title)).copy(
            title = title.trim(), bank = bank.trim(), lastFour = lastFour, design = design, service = service,
            cardProduct = product, autoPay = autoPay,
            trialNumber = if (trial) number.coerceAtLeast(initialNumber ?: 0)
                else original?.trialNumber?.takeIf { it != next?.number },
            adjustments = original?.adjustments.orEmpty().filterKeys {
                creditOrBill && date != null && it >= number && (!changedDate || it != number)
            },
            linkedCard = linkedCard, cardType = SavedCardType.valueOf(cardType),
            statementDays = window,
            start = if (changedDate) date else original?.start, repeat = chosenRepeat, startNumber = number,
            amount = if (kind == BillKind.SUBSCRIPTION && original != null) original.amount else price,
            renewalPrices = if (kind == BillKind.SUBSCRIPTION && original != null && price != null &&
                price != (next?.amount ?: original.amount)) original.renewalPrices + ((initialNumber ?: number) to price)
                else original?.renewalPrices.orEmpty(),
            currency = currency, installments = count, previouslyPaid = paid,
            repaymentTotal = newTotal, finalDue = endDate.takeIf(String::isNotBlank)?.let(LocalDate::parse),
            leads = leads.toSet(), remindAt = LocalTime.parse(time),
        )
    }

    fun save(allowDuplicate: Boolean = false) {
        error = null
        val final = runCatching {
            check((original?.hashCode() ?: 0) == originalFingerprint) { "This item changed. Reopen it before saving." }
            currentDraft().also(Bill::validate)
        }.getOrElse {
            error = it.message ?: "Check the fields and try again."
            return
        }
        saving = true
        scope.launch(Dispatchers.Main.immediate) {
            if (original == null && kind == BillKind.CARD && final.bank.isNotBlank() && final.lastFour.isNotBlank() && !allowDuplicate) {
                duplicate = try {
                    withContext(Dispatchers.IO) {
                        BillsStore.snapshot(context).firstOrNull {
                            it.kind == BillKind.CARD && CardArts.bankKey(it.bank) == CardArts.bankKey(final.bank) && it.lastFour == final.lastFour
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = "Couldn’t check saved cards. Try again."
                    saving = false
                    return@launch
                }
                if (duplicate != null) {
                    saving = false
                    return@launch
                }
            }
            if (!billWrite(context) { BillsStore.save(context, final, original) }) {
                saving = false
                return@launch
            }
            val prefs = context.getSharedPreferences("bills_ui", 0)
            if (final.start != null && final.leads.isNotEmpty() && Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                !prefs.getBoolean("asked", false)) {
                prefs.edit().putBoolean("asked", true).apply()
                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else finish()
        }
    }

    BackHandler { back() }
    if (showServices) {
        ServicePicker({ showServices = false }) { selected ->
            if (title.isBlank() || title == SubscriptionCatalog.find(service)?.name) title = selected?.name.orEmpty()
            service = selected?.id.orEmpty()
            showServices = false
        }
        return
    }
    val label = if (kind == BillKind.BILL) "bill" else if (kind == BillKind.EMI) "EMI / loan" else kind.label.lowercase()
    BillPage(if (original == null) "Add $label" else "Edit $label", ::back) {
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (kind == BillKind.CARD) {
                EditorOption("Bank", bank.ifBlank { "Choose a bank" }, onClick = { showBank = true })
                val presets = CardArts.forBank(bank)
                if (presets.isNotEmpty()) EditorOption("Card product", when (product) {
                    BANK_COLOURS -> "Bank design"
                    else -> presets.firstOrNull { it.id == product }?.name ?: "Auto match"
                }, onClick = { showProducts = true })
                BillCardFace(Bill(id, kind, title, bank = bank, lastFour = lastFour, design = design, cardProduct = product, cardType = SavedCardType.valueOf(cardType)),
                    Modifier.fillMaxWidth())
            } else if (kind == BillKind.SUBSCRIPTION) {
                BillRow(SubscriptionCatalog.find(service)?.name ?: "Choose a service", null, kind,
                    { showServices = true }, service = service) { Icon(Icons.Default.KeyboardArrowRight, null) }
            }

            OutlinedTextField(title, { title = it.take(100) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(if (kind == BillKind.CARD) "Nickname" else "Name") })
            if (kind == BillKind.CARD) {
                OutlinedTextField(lastFour, { entered ->
                    val digits = entered.filter { it in '0'..'9' }
                    if (digits.length <= 4) {
                        lastFour = digits
                        error = null
                    } else error = "Enter the last four digits only."
                }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Last four digits (optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            if (kind == BillKind.CARD) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SavedCardType.entries.forEach { type ->
                        FilterChip(cardType == type.name, { cardType = type.name }, label = { Text(type.label) }, colors = billChipColors())
                    }
                }
            }
            if (kind != BillKind.CARD) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(amount, { amount = it.take(18) }, Modifier.weight(1f), enabled = canChangeTerms,
                        label = { Text(when (kind) {
                            BillKind.EMI -> "Installment amount"
                            BillKind.BILL -> "Amount (optional)"
                            else -> "Price"
                        }) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    Text(currency, style = MaterialTheme.typography.labelLarge)
                }
            }

            if (kind == BillKind.SUBSCRIPTION) {
                BillSwitch("Free trial", trial, { trial = it }, "Remind me before the first charge")
            }
            if (kind == BillKind.CARD && creditOrBill) {
                EditorOption("Estimate from statement",
                    window?.let { "Monthly · $it days after billing" } ?: "I only know my billing date",
                    { showStatement = true }, icon = { Icon(Icons.Default.Schedule, null) })
            }
            val dateTitle = when {
                window != null && (next?.isEstimated != false || date != initialDate || window != original?.statementDays) -> "Estimated due date"
                trial -> "Trial ends / first charge"
                kind == BillKind.SUBSCRIPTION -> "Next renewal"
                kind == BillKind.CARD && original != null -> "Next & future due dates"
                else -> "Next due date"
            }
            if (creditOrBill) EditorOption(dateTitle,
                date?.let(::shortBillDate) ?: if (kind == BillKind.CARD) "Optional" else "Choose a date",
                { showDate = true }, icon = { Icon(Icons.Default.CalendarToday, null) })
            if (window != null) {
                Text("Check each statement. Setting a due date manually replaces the estimate for future bills.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (kind == BillKind.BILL || kind == BillKind.CARD && date != null && window == null) {
                RepeatOptions(listOf(BillRepeat.ONCE, BillRepeat.WEEKLY, BillRepeat.MONTHLY, BillRepeat.YEARLY), chosenRepeat) {
                    repeat = it.name
                }
            }
            if (kind == BillKind.EMI) {
                OutlinedTextField(installments, { installments = it.filter(Char::isDigit).take(3) }, Modifier.fillMaxWidth(),
                    enabled = canChangeTerms, label = { Text("Total installments") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                if (canChangeTerms || alreadyPaid.isNotBlank()) {
                    OutlinedTextField(alreadyPaid, { alreadyPaid = it.filter(Char::isDigit).take(3) }, Modifier.fillMaxWidth(),
                        enabled = canChangeTerms, label = { Text("Installments already paid (optional)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                val count = installments.toIntOrNull()
                val nextIndex = maxOf(initialNumber ?: 0, alreadyPaid.toIntOrNull() ?: 0)
                val estimatedEnd = if (date != null && count != null && count > nextIndex) {
                    date.plusMonths((count - nextIndex - 1).toLong())
                } else null
                EditorOption("Final installment",
                    endDate.takeIf(String::isNotBlank)?.let(LocalDate::parse)?.let(::shortBillDate)
                        ?: estimatedEnd?.let(::shortBillDate) ?: "Choose an end date",
                    { if (date != null) showFinalDate = true else showDate = true },
                    icon = { Icon(Icons.Default.CalendarToday, null) })
            } else if (kind == BillKind.SUBSCRIPTION) {
                RepeatOptions(listOf(BillRepeat.MONTHLY, BillRepeat.YEARLY, BillRepeat.WEEKLY), chosenRepeat) { repeat = it.name }
            }
            if (kind == BillKind.EMI || kind == BillKind.SUBSCRIPTION) {
                BillSwitch("Autopay", autoPay, { autoPay = it }, "Check payment the day after it’s due")
            }
            if (creditOrBill && (kind != BillKind.CARD || date != null)) EditorOption("Remind me",
                if (autoPay && !trial && leads.isNotEmpty()) "After due date · ${reminderTime(LocalTime.parse(time))}"
                else reminderSummary(leads.toList(), LocalTime.parse(time)), { showReminders = true },
                icon = { Icon(Icons.Default.Schedule, null) })
            if (kind == BillKind.SUBSCRIPTION) {
                EditorOption("Billing card", if (linkedCard == null) "Optional" else billingCardLabel ?: "Unavailable", { showCardLink = true })
            }
            if (kind == BillKind.CARD || kind == BillKind.EMI) {
                TextButton(onClick = { showMore = !showMore }) { Text(if (showMore) "Fewer options" else "More options") }
                AnimatedVisibility(showMore) {
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        if (kind == BillKind.CARD) EditorOption("Card design", listOf("Product or bank art", "Deep tones", "Soft contrast")[design],
                            { showDesign = true })
                        if (kind == BillKind.EMI) {
                            OutlinedTextField(total, { total = it.take(18) }, Modifier.fillMaxWidth(), enabled = canChangeTerms,
                                label = { Text("Total repayment (optional)") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            error?.let { message ->
                Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            Button(onClick = { save() }, enabled = !saving, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (saving) "Saving…" else if (original == null) "Save" else "Save changes")
            }
        }
    }

    if (showBank) BankPicker(bank, { showBank = false }) {
        if (bank != it) {
            if (statementDays != null) {
                statementDays = null
                due = ""
            }
            if (title.isBlank() || title == bank || CardArts.forBank(bank).any { preset -> preset.name == title }) title = it
            product = ""
        }
        bank = it
        showBank = false
    }
    if (showProducts) ModalBottomSheet(onDismissRequest = { showProducts = false }) {
        var query by rememberSaveable { mutableStateOf("") }
        Column(Modifier.fillMaxHeight(0.72f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BillSection("Card product")
            SearchField(query, { query = it }, "Search card designs")
            val products = CardArts.forBank(bank)
            val matches = products.filter { it.name.contains(query.trim(), ignoreCase = true) }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 18.dp)) {
                items(matches, key = { it.id }) { preset ->
                    val sample = Bill(id, kind, preset.name, bank = bank, cardProduct = preset.id)
                    BillRow(preset.name, null, BillKind.CARD, onClick = {
                        product = preset.id
                        design = 0
                        if (title.isBlank() || title == bank || products.any { it.name == title }) title = preset.name
                        showProducts = false
                    }, card = sample) {
                        if (product == preset.id) Text("Selected", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (matches.isEmpty()) item { Text("No matching designs", Modifier.padding(10.dp)) }
                if (query.isBlank()) item {
                    TextButton(onClick = { product = ""; design = 0; showProducts = false }) { Text("Auto match") }
                    TextButton(onClick = { product = BANK_COLOURS; design = 0; showProducts = false }) { Text("Use bank design") }
                }
            }
        }
    }
    if (showStatement) {
        val existing = if (window != null && date == initialDate && original != null && original.statementDays == window) {
            original.start?.minusDays(window.toLong())?.plusMonths(((initialNumber ?: original.startNumber) - original.startNumber).toLong())
        } else window?.let { date?.minusDays(it.toLong()) }
        val variant = CardArts.product(Bill(id, kind, title, bank = bank, cardProduct = product))?.id
        StatementDialog(paymentWindow(bank, variant), existing, window, today, { showStatement = false }) { statement, days ->
            due = statementDue(statement, days).toString()
            statementDays = days
            repeat = BillRepeat.MONTHLY.name
            showStatement = false
        }
    }
    if (showDate) BillDateDialog(date, kind == BillKind.CARD, { showDate = false }) {
        statementDays = null
        due = it?.toString().orEmpty()
        showDate = false
    }
    if (showFinalDate) BillDateDialog(endDate.takeIf(String::isNotBlank)?.let(LocalDate::parse) ?: date,
        endDate.isNotBlank(), { showFinalDate = false }) { picked ->
        if (picked != null && date != null) {
            val months = java.time.temporal.ChronoUnit.MONTHS.between(java.time.YearMonth.from(date), java.time.YearMonth.from(picked))
            val prior = maxOf(initialNumber ?: 0, alreadyPaid.toIntOrNull() ?: 0)
            if (picked.isBefore(date) || months + prior !in 0L..599L) {
                error = "Choose an end date within the next 600 installments."
            } else if (!canChangeTerms && months + prior + 1 != installments.toLongOrNull()) {
                error = "Choose a date in the last scheduled month."
            } else {
                installments = (months + prior + 1).toString()
                endDate = picked.toString()
            }
        } else if (picked == null) endDate = ""
        showFinalDate = false
    }
    if (showCardLink) ModalBottomSheet(onDismissRequest = { showCardLink = false }) {
        Column(Modifier.fillMaxHeight(0.65f).padding(horizontal = 16.dp)) {
            BillSection("Billing card")
            BillItems { items ->
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { TextButton(onClick = { linkedCard = null; billingCardLabel = null; showCardLink = false }) { Text("No linked card") } }
                    items(items.filter { it.kind == BillKind.CARD && !it.archived }, key = { it.id }) { card ->
                        BillRow(card.title, card.lastFour.takeIf(String::isNotBlank)?.let { "•• $it" }, BillKind.CARD,
                            { linkedCard = card.id; billingCardLabel = card.title; showCardLink = false }, card = card)
                    }
                }
            }
        }
    }
    if (showReminders) {
        val draft = runCatching(::currentDraft).getOrElse {
            val firstNumber = if (kind == BillKind.EMI) alreadyPaid.toIntOrNull() ?: 0 else 0
            Bill(id = id, kind = kind, title = title, start = date, repeat = chosenRepeat,
                bank = bank, cardProduct = product, design = design,
                startNumber = firstNumber, installments = installments.toIntOrNull(), autoPay = autoPay,
                trialNumber = if (trial) firstNumber else null)
        }
        BillReminderSheet(draft.copy(leads = leads.toSet(), remindAt = LocalTime.parse(time)),
            close = { showReminders = false }) { selected, chosen ->
            leads = selected.toIntArray()
            time = chosen.toString()
            showReminders = false
        }
    }
    if (showDiscard) AlertDialog(
        onDismissRequest = { showDiscard = false }, title = { Text("Discard changes?") },
        dismissButton = { TextButton(onClick = { showDiscard = false }) { Text("Keep editing") } },
        confirmButton = { TextButton(onClick = close) { Text("Discard") } },
    )
    if (showDesign) ModalBottomSheet(onDismissRequest = { showDesign = false }) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BillSection("Card design")
            listOf("Product or bank art", "Deep tones", "Soft contrast").forEachIndexed { index, style ->
                val preview = Bill(id, kind, title, bank = bank, design = index, cardProduct = product)
                BillRow(style, null, kind, { design = index; showDesign = false }, card = preview) {
                    if (index == design) Text("Selected", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
internal fun EditorOption(title: String, value: String, onClick: () -> Unit, icon: (@Composable () -> Unit)? = null) {
    Surface(Modifier.fillMaxWidth().clip(BillPanelShape).clickable(onClick = onClick), shape = BillPanelShape,
        color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(14.dp).heightIn(min = 30.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            icon?.invoke()
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f, fill = false))
            Icon(Icons.Default.KeyboardArrowRight, null)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RepeatOptions(options: List<BillRepeat>, current: BillRepeat, select: (BillRepeat) -> Unit) {
    Column {
        Text("Repeat", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            options.forEach { value -> FilterChip(current == value, { select(value) }, label = { Text(value.label) }, colors = billChipColors()) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BillDateDialog(current: LocalDate?, removable: Boolean, close: () -> Unit, select: (LocalDate?) -> Unit) {
    val today = todayForBills()
    val state = rememberDatePickerState(
        initialSelectedDateMillis = current?.toEpochDay()?.times(86_400_000L),
        initialDisplayedMonthMillis = (current ?: today).toEpochDay() * 86_400_000L,
        yearRange = 1900..2199,
    )
    DatePickerDialog(onDismissRequest = close, confirmButton = {
        TextButton(onClick = { state.selectedDateMillis?.let { select(LocalDate.ofEpochDay(it / 86_400_000L)) } },
            enabled = state.selectedDateMillis != null) { Text("Set date") }
    }, dismissButton = {
        if (removable && current != null) TextButton(onClick = { select(null) }) { Text("Remove date") }
        else TextButton(onClick = close) { Text("Cancel") }
    }) {
        Column {
            Row(Modifier.padding(start = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { select(today) }) { Text("Today") }
                TextButton(onClick = { select(today.plusDays(1)) }) { Text("Tomorrow") }
            }
            DatePicker(state)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun BillReminderSheet(
    schedule: Bill, close: () -> Unit, saving: Boolean = false,
    save: (Set<Int>, LocalTime) -> Unit,
) {
    var selected by rememberSaveable(schedule.id) { mutableStateOf(schedule.leads.toIntArray()) }
    var time by rememberSaveable(schedule.id) { mutableStateOf(schedule.remindAt.toString()) }
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    var showCustom by rememberSaveable { mutableStateOf(false) }
    var customDays by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val pendingCustom = showCustom && customDays.isNotBlank()
    val customLead = customDays.toIntOrNull()?.takeIf { it in 1..60 && (it in selected || selected.size < 10) }
    val draftLeads = selected.toSet() + listOfNotNull(customLead.takeIf { pendingCustom })
    val draft = schedule.copy(leads = draftLeads, remindAt = LocalTime.parse(time))
    val kind = schedule.kind
    val trial = schedule.next(todayForBills())?.isTrial == true
    val now = ZonedDateTime.now()
    val next = remember(draft, now.toLocalDate(), now.hour, now.minute) { BillReminders.nextAlert(context, draft, now) }
    var blocked by remember { mutableStateOf(BillReminders.notificationsBlocked(context, kind)) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        blocked = BillReminders.notificationsBlocked(context, kind)
    }
    ModalBottomSheet(
        onDismissRequest = { if (!saving) close() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BillSection("Remind me")
            Column(Modifier.heightIn(max = 390.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (kind == BillKind.CARD) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BillCardThumb(schedule)
                        Column {
                            Text(schedule.title.ifBlank { "Card reminder" }, style = MaterialTheme.typography.titleMedium)
                            if (schedule.bank.isNotBlank()) Text(schedule.bank, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (blocked) BillRow("Notifications are off", "Open Android settings", kind, onClick = {
                    BillReminders.openNotificationSettings(context, kind)
                })
                val preview = when {
                    draftLeads.isEmpty() -> "Reminders off"
                    draft.start == null -> "Choose a due date to schedule reminders."
                    draft.paused -> "Resume reminders to receive alerts."
                    next == null -> "No future alerts. Try a later time or select the due date."
                    else -> "Next alert · ${shortBillDate(next.toLocalDate())} · ${reminderTime(next.toLocalTime())}"
                }
                Text(preview, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                EditorOption("Time", reminderTime(LocalTime.parse(time)), { pickingTime = true },
                    icon = { Icon(Icons.Default.Schedule, null) })
                if (schedule.autoPay && !trial) {
                    BillSwitch("Check after due date", selected.isNotEmpty(),
                        { selected = if (it) intArrayOf(3) else intArrayOf() })
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val presets = if (kind == BillKind.SUBSCRIPTION && schedule.repeat == BillRepeat.YEARLY)
                            listOf(30, 14, 7, 5, 3, 2, 1, 0) else listOf(7, 5, 3, 2, 1, 0)
                        (presets + selected.toList()).distinct().sortedDescending().forEach { value ->
                            FilterChip(selected = value in selected, enabled = value in selected || selected.size < 10, onClick = {
                                selected = if (value in selected) selected.filterNot { it == value }.toIntArray() else selected + value
                            }, label = { Text(when (value) {
                                0 -> if (kind == BillKind.SUBSCRIPTION) "On renewal day" else "On due date"
                                1 -> "1 day before"
                                else -> "$value days before"
                            }) }, colors = billChipColors())
                        }
                        FilterChip(showCustom, { showCustom = !showCustom }, enabled = selected.size < 10 || showCustom,
                            label = { Text("Custom") }, colors = billChipColors())
                    }
                    AnimatedVisibility(showCustom) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(customDays, { customDays = it.filter { digit -> digit in '0'..'9' }.take(2) },
                                Modifier.weight(1f), singleLine = true, label = { Text("Days before (1–60)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                            TextButton(enabled = customLead != null, onClick = {
                                val lead = customLead ?: return@TextButton
                                if (lead !in selected) selected += lead
                                customDays = ""
                                showCustom = false
                            }) { Text("Add") }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = {
                    selected = intArrayOf()
                    customDays = ""
                    showCustom = false
                }, enabled = !saving && (selected.isNotEmpty() || pendingCustom)) { Text("Turn off") }
                Button(onClick = { save(draftLeads, LocalTime.parse(time)) }, enabled = !saving && (!pendingCustom || customLead != null),
                    modifier = Modifier.weight(1f)) { Text(if (saving) "Saving…" else "Done") }
            }
        }
    }
    if (pickingTime) {
        val context = LocalContext.current
        val local = LocalTime.parse(time)
        val picker = rememberTimePickerState(local.hour, local.minute, android.text.format.DateFormat.is24HourFormat(context))
        AlertDialog(
            onDismissRequest = { pickingTime = false }, title = { Text("Reminder time") }, text = { TimeInput(picker) },
            confirmButton = { TextButton(onClick = {
                time = LocalTime.of(picker.hour, picker.minute).toString()
                pickingTime = false
            }) { Text("Set time") } },
            dismissButton = { TextButton(onClick = { pickingTime = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun BillSwitch(title: String, checked: Boolean, change: (Boolean) -> Unit, caption: String? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (caption != null) Text(caption, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, change)
    }
}

private fun reminderTime(time: LocalTime) = time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

private fun reminderSummary(days: List<Int>, time: LocalTime) = when {
    days.isEmpty() -> "Off"
    days.size == 2 && 0 in days -> "${days.max()}d before + due day · ${reminderTime(time)}"
    days.size != 1 -> "${days.size} reminders · ${reminderTime(time)}"
    days.single() == 0 -> "On the day · ${reminderTime(time)}"
    days.single() == 1 -> "1 day before · ${reminderTime(time)}"
    else -> "${days.single()} days before · ${reminderTime(time)}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BankPicker(current: String, close: () -> Unit, select: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = close) {
        Column(Modifier.padding(horizontal = 16.dp).fillMaxHeight(0.75f)) {
            BillSection("Bank")
            SearchField(query, { query = it }, "Search banks")
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(vertical = 9.dp)) {
                items(banks.filter { it.contains(query.trim(), ignoreCase = true) }) { bank ->
                    BillRow(bank, null, BillKind.CARD, { select(bank) }, issuer = bank)
                }
                item {
                    TextButton(onClick = { select(query.trim().take(60)) }) {
                        Text(if (query.isBlank()) "No bank" else "Use “${query.trim()}”")
                    }
                }
                if (current.isNotBlank()) item { TextButton(onClick = { select("") }) { Text("Remove bank") } }
            }
        }
    }
}

@Composable
private fun ServicePicker(close: () -> Unit, select: (SubscriptionService?) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(false) }
    BillPage("Choose a service", close) {
        val popular = query.isBlank() && category == null
        val results = remember(query, category) { SubscriptionCatalog.search(query, category) }
        Column(Modifier.padding(horizontal = 16.dp)) {
            SearchField(query, { query = it }, "Search services or categories")
            Box {
                TextButton(onClick = { expanded = true }) {
                    Text(category ?: "All categories")
                    Icon(Icons.Default.KeyboardArrowDown, "Choose category")
                }
                DropdownMenu(expanded, { expanded = false }, Modifier.heightIn(max = 360.dp)) {
                    DropdownMenuItem(text = { Text("All categories") }, onClick = { category = null; expanded = false })
                    SubscriptionCatalog.categories.forEach { (group, entries) ->
                        DropdownMenuItem(text = { Text("$group (${entries.size})") },
                            onClick = { category = group; expanded = false })
                    }
                }
            }
            key(query, category) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                    item { TextButton(onClick = { select(null) }) { Text("+ Add a custom service") } }
                    if (popular) {
                        item { BillSection("Popular in India") }
                        items(SubscriptionCatalog.popular.chunked(2)) { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { service ->
                                    Surface(Modifier.weight(1f).heightIn(min = 91.dp).clip(BillPanelShape)
                                        .clickable { select(service) }, shape = BillPanelShape,
                                        color = MaterialTheme.colorScheme.surface) {
                                        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                            BillGlyph(BillKind.SUBSCRIPTION, service.id, service.name)
                                            Text(service.name, modifier = Modifier.padding(top = 5.dp), style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                }
                            }
                        }
                        item { BillSection("All other services") }
                    }
                    if (results.isEmpty()) item { Text("No services found") }
                    items(results, key = { it.id }) { service ->
                        BillRow(service.name, null, BillKind.SUBSCRIPTION, { select(service) }, service = service.id)
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchField(query: String, update: (String) -> Unit, label: String) {
    OutlinedTextField(query, { update(it.take(60)) }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(label) }, leadingIcon = { Icon(Icons.Default.Search, null) })
}

@Composable
private fun StatementDialog(hint: PaymentWindow, existing: LocalDate?, window: Int?, today: LocalDate,
                            close: () -> Unit, apply: (LocalDate, Int) -> Unit) {
    var statement by rememberSaveable { mutableStateOf(existing?.toString()) }
    var daysText by rememberSaveable { mutableStateOf((window ?: hint.days)?.toString().orEmpty()) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var pickingDue by rememberSaveable { mutableStateOf(false) }
    var gapError by rememberSaveable { mutableStateOf(false) }
    val issued = statement?.let(LocalDate::parse)
    val days = daysText.toIntOrNull()?.takeIf { it in 1..60 }
    val estimate = if (issued != null && days != null) statementDue(issued, days) else null
    AlertDialog(onDismissRequest = close, title = { Text("Estimate monthly due dates") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            EditorOption("Bill generated on", issued?.let(::shortBillDate) ?: "Choose statement date",
                { picking = true }, icon = { Icon(Icons.Default.CalendarToday, null) })
            Text(hint.note, style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(daysText, { gapError = false; daysText = it.filter(Char::isDigit).take(2) },
                label = { Text("Days after billing") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = daysText.isNotEmpty() && days == null)
            if (issued != null) {
                TextButton(onClick = { pickingDue = true }) { Text("Calculate gap from this bill’s due date") }
                if (gapError) Text("Choose a due date 1–60 days after billing.", color = MaterialTheme.colorScheme.error)
            }
            if (days == null) Text("Enter 1 to 60 calendar days. The billing day is day zero.")
            if (estimate != null) {
                Text("Estimated due date · ${shortBillDate(estimate)}", style = MaterialTheme.typography.titleMedium)
                if (estimate < today) Text("This estimate has already passed.", color = MaterialTheme.colorScheme.error)
            }
            Text("Check the due date on every statement. Your bank can change the payment window. Reminders use this estimate until you correct it.",
                style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = {
        TextButton(enabled = !gapError && estimate != null && estimate.year in 1900..2199, onClick = {
            if (issued != null && days != null) apply(issued, days)
        }) { Text("Use estimate") }
    }, dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
    if (pickingDue && issued != null) BillDateDialog(estimate ?: issued, false, { pickingDue = false }) { selected ->
        if (selected != null) {
            val gap = java.time.temporal.ChronoUnit.DAYS.between(issued, selected)
            gapError = gap !in 1L..60L
            if (!gapError) daysText = gap.toString()
        }
        pickingDue = false
    }
    if (picking) BillDateDialog(issued ?: today, false, { picking = false }) {
        gapError = false
        statement = it?.toString()
        picking = false
    }
}
