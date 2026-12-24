package com.yuu18id.mangatranslator.data.ml

import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Lightweight weak-referenced registry for ML scratch-buffer holders.
 *
 * Unlike injecting Hilt `Provider<T>` into `Application.onTrimMemory` (which would
 * instantiate unused ML singletons and native ORT under memory pressure), engines
 * register themselves here only after they are actually constructed.
 */
interface ScratchMemoryTrimmable {
    fun trimScratchMemory()
}

object ScratchMemoryTrimRegistry {
    private val entries = CopyOnWriteArrayList<WeakReference<ScratchMemoryTrimmable>>()

    fun register(target: ScratchMemoryTrimmable) {
        entries.removeAll { it.get() == null || it.get() === target }
        entries.add(WeakReference(target))
    }

    fun trimAll() {
        val stale = mutableListOf<WeakReference<ScratchMemoryTrimmable>>()
        for (ref in entries) {
            val target = ref.get()
            if (target == null) {
                stale.add(ref)
            } else {
                target.trimScratchMemory()
            }
        }
        if (stale.isNotEmpty()) {
            entries.removeAll(stale)
        }
    }
}
