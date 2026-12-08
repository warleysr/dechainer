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
    private val blockDebounceMs: Long = DEFAULT_BLOCK_DEBOUNCE_MS,
    private val postSessionWindowMs: Long = DEFAULT_POST_SESSION_WINDOW_MS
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
    private var postSessionPackage: String? = null
    private var postSessionUntilMs: Long = 0L

    val isTracking: Boolean
        get() = activePackage != null || postSessionPackage != null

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
        clearPostSession()

        activePackage = packageName
        if (hasEditableFocus) sawFocusedEditable = true
        if (isImeVisible) sawImeVisible = true

        updateTypedText(text, removedCount, addedCount)
    }

    /**
     * Evaluates focus and IME state on `TYPE_WINDOW_CONTENT_CHANGED` or `TYPE_VIEW_FOCUSED`.
     * Returns a [BlockDecision] only once the user has left the input (focus lost or IME closed)
     * and either the typed text or the submitted query bar matches a forbidden word.
     */
    fun onFocusOrContentUpdate(
        packageName: String,
        hasEditableFocus: Boolean,
        focusedText: String,
        isImeVisible: Boolean,
        nowMs: Long,
        findForbiddenWord: (String) -> String?,
        readSubmittedQuery: () -> String = { "" }
    ): BlockDecision? {
        if (activePackage == null) {
            if (hasEditableFocus || isImeVisible) {
                clearPostSession()
                activePackage = packageName
                sawFocusedEditable = hasEditableFocus
                sawImeVisible = isImeVisible
                if (hasEditableFocus && focusedText.isNotBlank()) {
                    lastTypedText = focusedText
                }
                return null
            }
            return checkPostSession(packageName, nowMs, readSubmittedQuery, findForbiddenWord)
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

        return finishSessionAndCheck(nowMs, readSubmittedQuery, findForbiddenWord)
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
        findForbiddenWord: (String) -> String?,
        readSubmittedQuery: () -> String = { "" }
    ): BlockDecision? {
        val trackedPkg = activePackage
        if (trackedPkg == null) {
            if (postSessionPackage != null && newPackage != postSessionPackage) {
                clearPostSession()
                return null
            }
            if (!hasEditableFocus && !isImeVisible) {
                return checkPostSession(newPackage, nowMs, readSubmittedQuery, findForbiddenWord)
            }
            return null
        }
        if (newPackage != trackedPkg) {
            reset()
            return null
        }

        val keyboardClosed = sawImeVisible && !isImeVisible
        val focusLost = sawFocusedEditable && !hasEditableFocus
        val neitherActive = !hasEditableFocus && !isImeVisible
        if (keyboardClosed || focusLost || neitherActive) {
            return finishSessionAndCheck(nowMs, readSubmittedQuery, findForbiddenWord)
        }
        return null
    }

    /**
     * Evaluates a `TYPE_VIEW_CLICKED` event in a monitored [packageName] (e.g. tapping a search
     * history entry or autocomplete suggestion).
     *
     * Ignores clicks on editable inputs so tapping into a text field only starts/focuses an
     * editing session without prematurely blocking.
     */
    fun onViewClicked(
        packageName: String,
        clickedText: String,
        isEditableTarget: Boolean,
        nowMs: Long,
        findForbiddenWord: (String) -> String?
    ): BlockDecision? {
        if (isEditableTarget || clickedText.isBlank()) return null

        val forbiddenWord = findForbiddenWord(clickedText) ?: return null
        if (nowMs - lastBlockElapsedMs < blockDebounceMs) return null

        reset()
        lastBlockElapsedMs = nowMs
        return BlockDecision(packageName, forbiddenWord)
    }

    fun reset() {
        clearActiveSession()
        clearPostSession()
    }

    private fun clearActiveSession() {
        activePackage = null
        lastTypedText = ""
        sawFocusedEditable = false
        sawImeVisible = false
    }

    private fun clearPostSession() {
        postSessionPackage = null
        postSessionUntilMs = 0L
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
        readSubmittedQuery: () -> String,
        findForbiddenWord: (String) -> String?
    ): BlockDecision? {
        val pkg = activePackage ?: return null
        val text = lastTypedText
        clearActiveSession()

        val typedForbidden = if (text.isNotBlank()) findForbiddenWord(text) else null
        if (typedForbidden != null) {
            clearPostSession()
            if (nowMs - lastBlockElapsedMs < blockDebounceMs) return null
            lastBlockElapsedMs = nowMs
            return BlockDecision(pkg, typedForbidden)
        }

        // User may have tapped a search history suggestion (e.g. in Compose UIs like Reddit that
        // don't emit TYPE_VIEW_TEXT_CHANGED or TYPE_VIEW_CLICKED for suggestions). Inspect the
        // submitted search bar / editable fields immediately, and keep a short grace window in
        // case the results header renders a frame later.
        val submittedDecision = checkSubmittedQuery(pkg, nowMs, readSubmittedQuery, findForbiddenWord)
        if (submittedDecision != null) return submittedDecision

        if (postSessionWindowMs > 0L) {
            postSessionPackage = pkg
            postSessionUntilMs = nowMs + postSessionWindowMs
        }
        return null
    }

    private fun checkPostSession(
        packageName: String,
        nowMs: Long,
        readSubmittedQuery: () -> String,
        findForbiddenWord: (String) -> String?
    ): BlockDecision? {
        if (postSessionPackage != packageName) return null
        if (nowMs > postSessionUntilMs) {
            clearPostSession()
            return null
        }
        return checkSubmittedQuery(packageName, nowMs, readSubmittedQuery, findForbiddenWord)
    }

    private fun checkSubmittedQuery(
        packageName: String,
        nowMs: Long,
        readSubmittedQuery: () -> String,
        findForbiddenWord: (String) -> String?
    ): BlockDecision? {
        val submittedText = readSubmittedQuery()
        if (submittedText.isBlank()) return null
        val forbiddenWord = findForbiddenWord(submittedText) ?: return null
        clearPostSession()
        if (nowMs - lastBlockElapsedMs < blockDebounceMs) return null
        lastBlockElapsedMs = nowMs
        return BlockDecision(packageName, forbiddenWord)
    }

    companion object {
        const val DEFAULT_BLOCK_DEBOUNCE_MS = 1000L
        const val DEFAULT_POST_SESSION_WINDOW_MS = 1500L
    }
}
