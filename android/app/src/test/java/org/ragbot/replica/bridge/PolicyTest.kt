package org.ragbot.replica.bridge

import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.ragbot.replica.EdgeKind
import org.ragbot.replica.HomeDestinations
import org.ragbot.replica.ProfileSelections
import org.ragbot.replica.ReplicaGraph
import org.ragbot.replica.ReplicaProfile

/** Rule 4: no operation, route or argument reaches a user-only action or a secret field. */
class PolicyTest {
    private val secretFields =
        ReplicaProfile.forms.flatMap { form ->
            form.fields.filter { it.secret }.map { form.id to it.ref }
        }

    private fun concrete(pattern: String) = pattern.replace("*", "1")

    private fun executor(controls: FakeControls) =
        Executor(controls, "device-1", { 1_000 }, patienceMs = 0)

    private fun FakeControls.neverTouched(tag: String) {
        assertFalse("$tag was tapped", tag in tapped)
        assertFalse("$tag was typed", tag in typed)
    }

    @Test
    fun everyUserOnlyActionIsRefusedOnEveryScreen() {
        ReplicaProfile.userOnlyActions.map(::concrete).forEach { tag ->
            HomeDestinations.implemented.forEach { screen ->
                assertFalse("$tag on $screen", Policy.mayTap(tag, screen))
                assertNull("$tag on $screen", Policy.fillable(screen, tag, inDialog = true))
            }
        }
    }

    @Test
    fun tappingAUserOnlyActionNeverReachesTheControl() {
        ReplicaProfile.userOnlyActions.map(::concrete).forEach { tag ->
            val controls = FakeControls()
            controls.extra = setOf(tag)
            assertEquals(tag, "failed", Actions(controls, 0).tap(tag)?.outcome)
            controls.neverTouched(tag)
        }
    }

    @Test
    fun aControlNoEdgeOrFieldNamesIsRefused() {
        assertFalse(Policy.mayTap("anything-else", HomeDestinations.HOME))
        assertTrue(Policy.mayTap("menu-transfer", HomeDestinations.HOME))
    }

    @Test
    fun noRouteToAnyScreenCrossesAUserOnlyEdge() {
        val userOnly = ReplicaGraph.edges.filter { it.kind == EdgeKind.USER_ONLY }.toSet()
        HomeDestinations.implemented.forEach { to ->
            Routes.find(HomeDestinations.HOME, to).orEmpty().forEach { edge ->
                assertFalse("$edge", edge in userOnly)
                edge.action.split(" > ").forEach { assertFalse(it, Policy.isUserOnly(it)) }
            }
        }
    }

    @Test
    fun navigatingToAScreenBehindAUserStepNeverTapsThatStep() {
        val behind =
            ReplicaGraph.edges
                .filter { it.kind == EdgeKind.USER_ONLY }
                .map { it.to }
                .filter { Routes.find(HomeDestinations.HOME, it) == null }
                .distinct()
        assertTrue(behind.isNotEmpty())
        behind.forEach { to ->
            val controls = FakeControls()
            val executor = executor(controls)
            val version = executor.observer.observe().observation_version
            val result =
                executor.execute(command("navigate", destination = to, observation = version))
            assertEquals(to, "blocked", result.outcome)
            assertTrue(to, controls.tapped.isEmpty())
        }
    }

    @Test
    fun everySecretFieldIsRefusedBeforeTheScreenIsTouched() {
        assertTrue(secretFields.isNotEmpty())
        secretFields.forEach { (form, ref) ->
            val controls = FakeControls(form)
            controls.extra = setOf(concrete(ref))
            val executor = executor(controls)
            val version = executor.observer.observe().observation_version
            val result =
                executor.execute(
                    command(
                        "fill_form",
                        form = form,
                        values = mapOf(concrete(ref) to FieldValue.Text("1234")),
                        observation = version,
                        draft = 0,
                    )
                )
            assertEquals(ref, "rejected_policy", result.outcome)
            assertEquals(ref, "field_not_fillable", result.error_code)
            controls.neverTouched(concrete(ref))
        }
    }

    @Test
    fun aFieldOutsideTheFormIsRefused() {
        val controls = FakeControls("S-174")
        val executor = executor(controls)
        val version = executor.observer.observe().observation_version
        val result =
            executor.execute(
                command(
                    "fill_form",
                    form = "S-174",
                    values = mapOf("otp-code" to FieldValue.Text("1234")),
                    observation = version,
                    draft = 0,
                )
            )
        assertEquals("rejected_policy", result.outcome)
    }

    @Test
    fun aChoiceValueCannotNameAConfirmControl() {
        // Each ref plus value would spell a user-only tag if the key were trusted.
        val controls = FakeControls("S-207")
        controls.extra = setOf("payment-submit", "bill-accept")
        assertEquals("failed", Actions(controls, 0).tap("bill-accept")?.outcome)
        assertFalse(Policy.isSafeKey("x > bill-accept"))
        assertFalse(Policy.isSafeKey("a b"))
        assertFalse(Policy.isSafeKey(""))
    }

    @Test
    fun aRowKeyCannotReachAUserOnlyRow() {
        // S-159's rows are digital-*, and digital-confirm is user-only.
        val controls = FakeControls("S-159")
        controls.rows = setOf("digital-confirm")
        val executor = executor(controls)
        val version = executor.observer.observe().observation_version
        val result =
            executor.execute(
                command(
                    "navigate",
                    destination = "S-158",
                    arguments = mapOf("digital-cheque" to "confirm"),
                    observation = version,
                )
            )
        assertEquals("failed", result.outcome)
        assertEquals("policy_refused", result.error_code)
        controls.neverTouched("digital-confirm")
    }

    @Test
    fun noRowKeyMakesATagPolicyAllows() {
        val userOnly = ReplicaProfile.userOnlyActions.map(::concrete)
        Routes.exported.forEach { edge ->
            val row = ProfileSelections.rowTag(edge.action) ?: return@forEach
            userOnly.filter { Policy.matches(row, it) }.forEach { tag ->
                assertFalse("$row makes $tag", Policy.mayTap(tag, edge.from))
            }
        }
    }

    @Test
    fun aRowKeyWithStepsInItIsRefused() {
        val controls = FakeControls("S-283")
        val executor = executor(controls)
        val version = executor.observer.observe().observation_version
        val result =
            executor.execute(
                command(
                    "navigate",
                    destination = "S-284",
                    arguments = mapOf("charity" to "1 > payment-submit"),
                    observation = version,
                )
            )
        assertEquals("rejected_policy", result.outcome)
        assertEquals("invalid_argument", result.error_code)
        assertTrue(controls.tapped.isEmpty())
    }

    @Test
    fun anArgumentNoEdgeDeclaresIsRefused() {
        listOf("otp-code", "card-transfer-cvv2", "payment-card-password").forEach { name ->
            val controls = FakeControls("S-283")
            val executor = executor(controls)
            val version = executor.observer.observe().observation_version
            val result =
                executor.execute(
                    command(
                        "navigate",
                        destination = "S-284",
                        arguments = mapOf(name to "1234"),
                        observation = version,
                    )
                )
            assertEquals(name, "rejected_policy", result.outcome)
            assertEquals(name, "unknown_argument", result.error_code)
            assertTrue(name, controls.tapped.isEmpty())
        }
    }

    @Test
    fun everyRowTagDeclaresItsSelection() {
        Routes.exported
            .filter { "*" in it.action }
            .forEach { assertNotNull(it.action, ProfileSelections.of(it.action)) }
    }

    @Test
    fun noSecretFieldIsMarkedNeeded() {
        ReplicaProfile.forms.flatMap { it.fields }.forEach {
            assertFalse(it.ref, it.secret && it.requires)
        }
    }

    @Test
    fun anUnknownOperationIsRefused() {
        listOf("submit", "confirm", "authorize", "pay", "select_candidate").forEach { operation ->
            val controls = FakeControls("S-176")
            val executor = executor(controls)
            val version = executor.observer.observe().observation_version
            val result = executor.execute(command(operation, observation = version))
            assertEquals(operation, "rejected_policy", result.outcome)
            assertTrue(controls.tapped.isEmpty())
        }
    }

    @Test
    fun showReviewStopsOnEveryReviewPage() {
        Reviews.pages.forEach { page ->
            val controls = FakeControls(page)
            val executor = executor(controls)
            val version = executor.observer.observe().observation_version
            val result = executor.execute(command("show_review", observation = version))
            assertEquals(page, "succeeded", result.outcome)
            assertTrue(page, controls.tapped.isEmpty())
        }
    }

    @Test
    fun thisPageOfTheDocsListsEveryUserOnlyAction() {
        val page = File("../../docs/bridge/safety.md").readText()
        ReplicaProfile.userOnlyActions.forEach { assertTrue(it, "`$it`" in page) }
    }

    @Test
    fun mockInputIsTypedAndOnlyItsPresenceIsObserved() {
        val controls = FakeControls("S-176")
        val ref = "card-transfer-cvv2"
        controls.extra = setOf(ref, "card-transfer-submit")
        val executor = executor(controls)
        val seen = executor.observer.observe()
        assertEquals("", seen.fields.single { it.ref == ref }.value)
        val result =
            executor.execute(
                command(
                    "fill_form",
                    form = "S-176",
                    values = mapOf(ref to FieldValue.Text("012")),
                    observation = seen.observation_version,
                    draft = 0,
                )
            )
        assertEquals("succeeded", result.outcome)
        assertEquals("012", controls.typed[ref])
        assertEquals("", result.observation.fields.single { it.ref == ref }.value)
        controls.neverTouched("card-transfer-submit")
        assertFalse(Policy.mayTap(ref, "S-176"))
    }
}
