package org.ragbot.replica

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.ragbot.replica.assistant.ReviewVerification

/** Shows a bank result: a receipt page, or a dialog when no page is given. */
internal class BankActions(
    private val page: () -> String,
    private val showResult: (BankResult, String?) -> Unit,
) {
    fun finish(result: BankResult, receipt: String?) {
        if (result is BankResult.Done) ReviewVerification.succeeded(page())
        showResult(result, receipt)
    }

    /** For a page with its own result: records the outcome and says whether it succeeded. */
    fun accepted(result: BankResult): Boolean {
        if (result is BankResult.Failed) showResult(result, null)
        if (result is BankResult.Done) ReviewVerification.succeeded(page())
        return result is BankResult.Done
    }
}

internal val LocalBank = compositionLocalOf<BankActions> { error("No bank") }

/** The user's confirm. It asks for the OTP first when [otp] is true; only the user can tap it. */
@Composable
internal fun BankButton(
    label: String,
    tag: String,
    receipt: String?,
    otp: Boolean = false,
    action: () -> BankResult,
) {
    val bank = LocalBank.current
    var asking by remember { mutableStateOf(false) }
    Button(
        { if (otp) asking = true else bank.finish(action(), receipt) },
        Modifier.fillMaxWidth().testTag(tag),
    ) {
        Text(label)
    }
    if (asking)
        OtpStep(
            {
                asking = false
                bank.finish(action(), receipt)
            },
            { asking = false },
        )
}

/** The receipt of the last confirmed service. */
@Composable
internal fun BankReceipt(onBack: () -> Unit, onUnavailable: (String) -> Unit) {
    val receipt = MockBank.receipt
    Column(
        Modifier.testTag("bank-receipt"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (receipt == null) Text("رسیدی برای نمایش وجود ندارد.")
        else {
            val sourceCard = receipt.rows.firstOrNull { it.first == "کارت مبدا" }
            val destination = receipt.rows.firstOrNull { it.first == "کارت مقصد" || it.first == "مقصد" }
            val rows = buildList {
                add("مبدا" to (sourceCard?.let { cardNumberGroups(it.second) } ?: receipt.source))
                if (destination == null) add("مقصد" to receipt.destination)
                else {
                    val value =
                        if (destination.first == "کارت مقصد") cardNumberGroups(destination.second)
                        else destination.second
                    add("مقصد" to value)
                    if (receipt.destination != destination.second) add("به نام" to receipt.destination)
                }
                addAll(receipt.rows.filterNot { it == sourceCard || it == destination })
                add("زمان" to receipt.time)
                if (receipt.amount > 0) add("مبلغ" to "${persianNumber(receipt.amount)} ریال")
            }
            ShareableReceipt(
                "${receipt.title} - موفق", ReceiptStatus.SUCCESS, rows, receipt.trace,
                "bank-receipt-share", "ذخیره و اشتراک‌گذاری", onUnavailable,
            )
        }
        OutlinedButton(onBack, Modifier.fillMaxWidth().testTag("bank-receipt-done")) {
            Text("بازگشت به خانه")
        }
    }
}

/** A bad mock file: the app stops here and names the file instead of crashing. */
@Composable
internal fun MockDataErrorPage(error: MockDataError) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp).testTag("mock-data-error"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("دادهٔ نمایشی قابل خواندن نیست", style = MaterialTheme.typography.titleLarge)
        Text(error.file, Modifier.testTag("mock-data-error-file"))
        Text(error.message.orEmpty(), Modifier.testTag("mock-data-error-message"))
        Text("فایل را اصلاح کنید و برنامه را دوباره باز کنید.")
    }
}
