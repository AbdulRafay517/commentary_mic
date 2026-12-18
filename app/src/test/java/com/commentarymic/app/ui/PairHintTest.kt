package com.commentarymic.app.ui

import com.commentarymic.app.ui.live.PairHistory
import com.commentarymic.app.ui.live.pairHint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairHintTest {
    @Test fun noHistoryNoHint() = assertNull(pairHint(PairHistory(0, 0)))

    @Test fun pairHintShowsSuccesses() = assertEquals("Worked in 2 earlier session(s)", pairHint(PairHistory(2, 0)))

    @Test fun pairHintShowsFailures() =
        assertEquals("Failed 1 of 3 earlier sessions with this pair", pairHint(PairHistory(3, 1)))
}
