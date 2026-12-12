package io.github.warleysr.dechainer.utils

/**
 * Tracks active app and group usage across a single foreground app and any number of
 * background-media apps without double-counting:
 *
 * - An app that is both in the foreground and playing background media is counted once.
 * - A group with two active members at the same time (e.g. one in foreground, one playing
 *   media in the background) is counted once per elapsed wall-clock millisecond.
 *
 * Callers must guard access with a lock when reading live usage from other threads.
 */
class ActiveUsageTracker {

    data class UsageDelta(
        val elapsedMs: Long,
        val activePackages: Set<String>,
        val activeGroupIds: Set<String>
    ) {
        val isEmpty: Boolean get() = elapsedMs <= 0L || activePackages.isEmpty()
    }

    var foregroundPackage: String? = null
        private set

    var backgroundMediaPackages: Set<String> = emptySet()
        private set

    var lastCheckpointMs: Long = NO_CHECKPOINT
        private set

    fun activePackages(): Set<String> {
        val fg = foregroundPackage
        if (fg == null) return backgroundMediaPackages
        if (backgroundMediaPackages.isEmpty()) return setOf(fg)
        if (fg in backgroundMediaPackages) return backgroundMediaPackages
        return backgroundMediaPackages + fg
    }

    fun backgroundOnlyPackages(): Set<String> {
        val fg = foregroundPackage ?: return backgroundMediaPackages
        return if (fg in backgroundMediaPackages) backgroundMediaPackages - fg else backgroundMediaPackages
    }

    fun flush(nowMs: Long, groupIdFor: (String) -> String?): UsageDelta {
        val pkgs = activePackages()
        if (pkgs.isEmpty() || lastCheckpointMs == NO_CHECKPOINT) {
            lastCheckpointMs = if (pkgs.isNotEmpty()) nowMs else NO_CHECKPOINT
            return UsageDelta(0L, emptySet(), emptySet())
        }
        val elapsed = (nowMs - lastCheckpointMs).coerceAtLeast(0L)
        val groupIds = pkgs.mapNotNull(groupIdFor).toSet()
        lastCheckpointMs = nowMs
        return UsageDelta(elapsed, pkgs, groupIds)
    }

    fun setForeground(pkg: String?, nowMs: Long, groupIdFor: (String) -> String?): UsageDelta {
        val delta = flush(nowMs, groupIdFor)
        foregroundPackage = pkg
        lastCheckpointMs = if (activePackages().isNotEmpty()) nowMs else NO_CHECKPOINT
        return delta
    }

    fun setBackgroundMedia(packages: Set<String>, nowMs: Long, groupIdFor: (String) -> String?): UsageDelta {
        val delta = flush(nowMs, groupIdFor)
        backgroundMediaPackages = packages.toSet()
        lastCheckpointMs = if (activePackages().isNotEmpty()) nowMs else NO_CHECKPOINT
        return delta
    }

    fun clear(nowMs: Long, groupIdFor: (String) -> String?): UsageDelta {
        val delta = flush(nowMs, groupIdFor)
        foregroundPackage = null
        backgroundMediaPackages = emptySet()
        lastCheckpointMs = NO_CHECKPOINT
        return delta
    }

    fun liveMillisForApp(pkg: String, nowMs: Long): Long {
        if (lastCheckpointMs == NO_CHECKPOINT || pkg !in activePackages()) return 0L
        return (nowMs - lastCheckpointMs).coerceAtLeast(0L)
    }

    fun liveMillisForGroup(memberPackages: Set<String>, nowMs: Long): Long {
        if (lastCheckpointMs == NO_CHECKPOINT || memberPackages.isEmpty()) return 0L
        val active = activePackages()
        if (active.none { it in memberPackages }) return 0L
        return (nowMs - lastCheckpointMs).coerceAtLeast(0L)
    }

    companion object {
        const val NO_CHECKPOINT = -1L
    }
}
