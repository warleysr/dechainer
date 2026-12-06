package io.github.warleysr.dechainer.utils

/**
 * Tracks active text input per target package and triggers word blocking only when the user
 * finishes typing (loses focus, closes the soft keyboard, or navigates away within the app),
 * avoiding mid-word interruptions while typing.
 *
 * Uses both [TYPE_VIEW_TEXT_CHANGED] text and focus/IME-visibility signals so that apps whose
 * inputs don't expose standard [FOCUS_INPUT] / `isEditable` nodes (e.g. Chrome WebView/Blink,
 * Jetpack Compose in Reddit, or custom search bars in Facebook) are still detected reliably.
 */
class ActiveWordBlockTracker(
    private val blockDebounceMs: Long = DEFAULT_BLOCK_DEBOUNCE_MS
) {

    data class BlockDecision(
        val packageName: String,
        val forbiddenWord: String
    )

    private var activePackage: String? = null
    private var lastTypedText: String = ""
    private var sawFocusedEditable: Boolean = false
    private var sawImeVisible: Boolean = false
    private var lastBlockElapsedMs: Long = 0L

    val isTracking: Boolean
        get() = activePackage != null

    /**
     * Records a `TYPE_VIEW_TEXT_CHANGED` event for a monitored [packageName].
     * Never blocks immediately so the user is not interrupted mid-typing.
     */
    fun onTextChanged(
        packageName: String,
        text: String,
        removedCount: Int,
        addedCount: Int,
        hasEditableFocus: Boolean,
        isImeVisible: Boolean
    ) {
        if (activePackage != null && activePackage != packageName) {
            reset()
        }

        activePackage = packageName
        if (hasEditableFocus) sawFocusedEditable = true
        if (isImeVisible) sawImeVisible = true

        updateTypedText(text, removedCount, addedCount)
    }

    /**
     * Evaluates focus and IME state on `TYPE_WINDOW_CONTENT_CHANGED` or `TYPE_VIEW_FOCUSED`.
     * Returns a [BlockDecision] only once the user has left the input (focus lost or IME closed)
     * and the typed text matches a forbidden word.
     */
    fun onFocusOrContentUpdate(
        packageName: String,
        hasEditableFocus: Boolean,
        focusedText: String,
        isImeVisible: Boolean,
        nowMs: Long,
        findForbiddenWord: (String) -> String?
    ): BlockDecision? {
        if (activePackage == null) {
            if (hasEditableFocus) {
                activePackage = packageName
                sawFocusedEditable = true
                if (isImeVisible) sawImeVisible = true
                if (focusedText.isNotBlank()) {
                    lastTypedText = focusedText
                }
            }
            return null
        }

        if (activePackage != packageName) return null

        if (hasEditableFocus) sawFocusedEditable = true
        if (isImeVisible) sawImeVisible = true

        val keyboardClosed = sawImeVisible && !isImeVisible
        val focusLost = sawFocusedEditable && !hasEditableFocus
        val stillTyping = if (keyboardClosed || focusLost) {
            false
        } else {
            hasEditableFocus || (sawImeVisible && isImeVisible)
        }

        if (stillTyping) {
            if (hasEditableFocus && focusedText.isNotBlank()) {
                updateTypedText(focusedText, removedCount = 0, addedCount = 0)
            }
            return null
        }

        return finishSessionAndCheck(nowMs, findForbiddenWord)
    }

    /**
     * Evaluates a `TYPE_WINDOW_STATE_CHANGED` event (already filtered to exclude system UI and IMEs).
     * If a new window/activity opened within the same monitored app after typing, triggers blocking
     * when focus/IME is gone. If the user switched to a different app, clears pending state.
     */
    fun onWindowStateChanged(
        newPackage: String,
        hasEditableFocus: Boolean,
        isImeVisible: Boolean,
        nowMs: Long,
        findForbiddenWord: (String) -> String?
    ): BlockDecision? {
        val trackedPkg = activePackage ?: return null
        if (newPackage != trackedPkg) {
            reset()
            return null
        }

        val keyboardClosed = sawImeVisible && !isImeVisible
        val focusLost = sawFocusedEditable && !hasEditableFocus
        val neitherActive = !hasEditableFocus && !isImeVisible
        if (keyboardClosed || focusLost || neitherActive) {
            return finishSessionAndCheck(nowMs, findForbiddenWord)
        }
        return null
    }

    fun reset() {
        activePackage = null
        lastTypedText = ""
        sawFocusedEditable = false
        sawImeVisible = false
    }

    private fun updateTypedText(newText: String, removedCount: Int, addedCount: Int) {
        if (newText.isBlank()) {
            // Allow manual character-by-character backspacing to clear the tracked text,
            // but preserve it if an app programmatically wipes the search box in bulk on submit.
            val isManualSmallDelete = lastTypedText.length <= 2 ||
                (removedCount in 1..2 && addedCount == 0)
            if (isManualSmallDelete) {
                lastTypedText = ""
            }
            return
        }

        if (lastTypedText.isNotBlank() && isLikelySubmitReplacement(lastTypedText, newText, addedCount)) {
            return
        }

        lastTypedText = newText
    }

    /**
     * Detects when an app (e.g. Chrome Omnibox or a search bar) programmatically replaces the
     * user's query with an unrelated placeholder/hint or URL right as the search is submitted,
     * before focus is released.
     */
    private fun isLikelySubmitReplacement(previous: String, current: String, addedCount: Int): Boolean {
        if (current.contains(previous, ignoreCase = true) || previous.contains(current, ignoreCase = true)) {
            return false
        }
        if (previous.commonPrefixWith(current, ignoreCase = true).length >= 2) {
            return false
        }
        val looksLikeUrl = current.startsWith("http://", ignoreCase = true) ||
            current.startsWith("https://", ignoreCase = true) ||
            current.startsWith("www.", ignoreCase = true)
        return looksLikeUrl || addedCount >= 5
    }

    private fun finishSessionAndCheck(
        nowMs: Long,
        findForbiddenWord: (String) -> String?
    ): BlockDecision? {
        val pkg = activePackage ?: return null
        val text = lastTypedText
        reset()

        if (text.isBlank()) return null
        val forbiddenWord = findForbiddenWord(text) ?: return null
        if (nowMs - lastBlockElapsedMs < blockDebounceMs) return null

        lastBlockElapsedMs = nowMs
        return BlockDecision(pkg, forbiddenWord)
    }

    companion object {
        const val DEFAULT_BLOCK_DEBOUNCE_MS = 1000L
    }
}
