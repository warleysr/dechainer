package io.github.warleysr.dechainer.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActiveWordBlockTrackerTest {

    private val patterns = listOf("porn", "butt", "pussy").associateWith {
        BlockedWordMatcher.buildRegex(it)
    }

    private fun match(text: String): String? =
        patterns.entries.firstOrNull { (_, regex) -> regex.containsMatchIn(text) }?.key

    @Test
    fun `never interrupts while typing safe prefix of blocked word`() {
        val tracker = ActiveWordBlockTracker()
        val pkg = "com.instagram.android"

        tracker.onTextChanged(pkg, "butt", removedCount = 0, addedCount = 1, hasEditableFocus = true, isImeVisible = true)
        assertNull(tracker.onFocusOrContentUpdate(pkg, hasEditableFocus = true, focusedText = "butt", isImeVisible = true, nowMs = 1000L, findForbiddenWord = ::match))

        tracker.onTextChanged(pkg, "button", removedCount = 0, addedCount = 2, hasEditableFocus = true, isImeVisible = true)
        assertNull(tracker.onFocusOrContentUpdate(pkg, hasEditableFocus = false, focusedText = "", isImeVisible = false, nowMs = 2000L, findForbiddenWord = ::match))
    }

    @Test
    fun `blocks in Chrome web search or Reddit Compose when findFocus returns false during typing`() {
        val tracker = ActiveWordBlockTracker()
        val pkg = "com.android.chrome"

        // WebView/Compose: findFocus(FOCUS_INPUT) returns null/false even while typing,
        // but TYPE_VIEW_TEXT_CHANGED delivers text and IME window is visible.
        tracker.onTextChanged(pkg, "porn", removedCount = 0, addedCount = 1, hasEditableFocus = false, isImeVisible = true)

        // Content updates while keyboard is still open (e.g. autocomplete dropdown) must NOT interrupt.
        assertNull(tracker.onFocusOrContentUpdate(pkg, hasEditableFocus = false, focusedText = "", isImeVisible = true, nowMs = 1000L, findForbiddenWord = ::match))

        // User submits search -> keyboard closes -> triggers block!
        val decision = tracker.onFocusOrContentUpdate(pkg, hasEditableFocus = false, focusedText = "", isImeVisible = false, nowMs = 1500L, findForbiddenWord = ::match)
        assertEquals(ActiveWordBlockTracker.BlockDecision(pkg, "porn"), decision)
    }

    @Test
    fun `preserves typed forbidden word when app clears search box in bulk on submit`() {
        val tracker = ActiveWordBlockTracker()
        val pkg = "com.reddit.frontpage"

        tracker.onTextChanged(pkg, "pussy", removedCount = 0, addedCount = 1, hasEditableFocus = true, isImeVisible = true)
        // App programmatically clears the field in bulk right before losing focus
        tracker.onTextChanged(pkg, "", removedCount = 5, addedCount = 0, hasEditableFocus = true, isImeVisible = true)

        val decision = tracker.onFocusOrContentUpdate(pkg, hasEditableFocus = false, focusedText = "", isImeVisible = false, nowMs = 2000L, findForbiddenWord = ::match)
        assertEquals(ActiveWordBlockTracker.BlockDecision(pkg, "pussy"), decision)
    }

    @Test
    fun `preserves typed forbidden word when Omnibox replaces text with placeholder or unrelated URL on submit`() {
        val tracker = ActiveWordBlockTracker()
        val pkg = "com.android.chrome"

        tracker.onTextChanged(pkg, "porn", removedCount = 0, addedCount = 1, hasEditableFocus = true, isImeVisible = true)
        tracker.onTextChanged(pkg, "Search or type web address", removedCount = 4, addedCount = 26, hasEditableFocus = true, isImeVisible = true)

        val decision = tracker.onFocusOrContentUpdate(pkg, hasEditableFocus = false, focusedText = "", isImeVisible = false, nowMs = 2000L, findForbiddenWord = ::match)
        assertEquals(ActiveWordBlockTracker.BlockDecision(pkg, "porn"), decision)
    }

    @Test
    fun `manual character-by-character backspace cancels block`() {
        val tracker = ActiveWordBlockTracker()
        val pkg = "com.facebook.katana"

        tracker.onTextChanged(pkg, "porn", removedCount = 0, addedCount = 1, hasEditableFocus = true, isImeVisible = true)
        tracker.onTextChanged(pkg, "por", removedCount = 1, addedCount = 0, hasEditableFocus = true, isImeVisible = true)
        tracker.onTextChanged(pkg, "po", removedCount = 1, addedCount = 0, hasEditableFocus = true, isImeVisible = true)
        tracker.onTextChanged(pkg, "p", removedCount = 1, addedCount = 0, hasEditableFocus = true, isImeVisible = true)
        tracker.onTextChanged(pkg, "", removedCount = 1, addedCount = 0, hasEditableFocus = true, isImeVisible = true)

        assertNull(tracker.onFocusOrContentUpdate(pkg, hasEditableFocus = false, focusedText = "", isImeVisible = false, nowMs = 2000L, findForbiddenWord = ::match))
    }

    @Test
    fun `blocks when submitting opens a new window within the same app`() {
        val tracker = ActiveWordBlockTracker()
        val pkg = "com.facebook.katana"

        tracker.onTextChanged(pkg, "porn", removedCount = 0, addedCount = 1, hasEditableFocus = false, isImeVisible = true)
        val decision = tracker.onWindowStateChanged(pkg, hasEditableFocus = false, isImeVisible = false, nowMs = 2000L, findForbiddenWord = ::match)
        assertEquals(ActiveWordBlockTracker.BlockDecision(pkg, "porn"), decision)
    }

    @Test
    fun `blocks when tapping into already-populated editable field and leaving`() {
        val tracker = ActiveWordBlockTracker()
        val pkg = "com.facebook.katana"

        assertNull(tracker.onFocusOrContentUpdate(pkg, hasEditableFocus = true, focusedText = "porn", isImeVisible = true, nowMs = 1000L, findForbiddenWord = ::match))
        val decision = tracker.onFocusOrContentUpdate(pkg, hasEditableFocus = false, focusedText = "", isImeVisible = false, nowMs = 1500L, findForbiddenWord = ::match)
        assertEquals(ActiveWordBlockTracker.BlockDecision(pkg, "porn"), decision)
    }

    @Test
    fun `debounces duplicate block decisions within debounce window`() {
        val tracker = ActiveWordBlockTracker(blockDebounceMs = 1000L)
        val pkg = "com.android.chrome"

        tracker.onTextChanged(pkg, "porn", removedCount = 0, addedCount = 1, hasEditableFocus = true, isImeVisible = true)
        val first = tracker.onFocusOrContentUpdate(pkg, hasEditableFocus = false, focusedText = "", isImeVisible = false, nowMs = 2000L, findForbiddenWord = ::match)
        assertEquals(ActiveWordBlockTracker.BlockDecision(pkg, "porn"), first)

        tracker.onTextChanged(pkg, "porn", removedCount = 0, addedCount = 1, hasEditableFocus = true, isImeVisible = true)
        val duplicate = tracker.onFocusOrContentUpdate(pkg, hasEditableFocus = false, focusedText = "", isImeVisible = false, nowMs = 2500L, findForbiddenWord = ::match)
        assertNull(duplicate)
    }

    @Test
    fun `blocks when clicking search history suggestion with forbidden word`() {
        val tracker = ActiveWordBlockTracker()
        val pkg = "com.instagram.android"

        val decision = tracker.onViewClicked(
            packageName = pkg,
            clickedText = "porn",
            isEditableTarget = false,
            nowMs = 2000L,
            findForbiddenWord = ::match
        )
        assertEquals(ActiveWordBlockTracker.BlockDecision(pkg, "porn"), decision)
    }

    @Test
    fun `ignores click on editable input field even if it contains forbidden word`() {
        val tracker = ActiveWordBlockTracker()
        val pkg = "com.instagram.android"

        val decision = tracker.onViewClicked(
            packageName = pkg,
            clickedText = "porn",
            isEditableTarget = true,
            nowMs = 2000L,
            findForbiddenWord = ::match
        )
        assertNull(decision)
    }

    @Test
    fun `click block resets active typing session and respects debounce`() {
        val tracker = ActiveWordBlockTracker(blockDebounceMs = 1000L)
        val pkg = "com.reddit.frontpage"

        tracker.onTextChanged(pkg, "po", removedCount = 0, addedCount = 2, hasEditableFocus = true, isImeVisible = true)
        val clickDecision = tracker.onViewClicked(
            packageName = pkg,
            clickedText = "porn",
            isEditableTarget = false,
            nowMs = 2000L,
            findForbiddenWord = ::match
        )
        assertEquals(ActiveWordBlockTracker.BlockDecision(pkg, "porn"), clickDecision)

        // Closing keyboard right after click must not trigger a second block
        val afterClick = tracker.onFocusOrContentUpdate(
            packageName = pkg,
            hasEditableFocus = false,
            focusedText = "",
            isImeVisible = false,
            nowMs = 2200L,
            findForbiddenWord = ::match
        )
        assertNull(afterClick)

        // Rapid duplicate click within debounce window is ignored
        val duplicateClick = tracker.onViewClicked(
            packageName = pkg,
            clickedText = "porn",
            isEditableTarget = false,
            nowMs = 2500L,
            findForbiddenWord = ::match
        )
        assertNull(duplicateClick)
    }

    @Test
    fun `blocks Reddit Compose history tap when IME opens without editable focus and query appears on results header`() {
        val tracker = ActiveWordBlockTracker()
        val pkg = "com.reddit.frontpage"

        // User taps search bar in Compose: IME opens, findFocus(FOCUS_INPUT) returns false, nothing typed
        assertNull(
            tracker.onFocusOrContentUpdate(
                packageName = pkg,
                hasEditableFocus = false,
                focusedText = "",
                isImeVisible = true,
                nowMs = 1000L,
                findForbiddenWord = ::match
            )
        )

        // User taps a recent search item (no TYPE_VIEW_CLICKED, no TYPE_VIEW_TEXT_CHANGED).
        // Keyboard closes first while results header hasn't rendered yet.
        assertNull(
            tracker.onFocusOrContentUpdate(
                packageName = pkg,
                hasEditableFocus = false,
                focusedText = "",
                isImeVisible = false,
                nowMs = 1200L,
                findForbiddenWord = ::match,
                readSubmittedQuery = { "Search Reddit" }
            )
        )

        // 200ms later, search results screen renders the submitted query in the top bar
        val decision = tracker.onFocusOrContentUpdate(
            packageName = pkg,
            hasEditableFocus = false,
            focusedText = "",
            isImeVisible = false,
            nowMs = 1400L,
            findForbiddenWord = ::match,
            readSubmittedQuery = { "porn" }
        )
        assertEquals(ActiveWordBlockTracker.BlockDecision(pkg, "porn"), decision)
    }

    @Test
    fun `post-session grace window expires and does not scan during normal browsing`() {
        val tracker = ActiveWordBlockTracker(postSessionWindowMs = 1500L)
        val pkg = "com.reddit.frontpage"

        // Open and close search without submitting any forbidden word
        assertNull(tracker.onFocusOrContentUpdate(pkg, false, "", isImeVisible = true, nowMs = 1000L, ::match))
        assertNull(tracker.onFocusOrContentUpdate(pkg, false, "", isImeVisible = false, nowMs = 1200L, ::match, readSubmittedQuery = { "" }))

        // After 1500ms grace window expires, normal browsing content updates must not block
        var scanned = false
        val afterExpiry = tracker.onFocusOrContentUpdate(
            packageName = pkg,
            hasEditableFocus = false,
            focusedText = "",
            isImeVisible = false,
            nowMs = 3000L,
            findForbiddenWord = ::match,
            readSubmittedQuery = {
                scanned = true
                "porn"
            }
        )
        assertNull(afterExpiry)
        assertEquals(false, scanned)
    }
}
