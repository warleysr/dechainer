package io.github.warleysr.dechainer.screens.common

import android.os.Bundle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PendingChangeTest {

    @Test
    fun `isLooserSet returns false when adding new elements or keeping same`() {
        val oldSet = setOf("app1", "app2")
        val newSetWithMore = setOf("app1", "app2", "app3")
        val sameSet = setOf("app1", "app2")

        assertFalse(isLooserSet(oldSet, newSetWithMore))
        assertFalse(isLooserSet(oldSet, sameSet))
    }

    @Test
    fun `isLooserSet returns true when any element is removed`() {
        val oldSet = setOf("app1", "app2", "app3")
        val newSetWithFewer = setOf("app1", "app2")
        val completelyDifferent = setOf("app4", "app5")

        assertTrue(isLooserSet(oldSet, newSetWithFewer))
        assertTrue(isLooserSet(oldSet, completelyDifferent))
    }

    @Test
    fun `isLooserRestrictions returns false when bundles are identical including unknown policies`() {
        val current = Bundle().apply {
            putBoolean("UnknownBool", false)
            putString("UnknownStr", "value")
            putInt("UnknownInt", 42)
            putStringArray("UnknownArr", arrayOf("a", "b"))
            putBundle("Nested", Bundle().apply { putString("k", "v") })
        }
        val same = Bundle().apply {
            putBoolean("UnknownBool", false)
            putString("UnknownStr", "value")
            putInt("UnknownInt", 42)
            putStringArray("UnknownArr", arrayOf("a", "b"))
            putBundle("Nested", Bundle().apply { putString("k", "v") })
        }

        assertFalse(isLooserRestrictions(current, same))
    }

    @Test
    fun `isLooserRestrictions fails closed on newly added unknown policies`() {
        val empty = Bundle()
        val withProxy = Bundle().apply { putString("ProxyMode", "direct") }
        val withBool = Bundle().apply { putBoolean("UnknownFeature", true) }
        val withInt = Bundle().apply { putInt("UnknownLevel", 2) }

        assertTrue(isLooserRestrictions(empty, withProxy))
        assertTrue(isLooserRestrictions(empty, withBool))
        assertTrue(isLooserRestrictions(empty, withInt))
    }

    @Test
    fun `isLooserRestrictions fails closed on modified or removed unknown policies`() {
        val current = Bundle().apply {
            putBoolean("UnknownBool", false)
            putString("UnknownStr", "foo")
            putInt("UnknownInt", 1)
            putStringArray("UnknownArr", arrayOf("rule1", "rule2"))
            putBundle("Nested", Bundle().apply { putString("k", "v1") })
        }

        assertTrue(isLooserRestrictions(current, Bundle(current).apply { putBoolean("UnknownBool", true) }))
        assertTrue(isLooserRestrictions(current, Bundle(current).apply { putString("UnknownStr", "bar") }))
        assertTrue(isLooserRestrictions(current, Bundle(current).apply { putInt("UnknownInt", 2) }))
        assertTrue(isLooserRestrictions(current, Bundle(current).apply {
            putStringArray("UnknownArr", arrayOf("rule1", "rule2", "rule3"))
        }))
        assertTrue(isLooserRestrictions(current, Bundle(current).apply {
            putBundle("Nested", Bundle().apply { putString("k", "v2") })
        }))
        assertTrue(isLooserRestrictions(current, Bundle(current).apply { remove("UnknownStr") }))
    }

    @Test
    fun `isLooserRestrictions handles IncognitoModeAvailability choice and int values`() {
        val empty = Bundle()
        val availableInt = Bundle().apply { putInt("IncognitoModeAvailability", 0) }
        val disabledInt = Bundle().apply { putInt("IncognitoModeAvailability", 1) }
        val forcedInt = Bundle().apply { putInt("IncognitoModeAvailability", 2) }
        val availableStr = Bundle().apply { putString("IncognitoModeAvailability", "0") }
        val disabledStr = Bundle().apply { putString("IncognitoModeAvailability", "1") }
        val forcedStr = Bundle().apply { putString("IncognitoModeAvailability", "2") }

        // Tightening to disabled (1)
        assertFalse(isLooserRestrictions(empty, disabledInt))
        assertFalse(isLooserRestrictions(empty, disabledStr))
        assertFalse(isLooserRestrictions(availableInt, disabledInt))
        assertFalse(isLooserRestrictions(availableStr, disabledStr))
        assertFalse(isLooserRestrictions(forcedStr, disabledStr))

        // Equivalent representation (Int 1 <-> String "1")
        assertFalse(isLooserRestrictions(disabledInt, disabledStr))
        assertFalse(isLooserRestrictions(disabledStr, disabledInt))

        // Loosening from disabled (1) to available (0), forced (2), or unset
        assertTrue(isLooserRestrictions(disabledInt, availableInt))
        assertTrue(isLooserRestrictions(disabledStr, availableStr))
        assertTrue(isLooserRestrictions(disabledInt, forcedInt))
        assertTrue(isLooserRestrictions(disabledStr, forcedStr))
        assertTrue(isLooserRestrictions(disabledInt, empty))
        assertTrue(isLooserRestrictions(disabledStr, empty))

        // Adding non-strict values (0 or 2) fails closed
        assertTrue(isLooserRestrictions(empty, availableStr))
        assertTrue(isLooserRestrictions(empty, forcedStr))
        assertTrue(isLooserRestrictions(availableStr, forcedStr))
    }

    @Test
    fun `isLooserRestrictions handles ForceYouTubeRestrict strictness levels`() {
        val empty = Bundle()
        val off = Bundle().apply { putInt("ForceYouTubeRestrict", 0) }
        val moderate = Bundle().apply { putInt("ForceYouTubeRestrict", 1) }
        val strict = Bundle().apply { putInt("ForceYouTubeRestrict", 2) }
        val strictStr = Bundle().apply { putString("ForceYouTubeRestrict", "2") }

        // Tightening
        assertFalse(isLooserRestrictions(empty, moderate))
        assertFalse(isLooserRestrictions(empty, strict))
        assertFalse(isLooserRestrictions(off, moderate))
        assertFalse(isLooserRestrictions(moderate, strict))
        assertFalse(isLooserRestrictions(strict, strictStr))

        // Loosening (including strict -> moderate)
        assertTrue(isLooserRestrictions(strict, moderate))
        assertTrue(isLooserRestrictions(strict, off))
        assertTrue(isLooserRestrictions(moderate, off))
        assertTrue(isLooserRestrictions(strict, empty))
        assertTrue(isLooserRestrictions(moderate, empty))
        assertTrue(isLooserRestrictions(empty, off))
    }

    @Test
    fun `isLooserRestrictions handles SafeSitesFilterBehavior adult filtering`() {
        val empty = Bundle()
        val off = Bundle().apply { putString("SafeSitesFilterBehavior", "0") }
        val on = Bundle().apply { putString("SafeSitesFilterBehavior", "1") }

        assertFalse(isLooserRestrictions(empty, on))
        assertFalse(isLooserRestrictions(off, on))
        assertTrue(isLooserRestrictions(on, off))
        assertTrue(isLooserRestrictions(on, empty))
        assertTrue(isLooserRestrictions(empty, off))
    }

    @Test
    fun `isLooserRestrictions handles SafeBrowsingProtectionLevel and DnsOverHttpsMode`() {
        val empty = Bundle()
        val sbOff = Bundle().apply { putInt("SafeBrowsingProtectionLevel", 0) }
        val sbStandard = Bundle().apply { putInt("SafeBrowsingProtectionLevel", 1) }
        val sbEnhanced = Bundle().apply { putInt("SafeBrowsingProtectionLevel", 2) }

        assertFalse(isLooserRestrictions(empty, sbStandard))
        assertFalse(isLooserRestrictions(empty, sbEnhanced))
        assertFalse(isLooserRestrictions(sbOff, sbStandard))
        assertFalse(isLooserRestrictions(sbStandard, sbEnhanced))
        assertTrue(isLooserRestrictions(sbEnhanced, sbStandard))
        assertTrue(isLooserRestrictions(sbStandard, sbOff))
        assertTrue(isLooserRestrictions(empty, sbOff))
        assertTrue(isLooserRestrictions(sbEnhanced, empty))
        assertTrue(isLooserRestrictions(sbStandard, empty))

        val dohOff = Bundle().apply { putString("DnsOverHttpsMode", "off") }
        val dohAuto = Bundle().apply { putString("DnsOverHttpsMode", "automatic") }
        val dohSecure = Bundle().apply { putString("DnsOverHttpsMode", "secure") }

        assertFalse(isLooserRestrictions(empty, dohOff))
        assertFalse(isLooserRestrictions(dohAuto, dohOff))
        assertFalse(isLooserRestrictions(dohSecure, dohOff))
        assertTrue(isLooserRestrictions(dohOff, dohAuto))
        assertTrue(isLooserRestrictions(dohOff, dohSecure))
        assertTrue(isLooserRestrictions(dohOff, empty))
        assertTrue(isLooserRestrictions(empty, dohSecure))
    }

    @Test
    fun `isLooserRestrictions handles strict-true boolean policies`() {
        val empty = Bundle()
        val enabled = Bundle().apply { putBoolean("ForceGoogleSafeSearch", true) }
        val disabled = Bundle().apply { putBoolean("ForceGoogleSafeSearch", false) }

        assertFalse(isLooserRestrictions(empty, enabled))
        assertFalse(isLooserRestrictions(disabled, enabled))
        assertFalse(isLooserRestrictions(enabled, enabled))

        assertTrue(isLooserRestrictions(enabled, disabled))
        assertTrue(isLooserRestrictions(enabled, empty))
        assertTrue(isLooserRestrictions(empty, disabled))
    }

    @Test
    fun `isLooserRestrictions handles strict-false boolean policies`() {
        val empty = Bundle()
        val disallowed = Bundle().apply { putBoolean("AllowDeletingBrowserHistory", false) }
        val allowed = Bundle().apply { putBoolean("AllowDeletingBrowserHistory", true) }

        // Turning off is tightening
        assertFalse(isLooserRestrictions(empty, disallowed))
        assertFalse(isLooserRestrictions(allowed, disallowed))
        assertFalse(isLooserRestrictions(disallowed, disallowed))

        // Turning on or removing when off is loosening
        assertTrue(isLooserRestrictions(disallowed, allowed))
        assertTrue(isLooserRestrictions(disallowed, empty))
        assertTrue(isLooserRestrictions(empty, allowed))
    }

    @Test
    fun `isLooserRestrictions handles URLBlocklist and ExtensionInstallBlocklist`() {
        val current = Bundle().apply {
            putStringArray("URLBlocklist", arrayOf("pornhub.com", "xvideos.com"))
            putStringArray("ExtensionInstallBlocklist", arrayOf("*"))
        }
        val loosenedUrl = Bundle(current).apply {
            putStringArray("URLBlocklist", arrayOf("pornhub.com"))
        }
        val tightenedUrl = Bundle(current).apply {
            putStringArray("URLBlocklist", arrayOf("pornhub.com", "xvideos.com", "gambling.com"))
        }
        val jsonEquivalentExt = Bundle(current).apply {
            putString("ExtensionInstallBlocklist", """["*"]""")
        }
        val invalidExt = Bundle(current).apply {
            putString("ExtensionInstallBlocklist", "not-a-json-array")
        }
        val removedExt = Bundle(current).apply {
            remove("ExtensionInstallBlocklist")
        }

        assertTrue(isLooserRestrictions(current, loosenedUrl))
        assertFalse(isLooserRestrictions(current, tightenedUrl))
        assertFalse(isLooserRestrictions(current, jsonEquivalentExt))
        assertTrue(isLooserRestrictions(current, invalidExt))
        assertTrue(isLooserRestrictions(current, removedExt))
    }

    @Test
    fun `isLooserRestrictions handles allowlist policies`() {
        val empty = Bundle()
        val oneAllowed = Bundle().apply {
            putStringArray("URLAllowlist", arrayOf("example.com"))
        }
        val twoAllowed = Bundle().apply {
            putStringArray("URLAllowlist", arrayOf("example.com", "other.com"))
        }
        val jsonAllowed = Bundle().apply {
            putString("URLAllowlist", """["example.com","other.com"]""")
        }

        // Adding allowlist or adding entries is loosening
        assertTrue(isLooserRestrictions(empty, oneAllowed))
        assertTrue(isLooserRestrictions(oneAllowed, twoAllowed))
        assertTrue(isLooserRestrictions(oneAllowed, jsonAllowed))

        // Removing entries or clearing allowlist is tightening
        assertFalse(isLooserRestrictions(twoAllowed, oneAllowed))
        assertFalse(isLooserRestrictions(oneAllowed, empty))
        assertFalse(isLooserRestrictions(twoAllowed, jsonAllowed))
    }

    @Test
    fun `isLooserRestrictions returns true if any single policy loosens alongside a tightening`() {
        val current = Bundle().apply {
            putStringArray("URLBlocklist", arrayOf("a.com"))
            putString("IncognitoModeAvailability", "1")
        }
        val mixed = Bundle().apply {
            putStringArray("URLBlocklist", arrayOf("a.com", "b.com")) // tightened
            putString("IncognitoModeAvailability", "0") // loosened
        }

        assertTrue(isLooserRestrictions(current, mixed))
    }
}
