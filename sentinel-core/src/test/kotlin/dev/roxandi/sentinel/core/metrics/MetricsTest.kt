// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.metrics

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MetricsTest {

    @Test
    fun `scrape renders counters, summaries and gauges`() {
        val metrics = Metrics()
        metrics.inc("sentinel_challenges_total")
        metrics.inc("sentinel_challenges_total")
        metrics.observe("sentinel_login_confirm_millis", 1_500)
        metrics.observe("sentinel_login_confirm_millis", 500)
        metrics.gauge("sentinel_active_players") { 3 }

        val text = metrics.scrape()
        assertTrue(text.contains("# TYPE sentinel_challenges_total counter"))
        assertTrue(text.contains("sentinel_challenges_total 2"))
        assertTrue(text.contains("sentinel_login_confirm_millis_sum 2000.0"))
        assertTrue(text.contains("sentinel_login_confirm_millis_count 2"))
        assertTrue(text.contains("sentinel_active_players 3"))
    }

    @Test
    fun `a failing gauge does not break the scrape`() {
        val metrics = Metrics()
        metrics.gauge("sentinel_active_players") { error("boom") }
        assertTrue(metrics.scrape().contains("sentinel_active_players 0"))
    }
}
