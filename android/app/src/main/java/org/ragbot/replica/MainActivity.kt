package org.ragbot.replica

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import java.lang.ref.WeakReference
import org.ragbot.replica.assistant.AssistantOverlay
import org.ragbot.replica.assistant.AssistantPanelState
import org.ragbot.replica.assistant.ReviewVerification
import org.ragbot.replica.bridge.BridgeConfig
import org.ragbot.replica.bridge.BridgeState
import org.ragbot.replica.bridge.CommandPoller

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A launch reads the mock files and starts a fresh session; a rotation keeps both.
        val error =
            if (savedInstanceState == null || !MockData.loaded) MockData.load(this) else null
        if (savedInstanceState == null) MockBank.reset()
        BridgeState.activity = WeakReference(this)
        if (BridgeConfig.enabled(this)) CommandPoller.start()
        AssistantPanelState.available = BridgeConfig.enabled(this)
        // No incoming Intent data, extras, nested intents or deep links are interpreted.
        setContent {
            if (error != null)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    MockDataErrorPage(error)
                }
            else
                Box(Modifier.fillMaxSize()) {
                    // While the assistant's box is open, the app keeps above it, so a field the
                    // assistant asks about can scroll into view.
                    val dockOpen = AssistantPanelState.open && !AssistantPanelState.formDialog
                    val covered = if (dockOpen && AssistantPanelState.homeBarHeight == 0)
                        AssistantPanelState.covered else 0
                    Box(Modifier.fillMaxSize().padding(bottom = with(LocalDensity.current) { covered.toDp() })) {
                        ReplicaApp()
                    }
                    // The confirmation form hosts the same overlay while its window is open.
                    if (!AssistantPanelState.formDialog) CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        AssistantOverlay()
                    }
                }
        }
    }
}

@Composable
fun ReplicaApp() {
    var entered by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var balanceVisible by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var serviceOrder by rememberSaveable {
        mutableStateOf<List<String>>(HomeFixture.services.map { it.key })
    }
    var notice by rememberSaveable { mutableStateOf<String?>(null) }
    var serviceKey by rememberSaveable { mutableStateOf("") }
    var budgetCategory by rememberSaveable { mutableStateOf("") }
    var serviceValues by rememberSaveable { mutableStateOf(mapOf<String, String>()) }
    var bankFailure by rememberSaveable { mutableStateOf<String?>(null) }
    var bankDone by rememberSaveable { mutableStateOf<String?>(null) }
    val navigation = remember { HomeNavigation() }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val savedPages = rememberSaveableStateHolder()
    val homeScroll = rememberScrollState()
    var stack by rememberSaveable { mutableStateOf(listOf(HomeDestinations.HOME)) }
    var tab by rememberSaveable { mutableStateOf(HomeControl.HOME) }
    var cardKind by rememberSaveable { mutableStateOf(CardKind.DEBIT) }
    var cardIndices by rememberSaveable { mutableStateOf(List(CardKind.entries.size) { 0 }) }
    var shownBalances by rememberSaveable { mutableStateOf(listOf<String>()) }
    var cardRequest by rememberSaveable { mutableStateOf<CardRequest?>(null) }
    var walletRequest by rememberSaveable { mutableStateOf<WalletRequest?>(null) }
    var profileInfo by rememberSaveable { mutableStateOf(mapOf<String, String>()) }
    var savedAddresses by rememberSaveable { mutableStateOf(CardRequestFixture.addresses) }
    var profileToggles by rememberSaveable { mutableStateOf(listOf<String>()) }
    var readNotifications by rememberSaveable { mutableStateOf(listOf<String>()) }
    var deletedNotifications by rememberSaveable { mutableStateOf(listOf<String>()) }
    var selectedTicket by rememberSaveable { mutableStateOf(SupportFixture.firstTicket) }
    var supportDrafts by rememberSaveable { mutableStateOf(mapOf<String, String>()) }
    var cardTransferForm by rememberSaveable {
        mutableStateOf(CardTransferDestinations.WITHOUT_SOURCE)
    }
    var cardTransferDrafts by rememberSaveable {
        mutableStateOf(mapOf<String, CardTransferDraft>())
    }
    var accountTransferMode by rememberSaveable {
        mutableStateOf(AccountTransferDestinations.INTERNAL)
    }
    var accountTransferDrafts by rememberSaveable {
        mutableStateOf(mapOf<String, AccountTransferDraft>())
    }
    var groupDraft by rememberSaveable { mutableStateOf(GroupTransferDraft()) }
    var groupCancel by rememberSaveable { mutableStateOf(false) }
    var groupTrace by rememberSaveable { mutableStateOf("") }
    var groupDestination by rememberSaveable { mutableLongStateOf(0L) }
    var scheduleDraft by rememberSaveable { mutableStateOf(ScheduleDraft()) }
    var continuousSchedule by rememberSaveable { mutableStateOf<String?>(null) }
    var continuousRecords by rememberSaveable { mutableStateOf(RecurringTransferFixture.records) }
    var continuousSelected by rememberSaveable { mutableStateOf("") }
    var repetitiveRecords by rememberSaveable {
        mutableStateOf(RecurringTransferFixture.repetitive)
    }
    var billForm by rememberSaveable { mutableStateOf(BillPaymentDestinations.ACCOUNT) }
    var billDrafts by rememberSaveable { mutableStateOf(mapOf<String, BillDraft>()) }
    var insurancePolicy by rememberSaveable { mutableStateOf("") }
    var insuranceInstallment by rememberSaveable { mutableIntStateOf(-1) }
    var insuranceSource by rememberSaveable { mutableStateOf("") }
    var creditRepayment by rememberSaveable { mutableStateOf<CreditRepayment?>(null) }
    var topUpForm by rememberSaveable { mutableStateOf(TopUpDestinations.ACCOUNT) }
    var topUpDrafts by rememberSaveable { mutableStateOf(mapOf<String, TopUpDraft>()) }
    var charityDraft by rememberSaveable { mutableStateOf<CharityDraft?>(null) }
    var walletNumber by rememberSaveable { mutableStateOf(WalletFixture.wallets.first().number) }
    var walletRow by rememberSaveable { mutableStateOf("") }
    var conversionResultDraft by rememberSaveable { mutableStateOf(ConversionDraft()) }
    var conversionMode by rememberSaveable { mutableStateOf("") }
    var walletOperationDrafts by rememberSaveable {
        mutableStateOf(mapOf<WalletOperation, WalletOperationDraft>())
    }
    var walletPreview by rememberSaveable { mutableStateOf<WalletPreview?>(null) }
    var fundingDrafts by rememberSaveable { mutableStateOf(mapOf<FundingFlow, FundingDraft>()) }
    var walletFunding by rememberSaveable { mutableStateOf<FundingDraft?>(null) }
    var chequeAccountKey by rememberSaveable { mutableStateOf("account-1") }
    var chequeBook by rememberSaveable { mutableStateOf("") }
    var chequeIssue by rememberSaveable { mutableStateOf(ChequeIssueDraft()) }
    var chequeReport by rememberSaveable { mutableStateOf(ChequeReportFilter()) }
    var chequeTask by rememberSaveable { mutableStateOf("") }
    var digitalActive by rememberSaveable { mutableStateOf(false) }
    var vehicleMenuKey by rememberSaveable { mutableStateOf("") }
    var vehicleRecord by rememberSaveable { mutableStateOf("") }
    var vehicleDeleted by rememberSaveable { mutableStateOf(listOf<String>()) }
    var tollDraft by rememberSaveable { mutableStateOf(TollDraft()) }
    var digitalCheque by rememberSaveable { mutableStateOf("") }
    var digitalTransfer by rememberSaveable { mutableStateOf(DigitalTransferDraft()) }
    var loanId by rememberSaveable { mutableStateOf(LoanFixture.loans.first().id) }
    var loanSelected by rememberSaveable { mutableStateOf(listOf<Int>()) }
    var loanSource by rememberSaveable { mutableStateOf("") }
    var loanPaymentId by rememberSaveable { mutableStateOf("") }
    var loanGroup by rememberSaveable { mutableStateOf("standard") }
    var savedDestinations by rememberSaveable { mutableStateOf(SavedDestinationFixture.records) }
    var pinnedServices by rememberSaveable { mutableStateOf(ShortcutFixture.initialPinnedIds) }
    var pickerReview by rememberSaveable { mutableStateOf(false) }
    var pickerDraft by rememberSaveable { mutableStateOf("") }
    var pickerResult by rememberSaveable { mutableStateOf<String?>(null) }
    var accountKey by rememberSaveable { mutableStateOf("account-1") }
    var visibleAccounts by rememberSaveable {
        mutableStateOf<List<String>>(listOf("account-1", "account-2"))
    }
    var scenario by rememberSaveable { mutableStateOf("populated") }
    var demoMenu by rememberSaveable { mutableStateOf(false) }
    var pageValueMap by rememberSaveable { mutableStateOf(mapOf<String, Any?>()) }
    var transactionKey by rememberSaveable { mutableStateOf("preview-1") }
    var statementKey by rememberSaveable { mutableStateOf("statement-1") }
    val account = AccountFixture.accounts.firstOrNull { it.key == accountKey }
    val page = stack.last()
    val pageValues = remember {
        PageValues({ stack.last() }, { pageValueMap }, { pageValueMap = it })
    }
    fun move(from: String, id: String) {
        check(id in HomeDestinations.implemented)
        check(ReplicaGraph.declared(from, id)) { "Undeclared move: $from to $id" }
        // Only S-177 opens the account forms in continuous mode.
        if (
            id in
                setOf(
                    AccountTransferDestinations.INTERNAL,
                    AccountTransferDestinations.INTERBANK,
                ) && stack.last() != RecurringTransferDestinations.EXECUTION
        )
            continuousSchedule = null
        if (
            id in setOf(CardTransferDestinations.ANONYMOUS, CardTransferDestinations.WITHOUT_SOURCE)
        )
            cardTransferForm = id
        if (
            id in setOf(AccountTransferDestinations.INTERNAL, AccountTransferDestinations.INTERBANK)
        )
            accountTransferMode = id
        if (id in BillPaymentDestinations.forms) billForm = id
        if (id in TopUpDestinations.forms) topUpForm = id
        if (id == WalletOverviewDestinations.RECEIPT) walletFunding = null
        // From the chakad menu the transfer picks its own cheque and activation starts inactive.
        if (stack.last() == ChequeDestinations.CHAKAD) {
            if (id == DigitalChequeDestinations.TRANSFER) digitalTransfer = DigitalTransferDraft()
            if (id == DigitalChequeDestinations.ACTIVATION) digitalActive = false
        }
        ServiceCatalog.starting(id)?.let {
            serviceKey = it.key
            serviceValues = emptyMap()
        }
        focus.clearFocus()
        keyboard?.hide()
        stack = stack + id
    }
    fun open(id: String) = move(stack.last(), id)
    fun forgetPage(id: String) {
        savedPages.removeState(id)
        pageValueMap = pageValueMap.filterKeys { !it.startsWith("$id/") }
    }
    fun goBack() {
        val leavingPickerReview = pickerReview && stack.last() == SavedDestinationRoutes.PICKER
        // Backing out of login leaves the app's front page; it never skips into Home.
        val leavingLogin = stack.size == 2 && stack.last() == LoginDestinations.INTRO
        forgetPage(stack.last())
        stack = stack.dropLast(1)
        if (leavingLogin) entered = false
        if (leavingPickerReview) {
            focus.clearFocus()
            keyboard?.hide()
            pickerReview = false
            entered = false
        }
    }
    // Cancel leaves the whole request flow, as the recovered pages return to Home.
    fun leaveRequest() {
        val flow = CardRequestDestinations.implemented + WalletDestinations.implemented
        stack.filter { it in flow }.forEach(::forgetPage)
        stack = stack.filter { it !in flow }
        cardRequest = null
        walletRequest = null
    }
    // Leaving a top-up removes its pages and forgets its draft.
    fun leaveFunding(flow: FundingFlow) {
        stack.filter { it in flow.pages }.forEach(::forgetPage)
        stack = stack.filter { it !in flow.pages }
        fundingDrafts = fundingDrafts - flow
    }
    // Cancel leaves the operation and forgets its draft; Back keeps it for correction.
    fun leaveWalletOperation(operation: WalletOperation) {
        val flow = setOf(operation.form, operation.confirm)
        stack.filter { it in flow }.forEach(::forgetPage)
        stack = stack.filter { it !in flow }
        walletOperationDrafts = walletOperationDrafts - operation
        walletPreview = null
    }
    // Recovered processing pages finish when they hand over to the next step.
    fun openGroup(id: String) {
        val from = stack.last()
        if (from in GroupTransferDestinations.guarded) {
            forgetPage(from)
            stack = stack.dropLast(1)
        }
        move(from, id)
    }
    // Cancel returns to the first page, keeping its inputs, as the recovered flow does.
    fun leaveGroup() {
        stack.filter { it in GroupTransferDestinations.flow }.forEach(::forgetPage)
        stack = stack.filter { it !in GroupTransferDestinations.flow }
        groupDraft =
            GroupTransferDraft(
                groupDraft.sourceId,
                groupDraft.total,
                groupDraft.byFile,
                groupDraft.withdrawId,
                groupDraft.sourceDescription,
            )
        groupCancel = false
    }
    // A finished service leaves its flow: Back from the receipt goes Home and cannot resubmit.
    fun finishBank(result: BankResult, receipt: String?) {
        if (result is BankResult.Failed) {
            bankFailure = result.message
            return
        }
        if (receipt != null) check(ReplicaGraph.declared(stack.last(), receipt))
        focus.clearFocus()
        keyboard?.hide()
        stack.drop(1).forEach(::forgetPage)
        stack = listOfNotNull(HomeDestinations.HOME, receipt)
        cardTransferDrafts = emptyMap()
        accountTransferDrafts = emptyMap()
        billDrafts = emptyMap()
        topUpDrafts = emptyMap()
        charityDraft = null
        walletOperationDrafts = emptyMap()
        walletPreview = null
        creditRepayment = null
        groupDraft = GroupTransferDraft()
        tollDraft = TollDraft()
        if (receipt == null)
            bankDone =
                (result as BankResult.Done).receipt.let { done ->
                    (listOf("${done.title} · ${done.trace}") +
                            done.rows.map { "${it.first}: ${it.second}" })
                        .joinToString("\n")
                }
    }
    val bankActions = remember { BankActions({ stack.last() }, ::finishBank) }
    fun unavailable(title: String) {
        notice = "$title در این پیش‌نمایش آماده نیست. در همین صفحه می‌مانید."
    }
    // Continuous-mode forms keep drafts apart from normal transfers of the same type.
    val accountDraftKey =
        accountTransferMode + if (continuousSchedule != null) "-continuous" else ""
    // Recovered repeat targets: card review, account/IBAN review; mobile charge is not built.
    fun repeat(record: RepetitiveRecord) {
        continuousSchedule = null
        when (record.type) {
            "CARD_TO_CARD" -> {
                cardTransferForm = CardTransferDestinations.WITHOUT_SOURCE
                cardTransferDrafts =
                    cardTransferDrafts +
                        (cardTransferForm to
                            CardTransferDraft(
                                record.source,
                                record.destination,
                                record.amount.toString(),
                            ))
                open(CardTransferDestinations.CONFIRM)
            }
            // MC-RECOVERY: a charge repeat opens the account top-up confirmation.
            "CHARGE" -> {
                topUpForm = TopUpDestinations.ACCOUNT
                topUpDrafts =
                    topUpDrafts +
                        (topUpForm to
                            TopUpDraft(
                                record.source,
                                record.destination,
                                TopUpRules.detect(record.destination, ""),
                                record.amount.toString(),
                            ))
                open(TopUpDestinations.CONFIRM)
            }
            else -> {
                accountTransferMode =
                    if (record.type == "INTERNAL") AccountTransferDestinations.INTERNAL
                    else AccountTransferDestinations.INTERBANK
                accountTransferDrafts =
                    accountTransferDrafts +
                        (accountTransferMode to
                            AccountTransferDraft(
                                accountTransferMode,
                                record.source,
                                record.destination,
                                record.amount.toString(),
                                AccountTransferFixture.reasons.first(),
                                method = record.type.takeIf { it in AccountTransferFixture.methods },
                            ))
                open(AccountTransferDestinations.CONFIRM)
            }
        }
    }
    fun openDemo(entry: DemoEntry) {
        if (entry == DemoPaths.digitalActive) digitalActive = true
        if (entry.to == SupportDestinations.TICKET) selectedTicket = ""
        conversionMode = ""
        if (entry == DemoPaths.walletBuy)
            walletOperationDrafts =
                walletOperationDrafts +
                    (WalletOperation.BUY to
                        WalletOperationDraft(
                            WalletRules.active(WalletFixture.wallets).first().number,
                            "5041757551253168",
                        ))
        open(entry.to)
    }
    val activity = checkNotNull(LocalActivity.current)
    val homeVisible = entered && page == HomeDestinations.HOME
    SideEffect {
        BridgeState.screen = if (entered) page else HomeDestinations.FRONT
        ReviewVerification.pageChanged(BridgeState.screen)
        if (!homeVisible) AssistantPanelState.homeBarHeight = 0
        BridgeState.homeTab = tab.name
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.isAppearanceLightStatusBars = !homeVisible
        bars.isAppearanceLightNavigationBars = !homeVisible
    }
    val regular = replicaFont("replica_regular")
    val medium = replicaFont("replica_medium")
    CompositionLocalProvider(
        LocalLayoutDirection provides LayoutDirection.Rtl,
        LocalPageValues provides pageValues,
        LocalBank provides bankActions,
    ) {
        MaterialTheme(
            colorScheme =
                lightColorScheme(
                    primary = Color(0xFF308A48),
                    secondaryContainer = Color(0xFFE3F4E9),
                    onSecondaryContainer = Color(0xFF145D32),
                )
        ) {
            ProvideTextStyle(LocalTextStyle.current.copy(fontFamily = regular)) {
                BackHandler(entered || notice != null) {
                    when {
                        notice != null -> notice = null
                        groupCancel -> groupCancel = false
                        stack.last() in GroupTransferDestinations.guarded -> groupCancel = true
                        stack.size > 1 -> goBack()
                        tab != HomeControl.HOME -> tab = HomeControl.HOME
                        editing -> editing = false
                        expanded -> expanded = false
                        else -> entered = false
                    }
                }
                if (!entered) {
                    Column(
                        Modifier.fillMaxSize()
                            .safeDrawingPadding()
                            .verticalScroll(rememberScrollState())
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("نسخه نمایشی", fontSize = 24.sp)
                        Text("داده‌ها ساختگی و محلی هستند. ورود بانکی لازم نیست.")
                        Text(
                            if (BuildConfig.PRIVATE_RESOURCES) "دارایی‌های خصوصی محلی"
                            else "قلم، نمادها، بنر و عنوان عمومی؛ تطابق ظاهری تأیید نشده است."
                        )
                        Text("ساخت: ${BuildConfig.SOURCE_REVISION}", Modifier.testTag("source"))
                        PreviewScenarios(scenario) { scenario = it }
                        Text(
                            "ورود مستقل برای بازبینی؛ مسیر یا منوی ورودی در این نسخه تنظیم نشده",
                            fontSize = 11.sp,
                        )
                        Row {
                            DemoPaths.history.forEach {
                                TextButton(
                                    {
                                        entered = true
                                        openDemo(it)
                                    },
                                    Modifier.testTag("demo-${it.key}"),
                                ) {
                                    Text(it.title)
                                }
                            }
                        }
                        DemoPaths.review.chunked(2).forEach { row ->
                            Row {
                                row.forEach {
                                    TextButton(
                                        {
                                            entered = true
                                            openDemo(it)
                                        },
                                        Modifier.testTag("demo-${it.key}"),
                                    ) {
                                        Text(it.title, fontSize = 12.sp)
                                    }
                                }
                            }
                        }

                        Button(
                            {
                                entered = true
                                open(LoginDestinations.INTRO)
                            },
                            Modifier.testTag("login-start"),
                        ) {
                            Text("ورود با امیرحسین کاظمی")
                        }
                        Button(
                            onClick = { entered = navigation.navigate(HomeDestinations.HOME) },
                            Modifier.testTag("demo-entry"),
                        ) {
                            Text("ورود به خانه")
                        }
                        Text("بازبینی مستقل مقصدهای ذخیره‌شده — طراحی برای ماک", fontSize = 12.sp)
                        DemoPaths.saved.forEach {
                            TextButton(
                                {
                                    entered = true
                                    openDemo(it)
                                },
                                Modifier.testTag("demo-${it.key}"),
                            ) {
                                Text(it.title)
                            }
                        }
                        Text("فرم آزمایشی انتخاب تسهیلات؛ مسیر بانکی نیست.", fontSize = 12.sp)
                        OutlinedTextField(
                            pickerDraft,
                            { pickerDraft = it },
                            label = { Text("یادداشت") },
                            modifier = Modifier.testTag("picker-review-draft"),
                        )
                        Text(
                            "نتیجه محلی: ${pickerResult ?: "انتخاب نشده"}",
                            Modifier.testTag("picker-review-result"),
                        )
                        TextButton(
                            {
                                focus.clearFocus()
                                keyboard?.hide()
                                pickerReview = true
                                entered = true
                                openDemo(DemoPaths.picker)
                            },
                            Modifier.testTag("demo-${DemoPaths.picker.key}"),
                        ) {
                            Text(DemoPaths.picker.title)
                        }
                        Text(
                            "بازبینی مستقل انتقال‌ها و پرداخت‌ها — فقط پیش‌نمایش محلی",
                            fontSize = 12.sp,
                        )
                        (DemoPaths.journeys + DemoPaths.digitalActive + DemoPaths.walletBuy)
                            .forEach {
                                TextButton(
                                    {
                                        entered = true
                                        openDemo(it)
                                    },
                                    Modifier.testTag("demo-${it.key}"),
                                ) {
                                    Text(it.title, fontSize = 12.sp)
                                }
                            }
                    }
                } else {
                    savedPages.SaveableStateProvider(page) {
                        if (page == HomeDestinations.HOME) {
                            HomeFrame(
                                expanded,
                                balanceVisible,
                                serviceOrder,
                                medium,
                                { expanded = !expanded },
                                { editing = true },
                                { item ->
                                    // Recovered AUTHENTICATED_HOMEFIX_WALLET opens S-111.
                                    if (item.key == "wallet")
                                        open(WalletOverviewDestinations.MAIN)
                                    // CQ-RECOVERY: Home opens the cheque menu and the card board.
                                    else if (item.key == "cheque") open(ChequeDestinations.MENU)
                                    else if (item.key == "cartable")
                                        open(ChequeDestinations.CARDBOARD)
                                    // VH-RECOVERY: the car-inquiry key opens the vehicle menu.
                                    else if (item.key == "vehicle") open(VehicleDestinations.MENU)
                                    else if (item.key in tracedHomeTiles + designedHomeTiles)
                                        open((tracedHomeTiles + designedHomeTiles).getValue(item.key))
                                    else
                                        notice =
                                            "${item.title} در این پیش‌نمایش آماده نیست. در خانه می‌مانید."
                                },
                                { key ->
                                    transactionKey = key
                                    open(AccountDestinations.TRANSACTION)
                                },
                                { demoMenu = true },
                                account,
                                tab,
                                homeScroll,
                                if (scenario == "populated")
                                    NotificationFixture.unreadCount(
                                        readNotifications,
                                        deletedNotifications,
                                    )
                                else 0,
                                {
                                    if (tab == HomeControl.PROFILE)
                                        ProfileTab(
                                            { action -> open(checkNotNull(action.destination)) },
                                            ::unavailable,
                                        )
                                    else if (tab == HomeControl.CARD)
                                        CardTab(
                                            scenario,
                                            cardKind,
                                            cardIndices,
                                            shownBalances,
                                            { cardKind = it },
                                            { kind, index ->
                                                cardIndices =
                                                    cardIndices.toMutableList().also {
                                                        it[kind.ordinal] = index
                                                    }
                                            },
                                            { key ->
                                                shownBalances =
                                                    if (key in shownBalances) shownBalances - key
                                                    else shownBalances + key
                                            },
                                            { scenario = "populated" },
                                            { action ->
                                                val id = checkNotNull(action.destination)
                                                if (id in CardRequestDestinations.implemented)
                                                    cardRequest =
                                                        CardRequest(
                                                            CardOperation.valueOf(
                                                                action.key.uppercase()
                                                            ),
                                                            if (id == CardRequestDestinations.ISSUE)
                                                                accountKey
                                                            else
                                                                CardFixture.of(CardKind.DEBIT)[
                                                                        cardIndices[0]]
                                                                    .key,
                                                        )
                                                if (id == WalletDestinations.SEND_TYPE)
                                                    walletRequest =
                                                        WalletRequest(
                                                            CardFixture.of(CardKind.WALLET)
                                                                .first()
                                                                .key
                                                        )
                                                open(id)
                                            },
                                            ::unavailable,
                                        )
                                    else
                                        AccountTab(
                                            account,
                                            visibleAccounts.size,
                                            balanceVisible,
                                            scenario,
                                            { open(AccountDestinations.LIST) },
                                            { balanceVisible = !balanceVisible },
                                            { scenario = "populated" },
                                            ::unavailable,
                                            ::open,
                                        )
                                },
                            ) { control ->
                                when (control) {
                                    HomeControl.BALANCE -> balanceVisible = !balanceVisible
                                    HomeControl.HOME,
                                    HomeControl.ACCOUNT,
                                    HomeControl.CARD,
                                    HomeControl.PROFILE -> tab = control
                                    HomeControl.ACCOUNT_MANAGEMENT ->
                                        open(AccountDestinations.MANAGEMENT)
                                    // FN-RECOVERY: the dashboard opens the standalone account
                                    // top-up.
                                    HomeControl.INCREASE ->
                                        open(FundingFlow.ACCOUNT_STANDALONE.amount)
                                    HomeControl.NOTIFICATIONS -> open("S-075")
                                    HomeControl.SUPPORT -> open(SupportDestinations.FAQ)
                                    HomeControl.SEARCH -> open(ShortcutDestinations.SCREEN)
                                    HomeControl.SHORTCUTS ->
                                        open(RecurringTransferDestinations.REPETITIVE)
                                    HomeControl.LOGOUT -> open(LoginDestinations.LOGIN)
                                    else -> notice = navigation.unavailable(control)
                                }
                            }
                        } else if (page in FinanceDestinations.implemented) {
                            FinancePage(page, budgetCategory, { budgetCategory = it }, ::open, ::goBack)
                        } else if (page in LoginDestinations.implemented) {
                            LoginPage(
                                page,
                                ::open,
                                {
                                    stack.drop(1).forEach(::forgetPage)
                                    stack = listOf(HomeDestinations.HOME)
                                    tab = HomeControl.HOME
                                },
                                ::goBack,
                            )
                        } else if (page in ServiceCatalog.pages) {
                            ServicePage(
                                ServiceCatalog.flow(serviceKey),
                                page,
                                serviceValues,
                                { serviceValues = it },
                                ::open,
                                ::goBack,
                            )
                        } else if (page in ServiceCatalog.results) {
                            ServiceResultPage(
                                page,
                                ServiceCatalog.flows.find { it.result == page }?.detail,
                                ::open,
                                ::goBack,
                                ::unavailable,
                            )
                        } else if (page in ServiceCatalog.menus) {
                            val (title, entries) = ServiceCatalog.menus.getValue(page)
                            MenuPage(
                                page,
                                title,
                                entries,
                                { key, to ->
                                    serviceKey = key
                                    serviceValues = emptyMap()
                                    open(to)
                                },
                                ::goBack,
                            )
                        } else if (page in CardTransferDestinations.implemented) {
                            CardTransferPage(
                                page,
                                scenario,
                                cardTransferDrafts[cardTransferForm] ?: CardTransferDraft(),
                                {
                                    cardTransferDrafts =
                                        cardTransferDrafts + (cardTransferForm to it)
                                },
                                ::goBack,
                                { open(CardTransferDestinations.CONFIRM) },
                                { open(CardTransferDestinations.WITHOUT_SOURCE) },
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page in AccountTransferDestinations.implemented) {
                            AccountTransferPage(
                                page,
                                scenario,
                                accountTransferDrafts[accountDraftKey]
                                    ?: AccountTransferDraft(
                                        mode = accountTransferMode,
                                        sourceId = accountKey,
                                    ),
                                {
                                    accountTransferDrafts =
                                        accountTransferDrafts + (accountDraftKey to it)
                                },
                                ::goBack,
                                ::open,
                                { scenario = "populated" },
                                ::unavailable,
                                continuousSchedule,
                            )
                        } else if (page in RecurringTransferDestinations.implemented) {
                            RecurringTransferPage(
                                page,
                                scenario,
                                scheduleDraft,
                                continuousRecords,
                                repetitiveRecords,
                                continuousSelected,
                                { scheduleDraft = it },
                                { continuousRecords = it },
                                { repetitiveRecords = it },
                                ::goBack,
                                ::open,
                                {
                                    continuousSelected = it
                                    open(RecurringTransferDestinations.DETAIL)
                                },
                                {
                                    continuousSchedule =
                                        "${scheduleDraft.title} · " +
                                            RecurringTransferRules.frequencyTitle(
                                                scheduleDraft.frequency,
                                                scheduleDraft.day,
                                            ) +
                                            " · ${scheduleDraft.start} تا ${scheduleDraft.end}"
                                    open(scheduleDraft.transferType)
                                },
                                ::repeat,
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (
                            page in
                                BillPaymentDestinations.implemented +
                                    InsuranceDestinations.implemented +
                                    CreditRepaymentDestinations.implemented
                        ) {
                            PaymentPage(
                                page,
                                scenario,
                                billForm,
                                billDrafts[billForm]
                                    ?: BillDraft(
                                        when (billForm) {
                                            BillPaymentDestinations.ACCOUNT -> accountKey
                                            BillPaymentDestinations.CARD ->
                                                CardFixture.of(CardKind.DEBIT).first().key
                                            else -> ""
                                        }
                                    ),
                                { billDrafts = billDrafts + (billForm to it) },
                                PaymentFixture.policies.find { it.id == insurancePolicy },
                                insuranceInstallment,
                                insuranceSource,
                                { insuranceInstallment = it },
                                { insuranceSource = it },
                                creditRepayment,
                                ::goBack,
                                ::open,
                                {
                                    insurancePolicy = it
                                    insuranceInstallment = -1
                                    open(InsuranceDestinations.INSTALLMENTS)
                                },
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (
                            page in TopUpDestinations.implemented + CharityDestinations.implemented
                        ) {
                            TopUpCharityPage(
                                page,
                                scenario,
                                topUpForm,
                                topUpDrafts[topUpForm]
                                    ?: TopUpDraft(
                                        when (topUpForm) {
                                            TopUpDestinations.ACCOUNT -> accountKey
                                            TopUpDestinations.CARD ->
                                                CardFixture.of(CardKind.DEBIT).first().key
                                            else -> ""
                                        }
                                    ),
                                { topUpDrafts = topUpDrafts + (topUpForm to it) },
                                charityDraft ?: CharityDraft(sourceId = accountKey),
                                { charityDraft = it },
                                ::goBack,
                                ::open,
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page in TollDestinations.implemented) {
                            TollPage(
                                page,
                                scenario,
                                tollDraft,
                                { tollDraft = it },
                                ::open,
                                ::goBack,
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page in VehicleDestinations.implemented) {
                            VehiclePage(
                                page,
                                scenario,
                                vehicleMenuKey,
                                vehicleRecord,
                                vehicleDeleted.toSet(),
                                { vehicleMenuKey = it },
                                { vehicleRecord = it },
                                { vehicleDeleted = vehicleDeleted + it },
                                { record ->
                                    val service = checkNotNull(TollService.ofKey(vehicleMenuKey))
                                    // A saved plate fills the inquiry; a new plate starts empty.
                                    tollDraft =
                                        if (record == null) TollDraft(service)
                                        else
                                            TollDraft(
                                                service,
                                                record.plate + List(4 - record.plate.size) { "" },
                                                record.automobile,
                                                record.mine,
                                                if (record.mine) "" else record.ownerCode,
                                                if (record.mine) "" else record.ownerMobile,
                                            )
                                    open(service.inquiry)
                                },
                                { record ->
                                    val flow =
                                        ServiceCatalog.flow(
                                            ServiceCatalog.vehicleMenu.getValue(vehicleMenuKey)
                                        )
                                    open(flow.steps.first().page)
                                    if (record != null) serviceValues = mapOf("record" to record.id)
                                },
                                ::open,
                                ::goBack,
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page in DigitalChequeDestinations.implemented) {
                            DigitalChequePage(
                                page,
                                scenario,
                                digitalActive,
                                digitalCheque,
                                digitalTransfer,
                                { digitalCheque = it },
                                { digitalTransfer = it },
                                ::open,
                                ::goBack,
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page in ChequeDestinations.implemented) {
                            ChequePage(
                                page,
                                scenario,
                                chequeAccountKey,
                                chequeBook,
                                chequeIssue,
                                chequeReport,
                                chequeTask,
                                { chequeAccountKey = it },
                                { chequeBook = it },
                                { chequeIssue = it },
                                { chequeReport = it },
                                { chequeTask = it },
                                ::open,
                                ::goBack,
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page in FundingDestinations.implemented) {
                            val flow = FundingFlow.of(page)
                            val draft =
                                fundingDrafts[flow]
                                    ?: FundingDraft(
                                        if (flow.wallet)
                                            WalletRules.active(WalletFixture.wallets).first().number
                                        else accountKey
                                    )
                            FundingPage(
                                page,
                                scenario,
                                draft,
                                { fundingDrafts = fundingDrafts + (flow to it) },
                                {
                                    if (it == WalletOverviewDestinations.RECEIPT) {
                                        // The wallet result replaces the top-up pages.
                                        leaveFunding(flow)
                                        move(page, it)
                                        walletFunding = draft
                                    } else open(it)
                                },
                                ::goBack,
                                { leaveFunding(flow) },
                                { notice = it },
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page in WalletOperationDestinations.implemented) {
                            val operation = WalletOperation.of(page)
                            WalletOperationPage(
                                page,
                                scenario,
                                walletOperationDrafts[operation]
                                    ?: WalletOperationDraft(
                                        if (operation == WalletOperation.CHARGE) accountKey
                                        else
                                            WalletRules.active(WalletFixture.wallets).first().number
                                    ),
                                walletPreview,
                                {
                                    walletOperationDrafts =
                                        walletOperationDrafts + (operation to it)
                                },
                                {
                                    walletPreview = it
                                    open(operation.confirm)
                                },
                                ::goBack,
                                { leaveWalletOperation(operation) },
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page in ConversionDestinations.implemented) {
                            ConversionPage(
                                page,
                                scenario,
                                conversionResultDraft,
                                conversionMode,
                                { mode ->
                                    conversionMode = mode.name
                                    open(ConversionDestinations.modePages.getValue(mode))
                                },
                                {
                                    conversionResultDraft = it
                                    open(ConversionDestinations.RESULT)
                                },
                                ::goBack,
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page in LoanDestinations.implemented) {
                            LoanPage(
                                page,
                                scenario,
                                loanId,
                                loanSelected,
                                loanSource,
                                loanPaymentId,
                                loanGroup,
                                {
                                    loanId = it
                                    loanSelected = emptyList()
                                    loanSource = ""
                                    loanPaymentId = ""
                                    open(LoanDestinations.DETAIL)
                                },
                                { loanSelected = it },
                                { loanSource = it },
                                { loanPaymentId = it },
                                { loanGroup = it },
                                ::goBack,
                                ::open,
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page in WalletOverviewDestinations.implemented) {
                            WalletPage(
                                page,
                                scenario,
                                walletNumber,
                                walletRow,
                                { walletNumber = it },
                                {
                                    walletRow = it
                                    open(WalletOverviewDestinations.STATEMENT_DETAIL)
                                },
                                ::goBack,
                                ::open,
                                { scenario = "populated" },
                                ::unavailable,
                                walletFunding,
                            )
                        } else if (page in GroupTransferDestinations.implemented) {
                            GroupTransferPage(
                                page,
                                scenario,
                                groupDraft,
                                groupTrace,
                                groupDestination,
                                groupCancel,
                                { groupDraft = it },
                                if (page in GroupTransferDestinations.guarded) {
                                    { groupCancel = true }
                                } else ::goBack,
                                ::openGroup,
                                {
                                    groupTrace = it
                                    open(GroupTransferDestinations.DESTINATIONS)
                                },
                                {
                                    groupDestination = it
                                    open(GroupTransferDestinations.DESTINATION)
                                },
                                { groupCancel = it },
                                ::leaveGroup,
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page in SavedDestinationRoutes.implemented) {
                            SavedDestinationScreen(
                                page,
                                scenario,
                                savedDestinations,
                                { savedDestinations = it },
                                ::goBack,
                                { key ->
                                    pickerResult = key
                                    goBack()
                                },
                                { scenario = "populated" },
                                ::unavailable,
                                notice != null,
                            )
                        } else if (page == ShortcutDestinations.SCREEN) {
                            ShortcutPage(
                                scenario,
                                pinnedServices,
                                { pinnedServices = it },
                                ::goBack,
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page == "S-075") {
                            NotificationPage(
                                scenario,
                                readNotifications,
                                deletedNotifications,
                                { readNotifications = it },
                                { deletedNotifications = it },
                                ::goBack,
                                { scenario = "populated" },
                                ::unavailable,
                                notice != null,
                            )
                        } else if (page in SupportDestinations.implemented) {
                            SupportPage(
                                page,
                                scenario,
                                selectedTicket,
                                supportDrafts,
                                { key, value -> supportDrafts = supportDrafts + (key to value) },
                                { selectedTicket = it },
                                { id ->
                                    if (page == SupportDestinations.MENU) selectedTicket = ""
                                    open(id)
                                },
                                ::goBack,
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page in WalletDestinations.implemented) {
                            WalletPage(
                                page,
                                walletRequest,
                                savedAddresses,
                                scenario,
                                { walletRequest = it },
                                ::goBack,
                                ::open,
                                ::leaveRequest,
                                { scenario = "populated" },
                            )
                        } else if (page in ProfileDestinations.implemented) {
                            ProfilePage(
                                page,
                                scenario,
                                profileInfo,
                                savedAddresses,
                                profileToggles,
                                { profileInfo = it },
                                { savedAddresses = it },
                                { profileToggles = it },
                                ::goBack,
                                ::open,
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page in CardSecurityDestinations.implemented) {
                            CardSecurityPage(
                                page,
                                cardKind,
                                scenario,
                                ::goBack,
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page in CardRequestDestinations.implemented) {
                            CardRequestPage(
                                page,
                                checkNotNull(cardRequest),
                                savedAddresses,
                                scenario,
                                { cardRequest = it },
                                ::goBack,
                                ::open,
                                ::leaveRequest,
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        } else if (page in CardDestinations.implemented) {
                            CardPage(
                                page,
                                cardKind,
                                scenario,
                                ::goBack,
                                ::open,
                                { scenario = "populated" },
                                ::unavailable,
                                {
                                    creditRepayment = it
                                    open(CreditRepaymentDestinations.CONFIRM)
                                },
                            )
                        } else {
                            AccountPage(
                                page,
                                account,
                                accountKey,
                                visibleAccounts,
                                scenario,
                                transactionKey,
                                statementKey,
                                ::goBack,
                                ::open,
                                { key ->
                                    accountKey = key
                                    balanceVisible = false
                                    goBack()
                                },
                                { keys ->
                                    visibleAccounts = keys.toList()
                                    if (accountKey !in keys) {
                                        accountKey = keys.first()
                                        balanceVisible = false
                                    }
                                    goBack()
                                },
                                { key ->
                                    transactionKey = key
                                    open(AccountDestinations.TRANSACTION)
                                },
                                { key ->
                                    statementKey = key
                                    open(AccountDestinations.STATEMENT_DETAIL)
                                },
                                { scenario = "populated" },
                                ::unavailable,
                            )
                        }
                    }
                    if (demoMenu) {
                        AlertDialog(
                            onDismissRequest = { demoMenu = false },
                            title = { Text("مسیرهای نمایشی") },
                            text = {
                                Column(Modifier.verticalScroll(rememberScrollState())) {
                                    Text(
                                        "مسیر نمایشی است، نه مسیر برنامهٔ واقعی " +
                                            "(demo path, not a real-app route).",
                                        Modifier.testTag("demo-menu-note"),
                                        fontSize = 12.sp,
                                    )
                                    DemoPaths.onHome.forEach {
                                        TextButton(
                                            {
                                                demoMenu = false
                                                openDemo(it)
                                            },
                                            Modifier.testTag("demo-path-${it.key}"),
                                        ) {
                                            Text(it.title, fontSize = 12.sp)
                                        }
                                    }
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = { demoMenu = false }) { Text("بستن") }
                            },
                        )
                    }
                    if (editing) {
                        HomeMenuEditor(
                            serviceOrder,
                            {
                                serviceOrder = it.toList()
                                editing = false
                            },
                            { editing = false },
                            { title ->
                                notice = "$title در این پیش‌نمایش آماده نیست. در خانه می‌مانید."
                            },
                        )
                    }
                }
                bankFailure?.let { message ->
                    AlertDialog(
                        onDismissRequest = { bankFailure = null },
                        title = { Text("عملیات ناموفق") },
                        text = { Text(message, Modifier.testTag("bank-failure")) },
                        confirmButton = {
                            TextButton(
                                { bankFailure = null },
                                Modifier.testTag("bank-failure-close"),
                            ) {
                                Text("بستن")
                            }
                        },
                    )
                }
                bankDone?.let { message ->
                    AlertDialog(
                        onDismissRequest = { bankDone = null },
                        title = { Text("عملیات موفق") },
                        text = { Text(message, Modifier.testTag("bank-done")) },
                        confirmButton = {
                            TextButton({ bankDone = null }, Modifier.testTag("bank-done-close")) {
                                Text("بستن")
                            }
                        },
                    )
                }
                notice?.let { message ->
                    AlertDialog(
                        onDismissRequest = { notice = null },
                        title = { Text("پیش‌نمایش محدود") },
                        text = { Text(message, Modifier.testTag("unavailable")) },
                        confirmButton = {
                            TextButton(onClick = { notice = null }) {
                                Text(
                                    if (page == HomeDestinations.HOME && tab == HomeControl.HOME)
                                        "بازگشت به خانه"
                                    else "بستن"
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeFrame(
    expanded: Boolean,
    balanceVisible: Boolean,
    serviceOrder: List<String>,
    medium: FontFamily,
    toggleHeader: () -> Unit,
    onEdit: () -> Unit,
    onMenu: (HomeMenuItem) -> Unit,
    onTransaction: (String) -> Unit,
    onDemoMenu: () -> Unit,
    account: PreviewAccount?,
    tab: HomeControl,
    homeScroll: androidx.compose.foundation.ScrollState,
    notificationCount: Int,
    tabContent: @Composable () -> Unit,
    onControl: (HomeControl) -> Unit,
) {
    Box(
        Modifier.fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to Color(0xFF145D32),
                    .3f to Color(0xFF052D15),
                    1f to Color(0xFF011409),
                )
            )
    ) {
        if (BuildConfig.PRIVATE_RESOURCES) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().alpha(.6f)) {
                PrivatePattern("replica_pattern_start")
                Spacer(Modifier.weight(1f))
                PrivatePattern("replica_pattern_end")
            }
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding().testTag(HomeDestinations.HOME)) {
            Row(
                Modifier.fillMaxWidth().height(56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.padding(start = 8.dp)
                        .size(48.dp)
                        .clickable(role = Role.Button) { onControl(HomeControl.PROFILE) }
                        .semantics { contentDescription = HomeControl.PROFILE.title },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(36.dp).background(Color.White, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(32.dp).background(Color(0xFFFBFBFB), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            ReplicaIcon(
                                "replica_avatar_person",
                                "○",
                                Modifier.size(24.dp),
                                Color(0xFFA5A5A5),
                            )
                        }
                    }
                }
                ControlIcon(
                    HomeControl.NOTIFICATIONS,
                    "replica_notification",
                    onControl,
                    Color.White,
                    notificationCount,
                )
                Spacer(Modifier.weight(1f))
                ControlIcon(HomeControl.SHORTCUTS, "replica_bookmark", onControl, Color.White)
                ControlIcon(HomeControl.SEARCH, "replica_search", onControl, Color.White)
                ControlIcon(HomeControl.SUPPORT, "replica_message", onControl, Color.White)
                ControlIcon(HomeControl.LOGOUT, "replica_logout", onControl, Color.White)
                Spacer(Modifier.width(4.dp))
            }
            if (tab != HomeControl.HOME) {
                Column(Modifier.weight(1f).fillMaxWidth()) { tabContent() }
            } else {
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        Modifier.testTag("balance")
                            .clickable(role = Role.Button) { onControl(HomeControl.BALANCE) }
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ReplicaIcon("replica_eye", "◉", Modifier.size(24.dp), HomeGreen)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (balanceVisible)
                                "${account?.balance?.let(::persianNumber) ?: "نامشخص"} ریال · عدم نمایش"
                            else HomeControl.BALANCE.title,
                            color = HomeGreen,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = replicaFont("replica_bold"),
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier.testTag("home-increase").clickable(role = Role.Button) {
                                onControl(HomeControl.INCREASE)
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ReplicaIcon("replica_add", "⊕", Modifier.size(24.dp), HomeGreen)
                            Spacer(Modifier.width(2.dp))
                            Text("افزایش موجودی", color = HomeGreen, fontSize = 14.sp)
                        }
                        Text(
                            "شماره حساب ${account?.number ?: "انتخاب نشده"}",
                            Modifier.testTag("account-number"),
                            color = Color.White,
                            fontSize = 14.sp,
                        )
                    }
                    if (expanded) {
                        Column(
                            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 24.dp)
                        ) {
                            listOf(
                                    "صاحب حساب: ${account?.owner ?: "—"}",
                                    "نوع حساب: ${account?.type ?: "—"}",
                                    "شماره شبا: ${account?.iban ?: "—"}",
                                )
                                .forEach {
                                    Text(
                                        it,
                                        color = Color.White,
                                        modifier = Modifier.padding(vertical = 6.dp),
                                    )
                                }
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(
                                    onClick = { onControl(HomeControl.ACCOUNT_MANAGEMENT) },
                                    modifier = Modifier.testTag("home-account-management"),
                                ) {
                                    Text(HomeControl.ACCOUNT_MANAGEMENT.title, color = Color.White)
                                }
                                Spacer(Modifier.weight(1f))
                                ControlIcon(
                                    HomeControl.SHARE,
                                    "replica_share",
                                    onControl,
                                    Color.White,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier.size(48.dp, 6.dp)
                            .testTag("expand-account")
                            .semantics {
                                contentDescription = "جزئیات حساب"
                                stateDescription = if (expanded) "باز" else "بسته"
                            }
                            .clickable(role = Role.Button, onClick = toggleHeader),
                        contentAlignment = Alignment.Center,
                    ) {
                        // Tapping this chevron is a deliberate preview affordance; see the report.
                        ReplicaIcon(
                            "replica_down_arrow",
                            "⌄",
                            Modifier.size(12.dp, 6.dp).rotate(if (expanded) 180f else 0f),
                            Color.White,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }
                Column(
                    Modifier.weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                        .background(Color(0xFFFBFBFB))
                        .verticalScroll(homeScroll)
                        .testTag("home-scroll")
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp)
                ) {
                    HomeContent(
                        serviceOrder.map { key -> HomeFixture.services.first { it.key == key } },
                        onMenu,
                        onEdit,
                        onTransaction,
                        onDemoMenu,
                    )
                }
            }
            // The voice dock is between the viewport and this bar, where the banking controls stay.
            if (AssistantPanelState.open && !AssistantPanelState.formDialog) {
                val dockHeight = with(LocalDensity.current) { AssistantPanelState.dockHeight.toDp() }
                Spacer(Modifier.height(dockHeight))
            }
            Surface(
                modifier =
                    Modifier.onSizeChanged { AssistantPanelState.homeBarHeight = it.height }.background(
                            Color.Black.copy(alpha = .04f),
                            RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                        )
                        .padding(top = 1.6.dp),
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                color = Color.White,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BottomTab(
                        HomeControl.HOME,
                        if (tab == HomeControl.HOME) "replica_home_selected"
                        else "replica_home_unselected",
                        tab == HomeControl.HOME,
                        medium,
                        onControl,
                    )
                    BottomTab(
                        HomeControl.ACCOUNT,
                        if (tab == HomeControl.ACCOUNT) "replica_account_selected"
                        else "replica_accounts",
                        tab == HomeControl.ACCOUNT,
                        medium,
                        onControl,
                    )
                    Box(
                        Modifier.size(56.dp)
                            .background(Color.White, CircleShape)
                            .clickable(role = Role.Button) { onControl(HomeControl.QR) }
                            .semantics { contentDescription = HomeControl.QR.title }
                            .testTag("control-QR"),
                        contentAlignment = Alignment.Center,
                    ) {
                        ReplicaIcon("replica_barcode", "▦", Modifier.size(50.dp), Color(0xFF308A48))
                    }
                    BottomTab(
                        HomeControl.CARD,
                        if (tab == HomeControl.CARD) "replica_card_selected" else "replica_cards",
                        tab == HomeControl.CARD,
                        medium,
                        onControl,
                    )
                    BottomTab(
                        HomeControl.PROFILE,
                        "replica_profile",
                        tab == HomeControl.PROFILE,
                        medium,
                        onControl,
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomTab(
    control: HomeControl,
    icon: String,
    selected: Boolean,
    medium: FontFamily,
    onControl: (HomeControl) -> Unit,
) {
    val color = if (selected) Color(0xFF308A48) else Color(0xFFA5A5A5)
    Column(
        Modifier.width(56.dp)
            .heightIn(min = 56.dp)
            .selectable(selected, role = Role.Tab) { onControl(control) }
            .testTag("control-${control.name}")
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ReplicaIcon(
            icon,
            when (control) {
                HomeControl.HOME -> "⌂"
                HomeControl.ACCOUNT -> "▤"
                HomeControl.CARD -> "▭"
                else -> "○"
            },
            Modifier.size(24.dp),
            color,
        )
        Text(
            control.title,
            color = color,
            fontSize = 12.sp,
            fontFamily = if (selected) medium else LocalTextStyle.current.fontFamily,
        )
    }
}

@Composable
private fun ControlIcon(
    control: HomeControl,
    icon: String,
    onControl: (HomeControl) -> Unit,
    tint: Color,
    unreadCount: Int = 0,
) {
    val iconSize =
        when (control) {
            HomeControl.SHORTCUTS -> 28.dp
            HomeControl.SEARCH,
            HomeControl.NOTIFICATIONS,
            HomeControl.LOGOUT -> 32.dp
            HomeControl.SUPPORT -> 28.dp
            HomeControl.SHARE -> 20.dp
            else -> 24.dp
        }
    IconButton(
        onClick = { onControl(control) },
        modifier =
            Modifier.size(48.dp).testTag("header-${control.name}").semantics {
                contentDescription = control.title
                if (control == HomeControl.NOTIFICATIONS)
                    stateDescription = "$unreadCount اعلان خوانده‌نشده"
            },
    ) {
        Box {
            ReplicaIcon(
                icon,
                when (control) {
                    HomeControl.SEARCH -> "⌕"
                    HomeControl.SHORTCUTS -> "☆"
                    HomeControl.LOGOUT -> "↪"
                    else -> "○"
                },
                Modifier.size(iconSize),
                tint,
            )
            if (control == HomeControl.NOTIFICATIONS && unreadCount > 0) {
                Box(
                    Modifier.align(Alignment.TopEnd)
                        .testTag("notification-marker")
                        .size(8.dp)
                        .background(Color(0xFFFF8A17), CircleShape)
                )
            }
        }
    }
}

@Composable
internal fun ReplicaIcon(key: String, fallback: String, modifier: Modifier, tint: Color) {
    val context = LocalContext.current
    val id =
        if (BuildConfig.PRIVATE_RESOURCES)
            context.resources.getIdentifier(key, "drawable", context.packageName)
        else 0
    if (BuildConfig.PRIVATE_RESOURCES) check(id != 0) { "Missing private icon: $key" }
    if (id != 0)
        Icon(
            painterResource(id),
            contentDescription = null,
            modifier = modifier,
            tint =
                if (
                    key == "replica_barcode" ||
                        key == "replica_home_selected" ||
                        key == "replica_account_selected" ||
                        key == "replica_card_selected"
                )
                    Color.Unspecified
                else tint,
        )
    else
        Box(modifier, contentAlignment = Alignment.Center) {
            Text(fallback, color = tint, fontSize = 22.sp)
        }
}

@Composable
private fun PrivatePattern(key: String) {
    val context = LocalContext.current
    val id = context.resources.getIdentifier(key, "drawable", context.packageName)
    check(id != 0) { "Missing private pattern: $key" }
    Image(
        painterResource(id),
        contentDescription = null,
        modifier = Modifier.size(if (key == "replica_pattern_start") 215.dp else 105.dp, 254.dp),
    )
}

@Composable
internal fun replicaFont(key: String): FontFamily {
    val context = LocalContext.current
    if (!BuildConfig.PRIVATE_RESOURCES) return FontFamily.SansSerif
    val id = context.resources.getIdentifier(key, "font", context.packageName)
    check(id != 0) { "Missing private font: $key" }
    return remember(id) { FontFamily(Font(id)) }
}

@Composable
internal fun replicaRecentHeading(): String {
    if (!BuildConfig.PRIVATE_RESOURCES) return "آخرین تراکنش‌ها"
    val context = LocalContext.current
    val id =
        context.resources.getIdentifier("replica_recent_heading", "string", context.packageName)
    check(id != 0) { "Missing private recent-history title" }
    return context.getString(id)
}
