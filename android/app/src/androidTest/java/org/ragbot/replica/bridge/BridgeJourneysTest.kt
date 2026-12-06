package org.ragbot.replica.bridge

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ragbot.replica.MainActivity
import org.ragbot.replica.MockBank
import org.ragbot.replica.PREVIEW_OTP

/**
 * The demo walk's journeys through the executor, from the app's front page to the review. Each
 * ends on the review page with the money untouched: nothing here ever confirms.
 */
@RunWith(AndroidJUnit4::class)
class BridgeJourneysTest {
    private lateinit var app: ActivityScenario<MainActivity>
    private lateinit var rig: BridgeRig

    @Before
    fun open() {
        app = ActivityScenario.launch(MainActivity::class.java)
        rig = BridgeRig()
    }

    @After
    fun moneyIsUntouched() {
        assertEquals(12_500_000L, MockBank.balance("account-1"))
        assertNull(MockBank.receipt)
        app.close()
    }

    @Test
    fun cardToCardToReza() {
        rig.reach("S-174")
        rig.fill(
            "S-174",
            "card-transfer-source" to text("card-1"),
            "card-transfer-destination" to text("6037990836388880"),
            "card-transfer-amount" to rials(250_000),
        )
        val seen = rig.executor.observer.observe()
        val destination = seen.fields.first { it.ref == "card-transfer-destination" }
        assertEquals("****8880", destination.value)
        val review = rig.expect(rig.review(), "S-176")
        assertEquals(1L, review.observation.draft?.review_version)
    }

    @Test
    fun eachInterbankMethodUsesTheProfileAndStopsForUserVerification() {
        rig.reach("S-191")
        assertTrue(rig.review().outcome != "succeeded")
        val methods = listOf("PAYA", "SATNA", "POL")
        for (method in methods) {
            rig.fill(
                "S-191",
                // The command object may put the method before the base fields.
                "account-transfer-method" to text(method),
                "account-transfer-source" to text("account-1"),
                "account-transfer-destination" to text("IR320120470240363429009957"),
                "account-transfer-amount" to rials(250_000),
                "account-transfer-reason" to text("0"),
            )
            val fields = rig.executor.observer.observe().fields
            assertEquals(method, fields.single { it.ref == "account-transfer-method" }.value)
        }
        rig.expect(rig.review(), "S-173")
        assertTrue(rig.navigate("S-097").outcome != "succeeded")
        val actions = Actions(rig.controls)
        assertEquals("failed", actions.tap("account-transfer-submit")?.outcome)
        rig.userTaps("account-transfer-submit")
        assertTrue(actions.waitUntil { rig.controls.find("otp-code") != null })
        rig.fill("S-173", "otp-code" to text(PREVIEW_OTP))
        assertEquals("failed", actions.tap("otp-ok")?.outcome)
        assertNull(MockBank.receipt)
    }

    @Test
    fun mockCardInputsAndCorrectionWaitForTheUserToSubmit() {
        rig.reach("S-174")
        rig.fill(
            "S-174",
            "card-transfer-source" to text("card-1"),
            "card-transfer-destination" to text("6037990836388880"),
            "card-transfer-amount" to rials(250_000),
        )
        rig.expect(rig.review(), "S-176")
        rig.fill(
            "S-176",
            "card-transfer-cvv2" to text("012"),
            "card-transfer-expiry" to text("0807"),
            "card-transfer-password" to text(PREVIEW_OTP),
        )
        rig.fill("S-176", "card-transfer-cvv2" to text("019"))
        rig.expect(rig.review(), "S-176")
        assertNull(MockBank.receipt)
        assertTrue(rig.controls.matchesText("card-transfer-cvv2", "019"))
        assertTrue(rig.controls.matchesText("card-transfer-expiry", "0807"))
        rig.userTaps("card-transfer-submit")
        try {
            assertTrue(Actions(rig.controls).waitUntil { MockBank.receipt != null })
        } finally {
            MockBank.reset()
        }
    }

    @Test
    fun pinAndOtpCanBeFilledWithOnlyTheUserVerifying() {
        rig.reach("S-135")
        rig.userTaps("pin-ISSUE_FIRST")
        assertTrue(Actions(rig.controls).waitUntil { rig.controls.find("secret-new") != null })
        rig.fill("S-135", "secret-new" to text("0123"), "secret-retype" to text("0123"))
        rig.userTaps("pin-ok")
        assertTrue(Actions(rig.controls).waitUntil { rig.controls.find("pin-confirm") != null })
        rig.userTaps("pin-confirm")
        assertTrue(Actions(rig.controls).waitUntil { rig.controls.find("otp-code") != null })
        rig.fill("S-135", "otp-code" to text(PREVIEW_OTP))
        assertTrue(rig.controls.find("otp-ok") != null)
        assertNull(rig.controls.find("security-result"))
        rig.userTaps("otp-ok")
        assertTrue(Actions(rig.controls).waitUntil { rig.controls.find("security-result") != null })
    }

    @Test
    fun indexedGroupEntryUsesTheObservedRowAndRejectsAnOldRowRef() {
        rig.reach("S-187")
        rig.fill("S-187", "group-total" to rials(300_000))
        rig.reach("S-184")
        val waiting = Actions(rig.controls)
        rig.userTaps("group-add")
        val first = "group-row-0-1-amount"
        val second = "group-row-1-2-amount"
        assertTrue(waiting.waitUntil { rig.controls.find(second) != null })
        val before = rig.executor.observer.observe()
        assertTrue(before.fields.any { it.ref == first })
        assertTrue(before.fields.any { it.ref == second })
        val filled = rig.fill("S-184", second to rials(150_000), "group-row-1-2-reason" to text("0"))
        assertTrue(rig.controls.matchesText(first, ""))
        assertEquals(150_000, filled.observation.fields.single { it.ref == second }.value.toInt())
        rig.userTaps("group-row-1-delete")
        assertTrue(waiting.waitUntil { rig.controls.find(second) == null })
        rig.userTaps("group-add")
        val replacement = "group-row-1-3-amount"
        assertTrue(waiting.waitUntil { rig.controls.find(replacement) != null })
        val stale = rig.run("fill_form", form = "S-184", values = mapOf(second to rials(200_000)))
        assertTrue(stale.outcome != "succeeded")
        assertTrue(rig.controls.matchesText(replacement, ""))
        assertNull(MockBank.receipt)
    }

    @Test
    fun weeklyTransferPicksItsDayInTheDialogTheFrequencyOpens() {
        rig.reach("S-181")
        rig.fill(
            "S-181",
            "schedule-title" to text("اجاره آپارتمان"),
            "schedule-start" to text("1405/09/01"),
            "schedule-end" to text("1405/12/01"),
            "schedule-frequency" to text("WEEKLY"),
            "schedule-day" to text("6"),
        )
        assertTrue(rig.controls.find("schedule-frequency-WEEKLY")?.text.orEmpty().contains("شنبه"))
    }

    @Test
    fun aCorporateLoanFromAJointAccountOpensTheirTabs() {
        rig.reach("S-306", "loan" to "loan-corporate")
        rig.fill("S-306", "loan-installment" to text("0"))
        rig.reach("S-331", "loan-source" to "account-3")
    }

    @Test
    fun aBlockedFillClosesThePickerItOpened() {
        rig.reach("S-174")
        val result = rig.run("fill_form", form = "S-174", values = mapOf("card-transfer-source" to text("card-4")))
        assertEquals(result.toString(), "blocked", result.outcome)
        assertEquals(null, rig.executor.observer.observe().modal)
    }

    @Test
    fun billPayment() {
        rig.reach("S-209")
        rig.fill(
            "S-209",
            "bill-id" to text("2058601103691"),
            "bill-pay-id" to text("1250001"),
        )
        rig.expect(rig.review(), "S-207")
    }

    @Test
    fun mobileCharge() {
        rig.reach("S-211")
        rig.fill(
            "S-211",
            "topup-phone" to text("09358346703"),
            "topup-amount" to text("200000"),
        )
        rig.expect(rig.review(), "S-212")
    }

    /** The toll's fee and results sit behind the user's OTP, so its form is where it stops. */
    @Test
    fun trafficToll() {
        rig.reach("S-275", "toll-vehicle" to "new")
        rig.fill(
            "S-275",
            "toll-plate-0" to text("12"),
            "toll-letter" to text("ب"),
            "toll-plate-2" to text("345"),
            "toll-plate-3" to text("67"),
        )
        rig.expect(rig.review(), "S-275")
    }

    /** A plate not given: the move goes as far as the pollution plate list and waits there. */
    @Test
    fun aMissingPlateWaitsOnThePollutionPlateList() {
        val waiting = rig.navigate("S-257")
        assertEquals(listOf("missing_argument"), waiting.needs)
        assertEquals("S-256", waiting.observation.screen)
        assertNull("the pollution list shows cars only", rig.controls.find("vehicle-plate-2"))
        rig.reach("S-257", "toll-vehicle" to "plate-1")
    }

    /** A source not given: its picker is a dialog, so it is closed again and the next move works. */
    @Test
    fun aMissingSourceInADialogLeavesNoDialogOpen() {
        rig.reach("S-401", "insurance-policy" to "policy-1")
        rig.fill("S-401", "installment" to text("4"))
        val waiting = rig.navigate("S-404", "insurance-policy" to "policy-1")
        assertEquals(listOf("missing_argument"), waiting.needs)
        assertNull("no dialog is left open", waiting.observation.modal)
        rig.reach("S-404", "insurance-policy" to "policy-1", "insurance-source" to "account-1")
    }

    /** A saved plate, tapped in the plate list, fills the pollution inquiry as the app does. */
    @Test
    fun pollutionWithASavedPlate() {
        rig.reach("S-257", "toll-vehicle" to "plate-1")
        val seen = rig.executor.observer.observe()
        val plate = listOf("toll-plate-0", "toll-letter", "toll-plate-2", "toll-plate-3")
        assertEquals(listOf("12", "ب", "345", "67"), plate.map { ref -> seen.fields.first { it.ref == ref }.value })
    }

    /** The user gives the three consents. The executor stops at each, and at the review. */
    @Test
    fun loanRequest() {
        rig.reach("S-287")
        rig.fill("S-287", "svc-product" to text("personal"))
        rig.reach("S-308")
        rig.fill("S-308", "svc-amount" to rials(120_000_000), "svc-months" to text("12"))
        rig.reach("S-286")
        rig.fill("S-286", "svc-job" to text("کارمند"))
        rig.reach("S-335")
        rig.fill(
            "S-335",
            "svc-guarantor" to text("رضا"),
            "svc-guarantorCode" to text("5840573851"),
        )
        rig.reach("S-285")
        consent("svc-agree-yes", "S-334")
        consent("svc-note-issue", "S-378")
        consent("svc-sign-sign", "S-336")
        rig.expect(rig.review(), "S-336")
    }

    @Test
    fun aDisabledControlStopsTheRoute() {
        val result = rig.navigate("S-128")
        assertEquals(listOf("control_disabled:color-ok"), result.needs)
        assertEquals("S-123", result.observation.screen)
    }

    @Test
    fun anEmptyFormStopsAndNamesItsFields() {
        rig.reach("S-209")
        val result = rig.review()
        assertEquals("blocked", result.outcome)
        assertEquals(listOf("bill-id", "bill-pay-id"), result.needs)
        assertEquals("S-209", result.observation.screen)
    }

    @Test
    fun theUsersOwnEditMakesTheDraftStale() {
        rig.reach("S-209")
        rig.fill("S-209", "bill-id" to text("2058601103691"))
        val before = rig.executor.observer.draftVersion
        rig.controls.setText("bill-id", "7154889187604")
        rig.executor.observer.let { observer ->
            val changed =
                Actions(rig.controls).waitUntil { observer.observe().draft?.draft_version != before }
            assertTrue(changed)
        }
        val seen = rig.executor.observer.observe().observation_version
        val stale =
            rig.executor.execute(
                Command(
                    1,
                    1,
                    "task-1",
                    1,
                    "stale-draft",
                    BridgeConfig.DEVICE_ID,
                    BridgeConfig.DEVICE_ID,
                    "show_review",
                    seen,
                    before,
                    "2100-01-01T00:00:00Z",
                )
            )
        assertEquals("rejected_stale", stale.outcome)
        assertEquals("stale_draft", stale.error_code)
    }

    /** The executor refuses to pass [tag]'s page until the user has tapped it. */
    private fun consent(tag: String, next: String) {
        assertEquals("blocked", rig.navigate(next).outcome)
        rig.userTaps(tag)
        assertTrue(Actions(rig.controls).waitUntil { rig.controls.find(tag)?.selected == true })
        rig.reach(next)
    }
}
