package pk.safekarachi.domain.usecase

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import pk.safekarachi.domain.FakeAuth
import pk.safekarachi.domain.FakeClock
import pk.safekarachi.domain.FakeLocation
import pk.safekarachi.domain.FakeNetwork
import pk.safekarachi.domain.FakePendingStore
import pk.safekarachi.domain.FakeSos
import pk.safekarachi.domain.T0
import pk.safekarachi.domain.fix
import pk.safekarachi.domain.model.LocationFreshness
import pk.safekarachi.domain.model.LocationResult
import pk.safekarachi.domain.model.SosIncidentType
import pk.safekarachi.domain.model.SosSubmitResult
import pk.safekarachi.domain.usecase.sos.ActivateSosUseCase
import pk.safekarachi.domain.usecase.sos.LocationNote
import pk.safekarachi.domain.usecase.sos.SosActivationResult
import pk.safekarachi.domain.util.IdGenerator
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ActivateSosUseCaseTest {
    private val auth = FakeAuth()
    private val sos = FakeSos()
    private val store = FakePendingStore()
    private val location = FakeLocation(LocationResult.Available(fix()))
    private val network = FakeNetwork()
    private val clock = FakeClock()
    private var idCounter = 0
    private val useCase = ActivateSosUseCase(auth, sos, store, location, network, clock, IdGenerator { "req-${++idCounter}" })

    @Test fun `accepted incident is the only success and is persisted`() = runTest {
        val result = useCase(SosIncidentType.PERSONAL_SAFETY)
        val accepted = assertIs<SosActivationResult.Accepted>(result)
        assertEquals("inc-1", accepted.incidentId)
        assertEquals(2, accepted.recipientsQueued)
        assertEquals("inc-1", store.op?.incidentId)
        assertEquals("req-1", sos.submissions.single().clientRequestId)
    }

    @Test fun `pending operation is saved before the backend call`() = runTest {
        sos.nextResult = SosSubmitResult.NetworkUnavailable
        useCase(SosIncidentType.MEDICAL)
        assertTrue(store.history.first().incidentId == null)
        assertEquals("req-1", store.history.first().clientRequestId)
    }

    @Test fun `offline device is not transmitted and nothing is submitted`() = runTest {
        network.online = false
        val result = assertIs<SosActivationResult.NotTransmitted>(useCase(SosIncidentType.PERSONAL_SAFETY))
        assertEquals(SosActivationResult.NotTransmitted.Reason.OFFLINE, result.reason)
        assertTrue(sos.submissions.isEmpty())
        assertEquals("offline", store.op?.lastError)
    }

    @Test fun `retry after failure reuses the same request id for idempotency`() = runTest {
        sos.nextResult = SosSubmitResult.Rejected("internal")
        useCase(SosIncidentType.PERSONAL_SAFETY)
        sos.nextResult = SosSubmitResult.Accepted("inc-9", 1)
        val result = assertIs<SosActivationResult.Accepted>(useCase(SosIncidentType.PERSONAL_SAFETY))
        assertEquals("inc-9", result.incidentId)
        assertEquals(listOf("req-1", "req-1"), sos.submissions.map { it.clientRequestId })
        assertEquals(2, store.op?.attempts)
    }

    @Test fun `already accepted pending operation prevents a duplicate`() = runTest {
        useCase(SosIncidentType.PERSONAL_SAFETY)
        val second = useCase(SosIncidentType.PERSONAL_SAFETY)
        assertEquals(SosActivationResult.AlreadyActive("inc-1"), second)
        assertEquals(1, sos.submissions.size)
    }

    @Test fun `known active incident prevents a duplicate`() = runTest {
        val result = useCase(SosIncidentType.PERSONAL_SAFETY, activeIncidentId = "inc-live")
        assertEquals(SosActivationResult.AlreadyActive("inc-live"), result)
        assertTrue(sos.submissions.isEmpty())
    }

    @Test fun `concurrent presses submit only once`() = runTest {
        val results = (1..5).map { async { useCase(SosIncidentType.PERSONAL_SAFETY) } }.awaitAll()
        assertEquals(1, sos.submissions.size)
        assertEquals(1, results.count { it is SosActivationResult.Accepted })
    }

    @Test fun `signed out user cannot activate`() = runTest {
        auth.uid = null
        assertEquals(SosActivationResult.NotSignedIn, useCase(SosIncidentType.PERSONAL_SAFETY))
        assertNull(store.op)
    }

    @Test fun `expired auth is reported`() = runTest {
        sos.nextResult = SosSubmitResult.AuthExpired
        assertEquals(SosActivationResult.AuthExpired, useCase(SosIncidentType.PERSONAL_SAFETY))
    }

    @Test fun `denied location permission still sends the alert without location`() = runTest {
        location.result = LocationResult.PermissionDenied
        val result = assertIs<SosActivationResult.Accepted>(useCase(SosIncidentType.PERSONAL_SAFETY))
        assertEquals(LocationNote.PermissionDenied, result.location)
        assertNull(sos.submissions.single().location)
        assertEquals("permission_denied", sos.submissions.single().locationUnavailableReason)
    }

    @Test fun `gps disabled still sends the alert`() = runTest {
        location.result = LocationResult.LocationServicesDisabled
        val result = assertIs<SosActivationResult.Accepted>(useCase(SosIncidentType.PERSONAL_SAFETY))
        assertEquals(LocationNote.ServicesDisabled, result.location)
    }

    @Test fun `stale location is flagged`() = runTest {
        location.result = LocationResult.Available(fix(capturedAt = T0 - Duration.ofMinutes(30)))
        val result = assertIs<SosActivationResult.Accepted>(useCase(SosIncidentType.PERSONAL_SAFETY))
        val note = assertIs<LocationNote.Included>(result.location)
        assertEquals(LocationFreshness.STALE, note.freshness)
    }

    @Test fun `backend not deployed is reported honestly`() = runTest {
        sos.nextResult = SosSubmitResult.BackendNotDeployed
        val result = assertIs<SosActivationResult.NotTransmitted>(useCase(SosIncidentType.PERSONAL_SAFETY))
        assertEquals(SosActivationResult.NotTransmitted.Reason.BACKEND_NOT_DEPLOYED, result.reason)
        assertNull(store.op?.incidentId)
    }

    @Test fun `rate limit is reported`() = runTest {
        sos.nextResult = SosSubmitResult.RateLimited
        val result = assertIs<SosActivationResult.NotTransmitted>(useCase(SosIncidentType.PERSONAL_SAFETY))
        assertEquals(SosActivationResult.NotTransmitted.Reason.RATE_LIMITED, result.reason)
    }
}
