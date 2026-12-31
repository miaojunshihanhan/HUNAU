package com.campusbox.hunau.feature.card

import com.campusbox.hunau.core.session.CardHolder

import android.graphics.Bitmap
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.mockito.Mockito.mock

@OptIn(ExperimentalCoroutinesApi::class)
class CardViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val clock = dispatcher.scheduler
    private val card = VirtualCard(mock(Bitmap::class.java), CardHolder(null, null))
    private var requests = 0
    private val model = CardViewModel({ requests++; card }, { clock.currentTime })

    @Before fun setup() { Dispatchers.setMain(dispatcher) }
    @After fun teardown() {
        model.clearSession()
        Dispatchers.resetMain()
    }

    @Test fun returnBeforeExpiryReusesCardAndKeepsOriginalDeadline() {
        model.enter()
        clock.runCurrent()
        model.leave()
        clock.advanceTimeBy(30_000)
        model.enter()
        clock.runCurrent()
        assertSame(card, model.state.card)
        assertEquals(1, requests)
        clock.advanceTimeBy(30_000)
        clock.runCurrent()
        assertEquals(2, requests)
    }

    @Test fun hiddenPageDoesNotRefreshAndExpiredCardIsReplacedOnReturn() {
        model.enter()
        clock.runCurrent()
        model.leave()
        clock.advanceTimeBy(125_000)
        clock.runCurrent()
        assertEquals(1, requests)
        assertNull(model.state.card)
        model.enter()
        clock.runCurrent()
        assertEquals(2, requests)
        assertSame(card, model.state.card)
    }

    @Test fun lateOldSessionResponseIsDiscarded() {
        val response = CompletableDeferred<VirtualCard>()
        val old = CardViewModel({ withContext(NonCancellable) { response.await() } }, { clock.currentTime })
        old.enter()
        clock.runCurrent()
        old.clearSession()
        model.enter()
        response.complete(card)
        clock.runCurrent()
        assertNull(old.state.card)
        assertSame(card, model.state.card)
    }
}
