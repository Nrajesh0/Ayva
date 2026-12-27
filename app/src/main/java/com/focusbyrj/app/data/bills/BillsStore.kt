package com.focusbyrj.app.data.bills

import android.content.Context
import androidx.core.util.AtomicFile
import com.focusbyrj.app.util.backup.EncryptedSnapshotFile
import com.focusbyrj.app.util.backup.MaintenanceGate
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import org.json.JSONArray
import org.json.JSONObject

internal object BillsStore {
    private val lock = Any()
    private val changes = MutableStateFlow(0L)
    private const val MAX_ITEMS = 500
    private const val MAX_BYTES = 2_000_000

    private fun file(context: Context) = File(context.applicationContext.filesDir, "ayva_bills.enc")

    private fun read(context: Context): List<Bill> {
        val file = file(context)
        val backup = File(file.path + ".bak")
        if (!file.exists() && !backup.exists()) return emptyList()
        require(maxOf(file.length(), backup.length()) <= MAX_BYTES + 128) { "Bills storage is too large." }
        return decode(JSONObject(EncryptedSnapshotFile.read(file)))
    }

    fun snapshot(context: Context): List<Bill> = synchronized(lock) { read(context) }

    fun observe(context: Context) = combine(changes, MaintenanceGate.busy) { _, busy ->
        if (busy) null else runCatching { snapshot(context) }
    }.flowOn(Dispatchers.IO)

    fun save(context: Context, bill: Bill, reviewed: Bill?) = change(context) { items ->
        check(items.firstOrNull { it.id == bill.id } == reviewed) { "This item changed. Reopen it before saving." }
        items.filterNot { it.id == bill.id } + bill
    }

    fun remove(context: Context, reviewed: Bill) = change(context) { items ->
        check(items.firstOrNull { it.id == reviewed.id } == reviewed) { "This item changed. Reopen it before deleting." }
        items.filterNot { it.id == reviewed.id }.map { item ->
            if (item.linkedCard == reviewed.id) item.copy(linkedCard = null) else item
        }
    }

    fun findOpen(context: Context, id: String, number: Int, due: LocalDate): BillOccurrence? =
        snapshot(context).firstOrNull { it.id == id }?.openOccurrence(BillCycle(number, due))

    fun complete(context: Context, item: BillOccurrence, recorded: LocalDate): BillCompletion? =
        complete(context, item.bill.id, item.number, item.due, recorded, item)

    fun complete(context: Context, id: String, number: Int, due: LocalDate, recorded: LocalDate,
        reviewed: BillOccurrence? = null,
    ): BillCompletion? {
        var receipt: BillCompletion? = null
        change(context) { items ->
            items.map { bill ->
                val event = bill.takeIf { it.id == id }?.openOccurrence(BillCycle(number, due)) ?: return@map bill
                if ((bill.autoPay || event.isTrial) && recorded < event.due) return@map bill
                if (reviewed != null && (event.amount != reviewed.amount || event.isTrial != reviewed.isTrial ||
                        bill.autoPay != reviewed.bill.autoPay || bill.currency != reviewed.bill.currency)) return@map bill
                val result = BillCompletion(number, event.due, recorded, event.amount)
                receipt = result
                bill.copy(completions = bill.completions + result)
            }
        }
        return receipt
    }

    fun undo(context: Context, id: String, receipt: BillCompletion) = change(context) { items ->
        items.map { bill ->
            if (bill.id == id && !bill.ended && receipt in bill.completions) {
                check(bill.occurrence(receipt.number)?.due == receipt.due) {
                    "The schedule changed. Edit the due date to reopen this payment."
                }
                bill.copy(completions = bill.completions - receipt)
            } else bill
        }
    }

    private fun change(context: Context, update: (List<Bill>) -> List<Bill>) = MaintenanceGate.write {
        synchronized(lock) {
            val previous = read(context)
            val replacement = update(previous)
            if (previous != replacement) write(context, replacement)
        }
    }

    private fun write(context: Context, items: List<Bill>) {
        validate(items)
        EncryptedSnapshotFile.write(file(context), encode(items).toString())
        changes.value++
    }

    fun export(context: Context): JSONObject = encode(snapshot(context))

    fun restore(context: Context, document: JSONObject?, replace: Boolean): Int {
        if (document == null) return 0
        val incoming = decode(document)
        var count = incoming.size
        change(context) { current ->
            if (replace) incoming else {
                // Reinstalling the same backup must not schedule a second reminder for the same item.
                val existing = current.mapTo(hashSetOf()) { it.id }
                val added = incoming.filterNot { it.id in existing }
                count = added.size
                current + added
            }
        }
        return count
    }

    // Stored inside the authenticated before-state journal. Null denotes a previously absent file.
    fun recovery(context: Context): JSONObject? = synchronized(lock) {
        val local = file(context)
        if (!local.exists() && !File(local.path + ".bak").exists()) null else export(context)
    }

    fun recover(context: Context, prior: JSONObject?) = MaintenanceGate.write {
        synchronized(lock) {
            if (prior == null) {
                val local = file(context)
                AtomicFile(local).delete()
                check(listOf(local, File(local.path + ".bak"), File(local.path + ".new")).none(File::exists)) {
                    "Could not restore the previous Bills state."
                }
                changes.value++
            } else write(context, decode(prior))
        }
    }

    fun decode(document: JSONObject): List<Bill> {
        require(document.getInt("version") in 1..2) { "This Bills backup version is unsupported." }
        require(document.toString().toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Bills data is too large." }
        val items = document.getJSONArray("items")
        require(items.length() <= MAX_ITEMS) { "Bills supports up to $MAX_ITEMS saved items." }
        return List(items.length()) { decodeBill(items.getJSONObject(it)) }.also(::validate)
    }

    private fun validate(items: List<Bill>) {
        require(items.size <= MAX_ITEMS) { "Bills supports up to $MAX_ITEMS saved items." }
        require(items.map { it.id }.distinct().size == items.size) { "Duplicate Bills identifiers." }
        items.forEach(Bill::validate)
    }

    private fun encode(items: List<Bill>) = JSONObject()
        .put("version", 2).put("items", JSONArray(items.map(::encodeBill)))
        .also { require(it.toString().toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Bills storage is full. Your existing items were kept." } }

    private fun encodeBill(b: Bill) = JSONObject()
        .put("id", b.id).put("kind", b.kind.name).put("title", b.title)
        .putOpt("statementDays", b.statementDays)
        .putOpt("start", b.start?.toString()).put("repeat", b.repeat.name).put("startNumber", b.startNumber)
        .put("bank", b.bank).put("cardType", b.cardType.name).put("lastFour", b.lastFour)
        .put("design", b.design).put("service", b.service).putOpt("linkedCard", b.linkedCard)
        .putOpt("amount", b.amount).put("currency", b.currency)
        .putOpt("installments", b.installments).put("previouslyPaid", b.previouslyPaid).putOpt("repaymentTotal", b.repaymentTotal)
        .putOpt("finalDue", b.finalDue?.toString())
        .put("leads", JSONArray(b.leads.sorted())).put("time", b.remindAt.toString())
        .put("cardProduct", b.cardProduct).putOpt("trialNumber", b.trialNumber).put("autoPay", b.autoPay)
        .putOpt("endedOn", b.endedOn?.toString()).putOpt("closingAmount", b.closingAmount)
        .put("renewalPrices", JSONArray(b.renewalPrices.toSortedMap().map { (number, price) ->
            JSONObject().put("number", number).put("amount", price)
        }))
        .put("adjustments", JSONArray(b.adjustments.toSortedMap().map { (number, edit) ->
            JSONObject().put("number", number).put("due", edit.due.toString()).putOpt("amount", edit.amount)
        }))
        .put("paused", b.paused).put("pinned", b.pinned).put("archived", b.archived)
        .put("completions", JSONArray(b.completions.map {
            JSONObject().put("number", it.number).put("due", it.due.toString())
                .put("recorded", it.recorded.toString()).putOpt("amount", it.amount)
        }))

    private fun decodeBill(o: JSONObject): Bill {
        val leads = o.getJSONArray("leads")
        val completions = o.getJSONArray("completions")
        require(leads.length() <= 10 && completions.length() <= Bill.MAX_OCCURRENCES)
        val adjustments = o.optJSONArray("adjustments") ?: JSONArray()
        require(adjustments.length() <= Bill.MAX_OCCURRENCES)
        val changes = buildMap {
            for (index in 0 until adjustments.length()) {
                val entry = adjustments.getJSONObject(index)
                val previous = put(entry.getInt("number"),
                    BillAdjustment(LocalDate.parse(entry.getString("due")), entry.optionalLong("amount")))
                require(previous == null)
            }
        }
        val prices = o.optJSONArray("renewalPrices") ?: JSONArray()
        require(prices.length() <= Bill.MAX_OCCURRENCES)
        val revisions = buildMap {
            for (index in 0 until prices.length()) {
                val entry = prices.getJSONObject(index)
                require(put(entry.getInt("number"), entry.getLong("amount")) == null)
            }
        }
        return Bill(
            id = o.getString("id"), kind = BillKind.valueOf(o.getString("kind")), title = o.getString("title"),
            statementDays = if (o.isNull("statementDays")) null else o.getInt("statementDays"),
            start = if (o.isNull("start")) null else LocalDate.parse(o.getString("start")),
            repeat = BillRepeat.valueOf(o.getString("repeat")), startNumber = o.getInt("startNumber"),
            bank = o.getString("bank"), cardType = SavedCardType.valueOf(o.optString("cardType", "CREDIT")),
            lastFour = o.getString("lastFour"), design = o.getInt("design"),
            service = o.getString("service"), linkedCard = if (o.isNull("linkedCard")) null else o.getString("linkedCard"),
            amount = o.optionalLong("amount"), currency = o.getString("currency"),
            installments = if (o.isNull("installments")) null else o.getInt("installments"),
            previouslyPaid = o.getInt("previouslyPaid"), repaymentTotal = o.optionalLong("repaymentTotal"),
            finalDue = if (o.isNull("finalDue")) null else LocalDate.parse(o.getString("finalDue")),
            leads = List(leads.length()) { leads.getInt(it) }.toSet(), remindAt = LocalTime.parse(o.getString("time")),
            paused = o.getBoolean("paused"), pinned = o.getBoolean("pinned"), archived = o.getBoolean("archived"),
            cardProduct = o.optString("cardProduct"),
            trialNumber = if (o.isNull("trialNumber")) null else o.getInt("trialNumber"),
            autoPay = o.optBoolean("autoPay"),
            endedOn = if (o.isNull("endedOn")) null else LocalDate.parse(o.getString("endedOn")),
            closingAmount = o.optionalLong("closingAmount"), adjustments = changes, renewalPrices = revisions,
            completions = List(completions.length()) { index ->
                val c = completions.getJSONObject(index)
                BillCompletion(c.getInt("number"), LocalDate.parse(c.getString("due")),
                    LocalDate.parse(c.getString("recorded")), c.optionalLong("amount"))
            },
        )
    }

    private fun JSONObject.optionalLong(key: String): Long? = if (isNull(key)) null else getLong(key)
}
