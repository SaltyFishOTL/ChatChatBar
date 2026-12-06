package com.example.chatbar.ui.imageprompt

import com.example.chatbar.domain.image.NovelAiAccountUsage
import org.junit.Assert.assertEquals
import org.junit.Test

class NovelAiAccountUiStateTest {
    @Test
    fun balanceUsesExactServerValueAcrossRefreshes() {
        val initial = usage(100.0)
        val state = NovelAiAccountUiState(usage = initial, loading = false)
        assertEquals(10_000L, state.copy(loading = true).displayAnlas)
        assertEquals(10_000L, state.copy(usage = initial.copy(v5AllowancePercent = 99.6)).displayAnlas)
        assertEquals(9_985L, state.copy(usage = initial.copy(anlas = 9_985)).displayAnlas)
        assertEquals(10_250L, state.copy(usage = initial.copy(anlas = 10_250)).displayAnlas)
    }

    @Test
    fun allowanceDisplaysServerPercentageIncludingBoostsAndExhaustion() {
        val server = usage(110.0)
        val state = NovelAiAccountUiState(usage = server, loading = false)
        assertEquals(1903, state.approximateV5Images)
        assertEquals(0, state.copy(usage = server.copy(v5AllowanceExhausted = true)).approximateV5Images)
    }

    private fun usage(percent: Double) = NovelAiAccountUsage(
        anlas = 10_000,
        tier = 3,
        active = true,
        v5AllowancePercent = percent,
        v5AllowanceExhausted = false
    )
}
