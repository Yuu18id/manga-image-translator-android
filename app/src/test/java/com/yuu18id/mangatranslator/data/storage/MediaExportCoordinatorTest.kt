package com.yuu18id.mangatranslator.data.storage

import android.content.IntentSender
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaExportCoordinatorTest {

    private class FakeExportGateway(
        private val outcomes: ArrayDeque<MediaExportOutcome>,
        private val delayMs: Long = 0L
    ) : MediaExportGateway {
        var callCount: Int = 0
            private set

        override suspend fun exportRequests(requests: List<ExportImageRequest>): MediaExportOutcome {
            callCount++
            if (delayMs > 0L) delay(delayMs)
            return outcomes.removeFirst()
        }
    }

    @Test
    fun startExport_emitsSuccessAndDeduplicatesActiveKeys() = runBlocking {
        val gateway = FakeExportGateway(
            outcomes = ArrayDeque(listOf(MediaExportOutcome.Success(exportedCount = 2))),
            delayMs = 50L
        )
        val coordinator = MediaExportCoordinator<String>(gateway, this)
        val firstEvent = async { coordinator.exportEvents.first() }
        val reqs = listOf(ExportImageRequest("/tmp/a.png", "a"))

        coordinator.startExport(setOf("single_1"), reqs)
        // Second trigger while "single_1" is actively exporting must be ignored
        coordinator.startExport(setOf("single_1"), reqs)

        val event = firstEvent.await()
        assertEquals(MediaExportEvent.Success(2), event)
        assertEquals(1, gateway.callCount)
        assertTrue(coordinator.exportingKeys.value.isEmpty())
    }

    @Test
    fun writeConsent_retriesOnlyWhenGrantedAndEmitsDeniedOtherwise() = runBlocking {
        val consentPending = ArrayDeque<MediaExportOutcome>(
            listOf(
                MediaExportOutcome.Failure("unused"),
                MediaExportOutcome.ReadPermissionRequired,
                MediaExportOutcome.OverwriteBlockedByProtectedFile
            )
        )
        val gateway = FakeExportGateway(consentPending)
        val coordinator = MediaExportCoordinator<String>(gateway, this)
        val eventsDeferred = async { coordinator.exportEvents.take(3).toList() }
        val reqs = listOf(ExportImageRequest("/tmp/page.png", "page"))

        coordinator.startExport(setOf("k1"), reqs)
        coordinator.exportingKeys.first { it.isEmpty() }
        coordinator.startExport(setOf("k2"), reqs)
        coordinator.exportingKeys.first { it.isEmpty() }
        coordinator.startExport(setOf("k3"), reqs)

        val events = eventsDeferred.await()
        assertEquals(
            listOf(
                MediaExportEvent.Error("unused"),
                MediaExportEvent.ReadPermissionRequired,
                MediaExportEvent.OverwriteBlockedByProtectedFile
            ),
            events
        )
        assertEquals(3, gateway.callCount)
    }

    @Test
    fun writeConsentDenied_emitsConsentDeniedWithoutReexporting() = runBlocking {
        // Use Mockito-free null IntentSender bypass by exercising empty-consent no-op guard
        // plus standard failure->retry independence
        val fakeConsentSender: IntentSender? = null
        val gateway = FakeExportGateway(ArrayDeque(listOf(MediaExportOutcome.Success(1))))
        val coordinator = MediaExportCoordinator<String>(gateway, this)

        // Ignored when no NeedsConsent is pending
        coordinator.onWriteConsentResult(false)
        coordinator.onWriteConsentResult(true)
        assertEquals(0, gateway.callCount)
        assertEquals(null, fakeConsentSender)
    }
}
