package org.ragbot.replica

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp

/** IT-ACCOUNT: recovered fields and callbacks, with explicit local-only review boundaries. */
@Composable
internal fun AccountTransferPage(
    page: String,
    scenario: String,
    draft: AccountTransferDraft,
    onChange: (AccountTransferDraft) -> Unit,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onRetry: () -> Unit,
    onUnavailable: (String) -> Unit,
    schedule: String? = null,
) {
    val title =
        when (page) {
            AccountTransferDestinations.MENU -> "انتقال وجه"
            AccountTransferDestinations.INTERNAL -> "انتقال داخلی"
            AccountTransferDestinations.INTERBANK -> "انتقال بین بانکی"
            AccountTransferDestinations.CONFIRM -> "تأیید انتقال وجه"
            AccountTransferDestinations.INTERNAL_RECEIPT -> "رسید انتقال داخلی"
            else -> "رسید انتقال شبا"
        }
    PageFrame(page, title, onBack) {
        if (scenario != "populated") {
            PreviewDataState(scenario, onRetry)
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(AccountTransferFixture.NOTICE, style = MaterialTheme.typography.bodySmall)
                // RT-RECOVERY: S-177 opens these forms in continuous mode with its schedule.
                if (schedule != null && page != AccountTransferDestinations.MENU)
                    Text(
                        "انتقال وجه خودکار — $schedule",
                        Modifier.testTag("account-transfer-schedule"),
                    )
                when (page) {
                    AccountTransferDestinations.MENU -> {
                        Text("فهرست نمونهٔ خدمات؛ ترتیب و دسترسی محلی است.")
                        Button(
                            { onOpen(AccountTransferDestinations.INTERNAL) },
                            Modifier.fillMaxWidth().testTag("transfer-internal"),
                        ) {
                            Text("انتقال وجه داخلی")
                        }
                        Button(
                            { onOpen(AccountTransferDestinations.INTERBANK) },
                            Modifier.fillMaxWidth().testTag("transfer-interbank"),
                        ) {
                            Text("انتقال وجه بین بانکی")
                        }
                        Button(
                            { onOpen(GroupTransferDestinations.FIRST) },
                            Modifier.fillMaxWidth().testTag("transfer-group"),
                        ) {
                            Text("انتقال وجه گروهی")
                        }
                        Button(
                            { onOpen(RecurringTransferDestinations.MENU) },
                            Modifier.fillMaxWidth().testTag("transfer-continuous"),
                        ) {
                            Text("انتقال وجه خودکار")
                        }
                    }
                    AccountTransferDestinations.INTERNAL,
                    AccountTransferDestinations.INTERBANK ->
                        AccountTransferForm(page, draft, schedule, onChange, onBack, onOpen)
                    AccountTransferDestinations.CONFIRM ->
                        AccountTransferReview(draft, schedule, onChange, onBack, onUnavailable)
                    else -> BankReceipt(onBack, onUnavailable)
                }
            }
        }
    }
}

@Composable
private fun AccountTransferForm(
    page: String,
    draft: AccountTransferDraft,
    schedule: String?,
    onChange: (AccountTransferDraft) -> Unit,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    var sourcePicker by rememberSaveable { mutableStateOf(false) }
    var reasonPicker by rememberSaveable { mutableStateOf(false) }
    var extra by rememberSaveable { mutableStateOf(false) }
    var contacts by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val internal = page == AccountTransferDestinations.INTERNAL
    val source = AccountFixture.accounts.find { it.key == draft.sourceId }
    if (contacts)
        DestinationPicker(
            if (internal) "ACCOUNT" else "IBAN",
            "account-transfer-contact",
            { contacts = false },
        ) {
            onChange(draft.copy(destination = it))
        }
    Text("حساب مبدأ")
    OutlinedButton(
        {
            focus.clearFocus()
            sourcePicker = true
        },
        Modifier.fillMaxWidth().testTag("account-transfer-source"),
    ) {
        Text(source?.let { "${it.type} · ${it.number}" } ?: "انتخاب حساب مبدأ")
    }
    TransferInput(
        "account-transfer-destination",
        if (internal) "شماره حساب مقصد" else "شماره شبا مقصد (IR)",
        draft.destination,
        { onChange(draft.copy(destination = it)) },
        numeric = internal,
    )
    TextButton(
        {
            focus.clearFocus()
            contacts = true
        },
        Modifier.testTag("account-transfer-favorites"),
    ) {
        Text("مقصدهای ذخیره‌شده")
    }
    TransferInput(
        "account-transfer-amount",
        "مبلغ (ریال)",
        draft.amount,
        { onChange(draft.copy(amount = it)) },
        numeric = true,
    )
    Text("بابت")
    OutlinedButton(
        {
            focus.clearFocus()
            reasonPicker = true
        },
        Modifier.fillMaxWidth().testTag("account-transfer-reason"),
    ) {
        Text(draft.reason.ifEmpty { "لطفاً انتخاب کنید" })
    }
    TextButton(
        {
            focus.clearFocus()
            extra = !extra
        },
        Modifier.testTag("account-transfer-extra"),
    ) {
        Text("افزودن شناسه و توضیحات تراکنش")
    }
    if (extra) {
        TransferInput(
            "account-transfer-payment-id",
            "شناسه واریز (اختیاری)",
            draft.paymentId,
            {
                if (latinDigits(it).all { ch -> ch in '0'..'9' } && it.length <= 30)
                    onChange(draft.copy(paymentId = it))
            },
            numeric = true,
        )
        TransferInput(
            "account-transfer-withdraw-id",
            "شناسه برداشت (اختیاری)",
            draft.withdrawId,
            {
                if (latinDigits(it).all { ch -> ch in '0'..'9' } && it.length <= 17)
                    onChange(draft.copy(withdrawId = it))
            },
            numeric = true,
        )
        TransferInput(
            "account-transfer-source-description",
            "شرح مبدأ (اختیاری)",
            draft.sourceDescription,
            { if (it.length <= 50) onChange(draft.copy(sourceDescription = it)) },
        )
        TransferInput(
            "account-transfer-destination-description",
            "شرح مقصد (اختیاری)",
            draft.destinationDescription,
            { if (it.length <= 50) onChange(draft.copy(destinationDescription = it)) },
        )
    }
    val needsMethod = !internal && schedule == null
    val current = draft.copy(mode = page)
    val validation = AccountTransferFixture.validate(current)
    if (needsMethod && validation == null) {
        Text(AccountTransferFixture.METHOD_LABEL)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AccountTransferFixture.methods.forEach { (key, label) ->
                FilterChip(
                    selected = draft.method == key,
                    onClick = {
                        focus.clearFocus()
                        onChange(draft.copy(method = key))
                        error = null
                    },
                    label = { Text(label) },
                    modifier = Modifier.testTag("${AccountTransferFixture.METHOD_REF}-$key"),
                )
            }
        }
    }
    error?.let {
        Text(
            it,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag("account-transfer-error"),
        )
    }
    Text(
        "نام گیرنده، مجاز بودن انتقال و سقف‌ها نیازمند سرویس‌اند؛ در این نمونه بررسی نمی‌شوند.",
        style = MaterialTheme.typography.bodySmall,
    )
    Button(
        {
            focus.clearFocus()
            error = validation ?: if (needsMethod && draft.method !in AccountTransferFixture.methods)
                "روش انتقال را انتخاب کنید." else null
            if (error == null) {
                onChange(current)
                onOpen(AccountTransferDestinations.CONFIRM)
            }
        },
        Modifier.fillMaxWidth().testTag("account-transfer-continue"),
    ) {
        Text("ادامه — بررسی محلی")
    }
    OutlinedButton(onBack, Modifier.fillMaxWidth()) { Text("انصراف") }
    if (sourcePicker) {
        AlertDialog(
            onDismissRequest = { sourcePicker = false },
            title = { Text("انتخاب حساب مبدأ") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AccountFixture.accounts.forEach { account ->
                        TextButton(
                            {
                                onChange(draft.copy(sourceId = account.key))
                                sourcePicker = false
                            },
                            Modifier.testTag("account-transfer-source-${account.key}"),
                        ) {
                            Text("${account.type}\n${account.number}")
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton({ sourcePicker = false }) { Text("انصراف") } },
        )
    }
    if (reasonPicker) {
        AlertDialog(
            onDismissRequest = { reasonPicker = false },
            title = { Text("علت انتقال") },
            text = {
                Column {
                    AccountTransferFixture.reasons.forEachIndexed { index, reason ->
                        TextButton(
                            {
                                onChange(draft.copy(reason = reason))
                                reasonPicker = false
                            },
                            Modifier.testTag("account-transfer-reason-$index"),
                        ) {
                            Text(reason)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton({ reasonPicker = false }) { Text("انصراف") } },
        )
    }
    BackHandler(sourcePicker || reasonPicker) {
        sourcePicker = false
        reasonPicker = false
    }
}

@Composable
private fun AccountTransferReview(
    draft: AccountTransferDraft,
    schedule: String?,
    onChange: (AccountTransferDraft) -> Unit,
    onBack: () -> Unit,
    onUnavailable: (String) -> Unit,
) {
    val source = AccountFixture.accounts.find { it.key == draft.sourceId }
    Text(
        if (draft.mode == AccountTransferDestinations.INTERNAL) "انتقال داخلی — بررسی محلی"
        else "انتقال شبا — بررسی محلی"
    )
    TransferValue("مبدأ", source?.number ?: "نامشخص")
    TransferValue("مقصد", draft.destination)
    TransferValue(
        "مبلغ (ریال)",
        TransferRules.amountRial(draft.amount)?.let(::persianNumber) ?: "—",
    )
    TransferValue("بابت", draft.reason)
    AccountTransferFixture.methods[draft.method]?.let {
        TransferValue(AccountTransferFixture.METHOD_LABEL, it)
    }
    if (draft.paymentId.isNotEmpty()) TransferValue("شناسه واریز", draft.paymentId)
    if (draft.withdrawId.isNotEmpty()) TransferValue("شناسه برداشت", draft.withdrawId)
    if (draft.sourceDescription.isNotEmpty()) TransferValue("شرح مبدأ", draft.sourceDescription)
    if (draft.destinationDescription.isNotEmpty())
        TransferValue("شرح مقصد", draft.destinationDescription)
    TransferInput(
        "account-transfer-note",
        "یادداشت محلی",
        draft.note,
        { onChange(draft.copy(note = it)) },
    )
    TextButton(
        { onUnavailable("انتخاب پیوست و فایل در پیش‌نمایش در دسترس نیست.") },
        Modifier.testTag("account-transfer-attachment"),
    ) {
        Text("افزودن یادداشت و پیوست")
    }
    Row {
        Checkbox(
            draft.addFavorite,
            { onChange(draft.copy(addFavorite = it)) },
            Modifier.testTag("account-transfer-add-favorite").semantics {
                contentDescription = "افزودن به مقصدها فقط در پیش‌نمایش"
            },
        )
        Text("افزودن به مقصدها — فقط انتخاب محلی")
    }
    BankButton(
        "تأیید",
        "account-transfer-submit",
        when {
            schedule != null -> null
            draft.mode == AccountTransferDestinations.INTERNAL ->
                AccountTransferDestinations.INTERNAL_RECEIPT
            else -> AccountTransferDestinations.IBAN_RECEIPT
        },
        otp = true,
    ) {
        if (schedule != null)
            MockBank.request("standing-order", "ثبت انتقال وجه خودکار", draft.destination)
        else MockBank.accountTransfer(draft)
    }
    OutlinedButton(onBack, Modifier.fillMaxWidth()) { Text("انصراف") }
}


@Composable
internal fun TransferValue(label: String, value: String) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(value, style = TextStyle(textDirection = TextDirection.Content))
        }
    }
}

@Composable
internal fun TransferInput(
    tag: String,
    label: String,
    value: String,
    onChange: (String) -> Unit,
    numeric: Boolean = false,
) {
    OutlinedTextField(
        value,
        onChange,
        Modifier.fillMaxWidth().testTag(tag),
        label = { Text(label) },
        singleLine = true,
        textStyle =
            TextStyle(
                textDirection =
                    if (numeric || tag == "account-transfer-destination") TextDirection.Ltr
                    else TextDirection.Content
            ),
        keyboardOptions =
            KeyboardOptions(
                keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text,
                imeAction = ImeAction.Next,
            ),
    )
}
