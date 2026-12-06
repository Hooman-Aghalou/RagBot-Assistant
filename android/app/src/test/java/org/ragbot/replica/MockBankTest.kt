package org.ragbot.replica

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class MockBankTest {
    private val reza = "6037990836388880"
    private val source = "6104336383233566"

    @Before
    fun freshSession() {
        MockBank.clock = { "۱۴۰۵/۰۸/۱۴ - ۱۰:۰۰" }
        MockBank.reset()
    }

    private fun transfer(amount: String, destination: String = reza, password: String = "12345") =
        MockBank.cardTransfer(
            CardTransferDraft(source, destination, amount),
            "123",
            "0812",
            password,
        )

    private fun message(result: BankResult) = (result as BankResult.Failed).message

    private val messages
        get() = MockData.current.messages

    @Test
    fun aTransferToRezaMovesExactMoneyAndAppearsInHistory() {
        val done = transfer("250000") as BankResult.Done
        assertEquals(12_250_000L, MockBank.balance("account-1"))
        assertEquals("رضا محمدی", done.receipt.destination)
        assertEquals(done.receipt.trace, MockBank.transactions.first().key)
        assertEquals(250_000L, MockBank.transactions.first().amount)
        MockBank.reset()
        assertEquals(12_500_000L, MockBank.balance("account-1"))
    }

    @Test
    fun interbankReceiptsKeepEachSelectedMethod() {
        for ((key, label) in listOf("PAYA" to "پایا", "SATNA" to "ساتنا", "POL" to "پل")) {
            val result = MockBank.accountTransfer(
                AccountTransferDraft(
                    mode = AccountTransferDestinations.INTERBANK,
                    destination = "IR320120470240363429009957",
                    amount = "250000",
                    reason = "پرداخت اجاره",
                    method = key,
                ),
            ) as BankResult.Done
            assertEquals(label, result.receipt.rows.toMap()["روش انتقال"])
            assertEquals(250_000L, result.receipt.amount)
        }
    }

    @Test
    fun aFailedTransferChangesNothing() {
        val before = MockBank.transactions.size
        assertEquals(messages["insufficient-balance"], message(transfer("12500001")))
        assertEquals(messages["wrong-otp"], message(transfer("1000", password = "00000")))
        assertEquals(messages["invalid-card"], message(transfer("1000", "6104336383233567")))
        assertEquals(messages["recipient-not-found"], message(transfer("1000", "4000000000000002")))
        assertEquals(12_500_000L, MockBank.balance("account-1"))
        assertEquals(before, MockBank.transactions.size)
    }

    @Test
    fun cardChecksumAndIbanRecipientsAreChecked() {
        assertTrue(MockBank.validCard(reza))
        assertFalse(MockBank.validCard("6037990836388881"))
        assertFalse(MockBank.validCard("123"))
        assertTrue(MockBank.knownIban("IR290170455491846632336115"))
        assertFalse(MockBank.knownIban("IR300170455491846632336115"))
    }

    @Test
    fun aBillPaysOnceAndAnUnknownBillFails() {
        val id = "2058601103691"
        assertTrue(MockBank.bill("account-1", id, "1250001") is BankResult.Done)
        assertEquals(messages["bill-paid"], message(MockBank.bill("account-1", id, "1250001")))
        assertEquals(messages["bill-not-found"], message(MockBank.bill("account-1", id, "1")))
        assertEquals(11_250_000L, MockBank.balance("account-1"))
    }

    @Test
    fun walletsMoveMoneyBothWays() {
        val wallet = "0176453202938"
        assertTrue(MockBank.walletCharge("account-1", wallet, 1_000L) is BankResult.Done)
        assertEquals(3_251_000L, MockBank.walletBalance(wallet))
        assertEquals(12_499_000L, MockBank.balance("account-1"))
        val result =
            MockBank.walletPay("wallet-decharge", "برداشت", wallet, 3_251_001L, "حساب")
        assertEquals(messages["insufficient-balance"], message(result))
    }

    @Test
    fun aCardShowsItsAccountsLiveBalance() {
        transfer("1000")
        val card = CardFixture.cards.first()
        assertEquals(12_499_000L, card.accountBalance)
        assertEquals(12_499_000L, card.cardBalance)
    }
}
