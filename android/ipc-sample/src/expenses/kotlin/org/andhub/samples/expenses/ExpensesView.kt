package org.andhub.samples.expenses

import org.andhub.sms.core.expenses.ReceiptDirection
import org.andhub.sms.core.expenses.ReceiptRule
import org.andhub.sms.core.expenses.ReceiptTransaction

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import java.math.BigDecimal
import java.math.BigInteger
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal data class ExpenseRow(
    val id: String,
    val sender: String,
    val timestamp: Instant,
    val amount: ReceiptTransaction,
) {
    override fun toString() = "ExpenseRow"
}

internal data class ReviewReceipt(val id: String, val sender: String, val timestamp: Instant) {
    override fun toString() = "ReviewReceipt"
}

internal data class ExpensesSnapshot(
    val fromInclusive: Long,
    val untilExclusive: Long,
    val senders: List<String>,
    val transactions: List<ExpenseRow>,
    val review: List<ReviewReceipt>,
    val approvedFromInclusive: Long = fromInclusive,
    val approvedUntilExclusive: Long = untilExclusive,
    val approvedCount: Int = transactions.size + review.size,
) {
    override fun toString() = "ExpensesSnapshot"
}

internal class ExpensesView(
    private val activity: Activity,
    private val onConnect: () -> Unit,
    private val onRefresh: (Long?, Long?) -> Unit,
    private val onAddParser: (String) -> Unit,
) {
    private val ink = Color.rgb(22, 42, 48)
    private val muted = Color.rgb(77, 97, 106)
    private val teal = Color.rgb(0, 98, 86)
    private val pale = Color.rgb(229, 242, 239)
    private val paper = Color.rgb(244, 247, 247)
    private val date = DateTimeFormatter.ofPattern("d MMM uuuu", Locale.getDefault())
    private val time = DateTimeFormatter.ofPattern("d MMM uuuu · HH:mm 'UTC'", Locale.getDefault())
        .withZone(ZoneOffset.UTC)
    private val decimal = NumberFormat.getNumberInstance().apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    private val content = column()
    private var overlay: Dialog? = null
    private var scrub: (() -> Unit)? = null

    @Suppress("DEPRECATION")
    val root: View = ScrollView(activity).apply {
        setBackgroundColor(paper)
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        setOnApplyWindowInsetsListener { view, insets ->
            val side = maxOf(dp(16), (view.width - dp(640)) / 2)
            if (Build.VERSION.SDK_INT >= 35) {
                val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                view.windowInsetsController?.setSystemBarsAppearance(light, light)
            }
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(side + bars.left, bars.top, side + bars.right, bars.bottom)
            } else {
                view.setPadding(side + insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    side + insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        addOnLayoutChangeListener { v, l, _, r, _, oldL, _, oldR, _ ->
            if (r - l != oldR - oldL) v.requestApplyInsets()
        }
        addView(content, MATCH_PARENT, WRAP_CONTENT)
    }

    fun showLoading() {
        clear()
        content.item(ProgressBar(activity), 28)
        content.item(label("Reading approved messages…").apply { gravity = Gravity.CENTER })
    }

    fun showMessage(message: String) {
        clear()
        content.item(column(card = true).apply {
            item(label(message, 16, ink).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }, 0)
            item(action("Connect to AndHub", primary = true, click = onConnect), 20)
            item(action("Read approved messages") { onRefresh(null, null) })
        }, 18)
    }

    fun show(snapshot: ExpensesSnapshot) {
        clear {
            if (snapshot.fromInclusive == snapshot.approvedFromInclusive &&
                snapshot.untilExclusive == snapshot.approvedUntilExclusive
            ) onRefresh(null, null) else onRefresh(snapshot.fromInclusive, snapshot.untilExclusive)
        }
        Ledger(snapshot).render()
    }

    private fun clear(refresh: (() -> Unit)? = null) {
        closeParserDialog()
        content.removeAllViews()
        root.scrollTo(0, 0)
        content.setPadding(0, dp(18), 0, dp(28))
        val heading = label("Expenses", 30, ink, bold = true).apply {
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }
        content.item(column().apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(heading, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            if (refresh != null) addView(action("Refresh", click = refresh))
        }, 0)
    }

    private enum class Order(val title: String) {
        NEWEST("Newest first"), OLDEST("Oldest first"), LARGEST("Largest first"), SMALLEST("Smallest first"),
    }

    /** Only the attached screen retains a ledger. Every new read discards the previous one. */
    private inner class Ledger(private val data: ExpensesSnapshot) {
        private var sender: String? = null
        private var direction: ReceiptDirection? = null
        private var order = Order.NEWEST
        private var reviewing = data.transactions.isEmpty() && data.review.isNotEmpty()
        private var page = 0
        private val results = column()
        private val rows = column()
        private val narrowed = data.approvedFromInclusive != data.fromInclusive ||
            data.approvedUntilExclusive != data.untilExclusive

        fun render() {
            val count = if (data.approvedCount == 1) "1 approved SMS message"
                else "${data.approvedCount} approved SMS messages"
            val sources = if (data.senders.size == 1) "1 sender" else "${data.senders.size} senders"
            content.item(label("$count · $sources"), 2)
            content.item(column(card = true).apply {
                item(label(if (narrowed) "Selected dates · UTC" else "Approved dates · UTC", 14, muted, bold = true), 0)
                item(pair(
                    action("From\n${day(data.fromInclusive).format(date)}") { pickDate(true) },
                    action("Through\n${day(data.untilExclusive - 1).format(date)}") { pickDate(false) },
                ))
                if (narrowed) item(action("Show full approved range") { onRefresh(null, null) })
            }, 16)
            content.item(results, 12)
            content.item(action("Connect to AndHub", click = onConnect), 20)
            update()
        }

        private fun pickDate(start: Boolean) {
            val first = day(if (start) data.approvedFromInclusive else data.fromInclusive)
            val last = day((if (start) data.untilExclusive else data.approvedUntilExclusive) - 1)
            val chosen = day(if (start) data.fromInclusive else data.untilExclusive - 1)
            // The platform picker labels days in local time. Query boundaries always use UTC.
            val picker = DatePickerDialog(activity, { _, year, month, day ->
                val selection = LocalDate.of(year, month + 1, day)
                if (selection in first..last) {
                    val from = if (start) maxOf(selection.utcMillis(), data.approvedFromInclusive)
                        else data.fromInclusive
                    val until = if (start) data.untilExclusive
                        else minOf(selection.plusDays(1).utcMillis(), data.approvedUntilExclusive)
                    if (from < until) onRefresh(from, until)
                }
            }, chosen.year, chosen.monthValue - 1, chosen.dayOfMonth)
            picker.datePicker.minDate = first.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            picker.datePicker.maxDate = last.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            present(picker)
        }

        private fun update() {
            page = 0
            results.removeAllViews()
            val parsed = data.transactions.filter { sender == null || it.sender == sender }
            val review = data.review.filter { sender == null || it.sender == sender }
            results.item(action("Sender · ${sender ?: "All senders"}") {
                val options = listOf(null) + data.senders
                choose("Sender", options.map { it ?: "All senders" }, options.indexOf(sender)) {
                    sender = options[it]
                    update()
                }
            }, 0)
            results.item(pair(
                action("Transactions (${parsed.size})", !reviewing) {
                    reviewing = false
                    update()
                }.apply { isSelected = !reviewing },
                action("Needs review (${review.size})", reviewing) {
                    reviewing = true
                    update()
                }.apply { isSelected = reviewing },
            ))
            if (reviewing) {
                results.item(label("Messages without a matching parser are excluded from totals."))
                val pending = review.sortedByDescending { it.timestamp }
                display(pending, "No messages need review.") { record ->
                    column(card = true).apply {
                        item(label(record.sender, 16, ink, true), 0)
                        item(label(time.format(record.timestamp)), 2)
                        item(action("Add parser") { onAddParser(record.id) })
                    }
                }
            } else {
                transactions(parsed)
            }
        }

        private fun transactions(all: List<ExpenseRow>) {
            results.item(pair(
                action(direction?.title() ?: "All types") {
                    val options = listOf(null) + ReceiptDirection.entries
                    choose("Transaction type", options.map { it?.title() ?: "All types" }, options.indexOf(direction)) {
                        direction = options[it]
                        update()
                    }
                },
                action(order.title) {
                    choose("Sort by", Order.entries.map { it.title }, order.ordinal) {
                        order = Order.entries[it]
                        update()
                    }
                },
            ))
            val filtered = all.filter { direction == null || it.amount.direction == direction }
            val sorted = when (order) {
                Order.NEWEST -> filtered.sortedByDescending { it.timestamp }
                Order.OLDEST -> filtered.sortedBy { it.timestamp }
                Order.LARGEST -> filtered.sortedByDescending { it.amount.minorUnits }
                Order.SMALLEST -> filtered.sortedBy { it.amount.minorUnits }
            }
            if (sorted.isNotEmpty()) {
                results.item(column(card = true).apply {
                    item(label("Totals · ${sorted.size} " + if (sorted.size == 1) "transaction" else "transactions"), 0)
                    for ((currency, group) in sorted.groupBy { it.amount.currency }.toSortedMap()) {
                        var net = BigInteger.ZERO
                        for (type in ReceiptDirection.entries) {
                            if (direction != null && type != direction) continue
                            val total = group.filter { it.amount.direction == type }
                                .sumOf { BigInteger.valueOf(it.amount.minorUnits) }
                            net = if (type == ReceiptDirection.CREDIT) net + total else net - total
                            item(label("${type.title()} · ${money(currency, total)}", 18, type.tint(), true))
                        }
                        item(label("Net change · ${money(currency, net)}", 18, ink, true))
                    }
                }, 12)
            }
            display(sorted, "No transactions match these dates and filters.") { record ->
                column(card = true).apply {
                    val amount = record.amount
                    item(label(record.sender, 16, ink, true), 0)
                    item(label(time.format(record.timestamp)), 2)
                    item(label("${amount.direction.title()} · ${amount.display()}", 18, amount.direction.tint(), true))
                }
            }
        }

        private fun <T> display(items: List<T>, empty: String, render: (T) -> View) {
            if (rows.parent == null) results.item(rows)
            rows.removeAllViews()
            if (items.isEmpty()) rows.item(label(empty, 16, ink), 16)
            val offset = page * PAGE_SIZE
            val end = minOf(items.size, offset + PAGE_SIZE)
            if (items.size > PAGE_SIZE) rows.item(label("${offset + 1}–$end of ${items.size}"))
            for (index in offset until end) rows.item(render(items[index]))
            if (items.size > PAGE_SIZE) {
                fun move(delta: Int) {
                    page += delta
                    display(items, empty, render)
                    rows.requestLayout()
                    root.scrollTo(0, results.top + rows.top)
                }
                rows.item(pair(
                    action("Previous") { move(-1) }.apply { isEnabled = offset > 0 },
                    action("Next") { move(1) }.apply { isEnabled = end < items.size },
                ))
            }
        }
    }

    private fun choose(title: String, labels: List<String>, selected: Int, select: (Int) -> Unit) {
        present(AlertDialog.Builder(activity).setTitle(title)
            .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, index ->
                dialog.dismiss()
                select(index)
            }.setNegativeButton("Cancel", null).create())
    }

    private fun present(dialog: Dialog, cleanup: (() -> Unit)? = null) {
        closeParserDialog()
        overlay = dialog
        scrub = cleanup
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnDismissListener { if (overlay === dialog) closeParserDialog() }
        dialog.show()
    }

    fun closeParserDialog() {
        val current = overlay ?: return
        overlay = null
        current.setOnDismissListener(null)
        scrub?.invoke()
        scrub = null
        current.dismiss()
    }

    fun showParserDialog(
        sender: String,
        body: String,
        preview: (ReceiptRule) -> ReceiptTransaction?,
        save: (ReceiptRule) -> Unit,
    ) {
        val receipt = label(body, 16, ink)
        val before = marker("Before the amount")
        val after = marker("After the amount")
        val direction = RadioGroup(activity).apply {
            for (type in ReceiptDirection.entries) addView(RadioButton(activity).apply {
                id = View.generateViewId()
                text = type.title()
                setTextColor(ink)
                minimumHeight = dp(48)
                isSaveEnabled = false
            })
        }
        val result = label("Choose a type and preview the amount.", 16, ink, true).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val check = action("Preview amount", true) {}
        val form = column().apply {
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            setBackgroundColor(Color.WHITE)
            setPadding(dp(22), dp(12), dp(22), dp(16))
            item(label(sender, 16, teal, true))
            item(receipt)
            item(label("Enter the exact text before and after the ETB amount. Include spaces and punctuation. Leave out the reference."), 16)
            item(before)
            item(after)
            item(direction)
            item(check)
            item(result, 12)
        }
        val dialog = AlertDialog.Builder(activity, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("Add parser")
            .setView(ScrollView(activity).apply { addView(form) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save parser", null)
            .create()
        var accepted: ReceiptRule? = null
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                accepted = null
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                result.text = "Preview the amount to save this parser."
            }
        }
        present(dialog) {
            check.setOnClickListener(null)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(null)
            direction.setOnCheckedChangeListener(null)
            before.removeTextChangedListener(watcher)
            after.removeTextChangedListener(watcher)
            receipt.text = ""
            before.text.clear()
            after.text.clear()
            accepted = null
            form.removeAllViews()
        }
        val submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        submit.isEnabled = false
        before.addTextChangedListener(watcher)
        after.addTextChangedListener(watcher)
        direction.setOnCheckedChangeListener { _, _ -> watcher.afterTextChanged(null) }
        check.setOnClickListener {
            val type = ReceiptDirection.entries.firstOrNull {
                direction.getChildAt(it.ordinal).id == direction.checkedRadioButtonId
            }
            if (type == null) {
                result.text = "Choose Debit or Credit first."
                return@setOnClickListener
            }
            val rule = ReceiptRule(sender, before.text.toString(), after.text.toString(), "ETB", type)
            val amount = preview(rule)
            accepted = if (amount == null) null else rule
            result.text = if (amount == null) "No match. Check the words, currency and spaces around the amount."
                else "${amount.direction.title()} · ${amount.display()}"
            submit.isEnabled = accepted != null
        }
        submit.setOnClickListener {
            val rule = accepted ?: return@setOnClickListener
            closeParserDialog()
            save(rule)
        }
    }

    private fun marker(title: String) = EditText(activity).apply {
        hint = title
        setTextColor(ink)
        setHintTextColor(muted)
        minimumHeight = dp(52)
        isSaveEnabled = false
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        filters = arrayOf(InputFilter.LengthFilter(80))
    }

    private fun day(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
    private fun LocalDate.utcMillis() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun money(currency: String, minor: BigInteger) = "$currency ${decimal.format(BigDecimal(minor, 2))}"
    private fun ReceiptTransaction.display() = money(currency, BigInteger.valueOf(minorUnits))
    private fun ReceiptDirection.title() = if (this == ReceiptDirection.DEBIT) "Debit" else "Credit"
    private fun ReceiptDirection.tint() = if (this == ReceiptDirection.DEBIT) Color.rgb(146, 65, 26) else teal
    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).roundToInt()

    private fun surface(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(14).toFloat()
    }

    private fun column(card: Boolean = false) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        if (card) {
            background = surface(Color.WHITE)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
    }

    private fun LinearLayout.item(view: View, gap: Int = 8) {
        addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(gap) })
    }

    private fun pair(first: View, second: View) = column().apply {
        val config = resources.configuration
        if (config.screenWidthDp / config.fontScale < 320) {
            item(first, 0)
            item(second)
        } else {
            orientation = LinearLayout.HORIZONTAL
            addView(first, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            addView(second, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { marginStart = dp(8) })
        }
    }

    private fun label(value: String, size: Int = 14, color: Int = muted, bold: Boolean = false) =
        TextView(activity).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            isSaveEnabled = false
        }

    private fun action(title: String, primary: Boolean = false, click: () -> Unit) = Button(activity).apply {
        text = title
        isAllCaps = false
        setSingleLine(false)
        textSize = 15f
        minimumHeight = dp(48)
        minimumWidth = 0
        setPadding(dp(10), dp(10), dp(10), dp(10))
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(muted, if (primary) Color.WHITE else teal),
        ))
        background = RippleDrawable(ColorStateList.valueOf(0x24000000), surface(if (primary) teal else pale), null)
        stateListAnimator = null
        setOnClickListener { click() }
    }

    private companion object {
        const val PAGE_SIZE = 12
    }
}
