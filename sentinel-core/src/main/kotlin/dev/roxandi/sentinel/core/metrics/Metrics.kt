// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.metrics

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.DoubleAdder
import java.util.concurrent.atomic.LongAdder

/**
 * Small in-process registry. It deliberately has no dependency: counters and sums are all
 * the dashboard needs, and the optional endpoint renders Prometheus text.
 */
class Metrics {

    private val counters = ConcurrentHashMap<String, LongAdder>()
    private val sums = ConcurrentHashMap<String, DoubleAdder>()
    private val counts = ConcurrentHashMap<String, LongAdder>()
    private val gauges = ConcurrentHashMap<String, () -> Number>()

    fun inc(name: String) {
        counters.getOrPut(name) { LongAdder() }.increment()
    }

    fun count(name: String): Long = counters[name]?.sum() ?: 0

    fun observe(name: String, millis: Long) {
        sums.getOrPut(name) { DoubleAdder() }.add(millis.toDouble())
        counts.getOrPut(name) { LongAdder() }.increment()
    }

    fun gauge(name: String, supplier: () -> Number) {
        gauges[name] = supplier
    }

    fun scrape(): String = buildString {
        counters.toSortedMap().forEach { (name, value) ->
            appendLine("# TYPE $name counter")
            appendLine("$name ${value.sum()}")
        }
        sums.toSortedMap().forEach { (name, sum) ->
            appendLine("# TYPE $name summary")
            appendLine("${name}_sum ${sum.sum()}")
            appendLine("${name}_count ${counts[name]?.sum() ?: 0}")
        }
        gauges.toSortedMap().forEach { (name, supplier) ->
            appendLine("# TYPE $name gauge")
            appendLine("$name ${runCatching { supplier() }.getOrDefault(0)}")
        }
    }
}
