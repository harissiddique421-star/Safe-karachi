package pk.safekarachi.domain.usecase

import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import pk.safekarachi.domain.FakeAuth
import pk.safekarachi.domain.FakeClock
import pk.safekarachi.domain.FakePendingStore
import pk.safekarachi.domain.FakeSos
import pk.safekarachi.domain.T0
import pk.safekarachi.domain.fix
import pk.safekarachi.domain.model.DeliverySummary
import pk.safekarachi.domain.model.EmergencyService
import pk.safekarachi.domain.model.EscalationMode
import pk.safekarachi.domain.model.InviteCodes
import pk.safekarachi.domain.model.JourneyDraft
import pk.safekarachi.domain.model.LocationFreshness
import pk.safekarachi.domain.model.LocationFreshnessPolicy
import pk.safekarachi.domain.model.PendingSosOperation
import pk.safekarachi.domain.model.ServiceCategory
import pk.safekarachi.domain.model.SosDeliveryStatus
import pk.safekarachi.domain.model.SosIncident
import pk.safekarachi.domain.model.SosIncidentStatus
import pk.safekarachi.domain.model.SosIncidentType
import pk.safekarachi.domain.model.SosRecipient
import pk.safekarachi.domain.model.SosResponseStatus
import pk.safekarachi.domain.model.VerificationStatus
import pk.safekarachi.domain.repository.JourneyRepository
import pk.safekarachi.domain.usecase.journey.StartJourneyUseCase
import pk.safekarachi.domain.usecase.sos.AcknowledgeSosUseCase
import pk.safekarachi.domain.usecase.sos.CancelSosUseCase
import pk.safekarachi.domain.usecase.sos.ResolveSosUseCase
import pk.safekarachi.domain.usecase.sos.SosCountdown
import pk.safekarachi.domain.util.Outcome
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SosSupportTest {
    private fun recipient(d: SosDeliveryStatus, r: SosResponseStatus = SosResponseStatus.PENDING) =
        SosRecipient("u-${d}-${r}", "Name", d, r, null, null, null, null)

    private fun incident(owner: String = "owner", status: SosIncidentStatus = SosIncidentStatus.ACTIVE) =
        SosIncident("inc-1", owner, "Owner", SosIncidentType.PERSONAL_SAFETY, status, T0, T0, null, true, fix())

    @Test fun `sent is not counted as device confirmed`() {
        val s = DeliverySummary.from(listOf(recipient(SosDeliveryStatus.SENT), recipient(SosDeliveryStatus.SENT)))
        assertEquals(2, s.sentNotConfirmed)
        assertEquals(0, s.deviceConfirmed)
    }

    @Test fun `delivered receipt or any response counts as device confirmed`() {
        val s = DeliverySummary.from(listOf(
            recipient(SosDeliveryStatus.DELIVERED),
            recipient(SosDeliveryStatus.SENT, SosResponseStatus.ACKNOWLEDGED),
            recipient(SosDeliveryStatus.FAILED),
        ))
        assertEquals(2, s.deviceConfirmed)
        assertEquals(1, s.failed)
        assertEquals(1, s.responding)
        assertTrue(s.anyoneResponding)
        assertFalse(s.allFailed)
    }

    @Test fun `empty recipients are flagged`() {
        assertTrue(DeliverySummary.from(emptyList()).noRecipients)
    }

    @Test fun `freshness thresholds`() {
        assertEquals(LocationFreshness.FRESH, LocationFreshnessPolicy.evaluate(fix(T0), T0 + Duration.ofSeconds(90)))
        assertEquals(LocationFreshness.AGING, LocationFreshnessPolicy.evaluate(fix(T0), T0 + Duration.ofMinutes(5)))
        assertEquals(LocationFreshness.STALE, LocationFreshnessPolicy.evaluate(fix(T0), T0 + Duration.ofMinutes(11)))
    }

    @Test fun `location toString never prints full coordinates`() {
        val text = fix().copy(latitude = 24.861234, longitude = 67.001234).toString()
        assertFalse(text.contains("24.861234"))
        assertFalse(text.contains("67.001234"))
    }

    @Test fun `countdown emits remaining seconds then zero`() = runTest {
        SosCountdown.ticks(3).test {
            assertEquals(3, awaitItem()); assertEquals(2, awaitItem()); assertEquals(1, awaitItem()); assertEquals(0, awaitItem())
            awaitComplete()
        }
    }

    @Test fun `countdown is clamped to the allowed range`() = runTest {
        SosCountdown.ticks(-4).test { assertEquals(0, awaitItem()); awaitComplete() }
    }

    @Test fun `cancel before acceptance clears without calling backend`() = runTest {
        val store = FakePendingStore().apply { op = PendingSosOperation("r1", SosIncidentType.MEDICAL, T0, 1, "offline", null) }
        val sos = FakeSos()
        assertIs<Outcome.Success<Unit>>(CancelSosUseCase(store, sos)())
        assertNull(store.op)
        assertTrue(sos.closed.isEmpty())
    }

    @Test fun `cancel after acceptance closes incident as cancelled`() = runTest {
        val store = FakePendingStore().apply { op = PendingSosOperation("r1", SosIncidentType.MEDICAL, T0, 1, null, "inc-1") }
        val sos = FakeSos()
        CancelSosUseCase(store, sos)()
        assertEquals(listOf("inc-1" to true), sos.closed)
    }

    @Test fun `resolve clears the pending operation`() = runTest {
        val store = FakePendingStore().apply { op = PendingSosOperation("r1", SosIncidentType.MEDICAL, T0, 1, null, "inc-1") }
        val sos = FakeSos()
        ResolveSosUseCase(sos, store)("inc-1")
        assertEquals(listOf("inc-1" to false), sos.closed)
        assertNull(store.op)
    }

    @Test fun `owner cannot acknowledge own alert`() = runTest {
        val sos = FakeSos()
        val result = AcknowledgeSosUseCase(FakeAuth("owner"), sos)(incident(owner = "owner"), true)
        assertIs<Outcome.Failure>(result)
        assertTrue(sos.responses.isEmpty())
    }

    @Test fun `cannot acknowledge a closed incident`() = runTest {
        val sos = FakeSos()
        val result = AcknowledgeSosUseCase(FakeAuth("contact"), sos)(incident(status = SosIncidentStatus.RESOLVED), true)
        assertIs<Outcome.Failure>(result)
    }

    @Test fun `contact can acknowledge`() = runTest {
        val sos = FakeSos()
        AcknowledgeSosUseCase(FakeAuth("contact"), sos)(incident(), false)
        assertEquals(listOf("inc-1" to false), sos.responses)
    }

    @Test fun `invite codes are normalised and validated`() {
        assertEquals("ABCD2345EFGH", InviteCodes.normalize("abcd-2345 efgh"))
        assertTrue(InviteCodes.isWellFormed("ABCD2345EFGH"))
        assertFalse(InviteCodes.isWellFormed("ABCD0O1IEFGH"))
    }

    @Test fun `unverified or undated services are never shown as verified`() {
        val base = EmergencyService("1", "X", "15", ServiceCategory.POLICE, VerificationStatus.VERIFIED, "src", T0)
        assertTrue(base.showAsVerified)
        assertFalse(base.copy(lastVerifiedAt = null).showAsVerified)
        assertFalse(base.copy(verification = VerificationStatus.PENDING).showAsVerified)
        assertEquals(VerificationStatus.PENDING, VerificationStatus.fromWire("garbage"))
    }

    @Test fun `journey validation`() = runTest {
        var started = false
        val repo = object : JourneyRepository by unimplementedJourneys() {
            override suspend fun start(draft: JourneyDraft): Outcome<String> { started = true; return Outcome.Success("j1") }
        }
        val useCase = StartJourneyUseCase(repo, FakeClock())
        fun draft(minutes: Long, label: String = "Home") =
            JourneyDraft(label, T0 + Duration.ofMinutes(minutes), emptyList(), EscalationMode.REMIND_ME_ONLY)
        assertIs<Outcome.Failure>(useCase(draft(2)))
        assertIs<Outcome.Failure>(useCase(draft(25 * 60)))
        assertIs<Outcome.Failure>(useCase(draft(30, "  ")))
        assertFalse(started)
        assertIs<Outcome.Success<String>>(useCase(draft(30)))
        assertTrue(started)
    }

    private fun unimplementedJourneys(): JourneyRepository =
        java.lang.reflect.Proxy.newProxyInstance(
            JourneyRepository::class.java.classLoader, arrayOf(JourneyRepository::class.java),
        ) { _, _, _ -> error("not used") } as JourneyRepository
}
