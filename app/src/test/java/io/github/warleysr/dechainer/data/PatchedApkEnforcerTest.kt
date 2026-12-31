package io.github.warleysr.dechainer.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import androidx.test.core.app.ApplicationProvider
import io.github.warleysr.dechainer.utils.DexInspector
import io.github.warleysr.dechainer.utils.DexInspector.ApkVerificationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class PatchedApkEnforcerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(PatchedApkEnforcer.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun normalizeSourceInput_handlesRepoShorthandAndUrls() {
        assertEquals(
            "https://github.com/warleysr/reddit-nsfw-blocker",
            MorphePatchFetcher.normalizeSourceInput("warleysr/reddit-nsfw-blocker")
        )
        assertEquals(
            "https://github.com/warleysr/reddit-nsfw-blocker",
            MorphePatchFetcher.normalizeSourceInput("https://github.com/warleysr/reddit-nsfw-blocker/")
        )
        assertEquals(
            "warleysr" to "reddit-nsfw-blocker",
            MorphePatchFetcher.parseGitHubRepo("https://github.com/warleysr/reddit-nsfw-blocker")
        )
    }

    @Test
    fun parseBundleJson_and_parseGitHubReleaseJson_extractVersionAndUrl() {
        val bundle = MorphePatchFetcher.parseBundleJson(
            """{"version":"1.3.1","download_url":"https://example.com/patches-1.3.1.mpp"}"""
        )
        assertEquals("1.3.1" to "https://example.com/patches-1.3.1.mpp", bundle)

        val release = MorphePatchFetcher.parseGitHubReleaseJson(
            """{"tag_name":"v1.3.1","assets":[{"name":"patches-1.3.1.mpp","browser_download_url":"https://example.com/patches-1.3.1.mpp"}]}"""
        )
        assertEquals("1.3.1" to "https://example.com/patches-1.3.1.mpp", release)
    }

    @Test
    fun normalizeDomains_stripsSchemesAndPaths() {
        val domains = PatchedApkEnforcer.normalizeDomains("https://reddit.com/r/all, WWW.REDDIT.COM ; invalid")
        assertEquals(listOf("reddit.com", "www.reddit.com"), domains)
    }

    @Test
    fun rulesPersistence_roundTrip() {
        assertFalse(PatchedApkEnforcer.isEnabled(context))
        PatchedApkEnforcer.setEnabled(context, true)
        assertTrue(PatchedApkEnforcer.isEnabled(context))

        val rule = PatchedApkEnforcer.PatchedApkRule(
            id = "rule-1",
            name = "Reddit NSFW Blocker",
            targetDomains = listOf("reddit.com"),
            fallbackDexStrings = listOf("oauth.reddit.com"),
            sourceUrl = "https://github.com/warleysr/reddit-nsfw-blocker",
            extensionName = "nsfwblocker",
            requiredClassDescriptors = listOf(
                "Lio/github/warleysr/nsfwblocker/extension/BlockNsfwContentPatch;"
            ),
            acceptedVersions = listOf(
                PatchedApkEnforcer.PatchVersionFingerprint(
                    version = "1.3.1",
                    classFingerprints = mapOf(
                        "Lio/github/warleysr/nsfwblocker/extension/BlockNsfwContentPatch;" to "abc123"
                    )
                )
            ),
            lastSyncedAtMs = 12345L
        )
        PatchedApkEnforcer.addOrUpdateRule(context, rule)

        val loaded = PatchedApkEnforcer.getRules(context)
        assertEquals(1, loaded.size)
        assertEquals(rule, loaded.first())

        PatchedApkEnforcer.removeRule(context, "rule-1")
        assertTrue(PatchedApkEnforcer.getRules(context).isEmpty())
    }

    @Test
    fun findPackagesHandlingDomains_excludesGenericBrowsers() {
        val shadowPm = shadowOf(context.packageManager)

        fun registerHandler(pkg: String, host: String?) {
            val resolve = ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = pkg
                    name = "$pkg.MainActivity"
                }
            }
            @Suppress("DEPRECATION")
            if (host != null) {
                shadowPm.addResolveInfoForIntent(
                    Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://$host/")),
                    resolve
                )
            } else {
                shadowPm.addResolveInfoForIntent(
                    Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://canary-nonexistent-dechainer.invalid/")),
                    resolve
                )
                shadowPm.addResolveInfoForIntent(
                    Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://reddit.com/")),
                    resolve
                )
                shadowPm.addResolveInfoForIntent(
                    Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.reddit.com/")),
                    resolve
                )
            }
        }

        registerHandler("com.android.chrome", null)
        registerHandler("com.reddit.repackaged.clone", "www.reddit.com")

        val matched = PatchedApkEnforcer.findPackagesHandlingDomains(context, listOf("reddit.com"))
        assertTrue("com.reddit.repackaged.clone" in matched)
        assertFalse("com.android.chrome" in matched)
    }

    @Test
    fun dexInspector_verifiesCompliantTamperedAndDeadCodeApks() {
        val extClass = "Lio/github/warleysr/nsfwblocker/extension/BlockNsfwContentPatch;"
        val mpeDex = buildSyntheticDex(
            strings = listOf(extClass, "V", "getAccountOver18"),
            definedClassIdx = 0,
            methodClassIdx = 0,
            methodNameIdx = 2,
            insns = shortArrayOf(0x0012.toShort(), 0x000F.toShort()) // const/4 v0, 0; return v0
        )

        // Wrap into an .mpp ZIP and extract via MorphePatchFetcher.
        val mppBytes = buildZipBytes(mapOf("extensions/nsfwblocker.mpe" to mpeDex))
        val extracted = MorphePatchFetcher.extractExtensionsFromMpp(mppBytes)
        assertEquals(1, extracted.size)
        assertEquals("nsfwblocker", extracted.first().name)
        val expectedFingerprints = extracted.first().classFingerprints
        assertTrue(extClass in expectedFingerprints)

        // Same extension class with re-ordered string pool (simulating Morphe re-indexing during merge).
        val reindexedExtDex = buildSyntheticDex(
            strings = listOf("extra_unrelated_string", "V", "getAccountOver18", extClass),
            definedClassIdx = 3,
            methodClassIdx = 3,
            methodNameIdx = 2,
            insns = shortArrayOf(0x0012.toShort(), 0x000F.toShort())
        )
        assertEquals(
            expectedFingerprints[extClass],
            DexInspector.extractExtensionFingerprints(reindexedExtDex)[extClass]
        )

        // Caller DEX (classes.dex) referencing extClass->getAccountOver18 in method_ids.
        val callerDex = buildSyntheticDex(
            strings = listOf("Lcom/reddit/frontpage/Main;", extClass, "V", "getAccountOver18", "oauth.reddit.com"),
            definedClassIdx = 0,
            methodClassIdx = 1,
            methodNameIdx = 3,
            insns = shortArrayOf(0x000E.toShort()) // return-void
        )

        // 1. Compliant APK: callerDex (classes.dex) + reindexedExtDex (classes2.dex)
        val compliantApk = writeTempApk(
            mapOf("classes.dex" to callerDex, "classes2.dex" to reindexedExtDex)
        )
        try {
            val compliantRes = DexInspector.verifyApkMatchesAnyVersion(
                listOf(compliantApk),
                listOf("1.3.1" to expectedFingerprints)
            )
            assertEquals(ApkVerificationStatus.COMPLIANT, compliantRes.status)
            assertEquals("1.3.1", compliantRes.matchedVersion)
            assertTrue(DexInspector.apkContainsAnyDexString(listOf(compliantApk), listOf("oauth.reddit.com")))
        } finally {
            compliantApk.delete()
        }

        // 2. Dead-code APK: extension present & intact, but no other DEX or class calls it.
        val deadCodeApk = writeTempApk(mapOf("classes2.dex" to reindexedExtDex))
        try {
            val deadRes = DexInspector.verifyApkMatchesAnyVersion(
                listOf(deadCodeApk),
                listOf("1.3.1" to expectedFingerprints)
            )
            assertEquals(ApkVerificationStatus.NO_EXTERNAL_CALL_SITE, deadRes.status)
        } finally {
            deadCodeApk.delete()
        }

        // 3. Tampered APK: extension class exists & is called, but returns true (const/4 v0, 1) instead of false.
        val tamperedExtDex = buildSyntheticDex(
            strings = listOf(extClass, "V", "getAccountOver18"),
            definedClassIdx = 0,
            methodClassIdx = 0,
            methodNameIdx = 2,
            insns = shortArrayOf(0x1012.toShort(), 0x000F.toShort()) // const/4 v0, 1; return v0
        )
        assertNotEquals(
            expectedFingerprints[extClass],
            DexInspector.extractExtensionFingerprints(tamperedExtDex)[extClass]
        )
        val tamperedApk = writeTempApk(
            mapOf("classes.dex" to callerDex, "classes2.dex" to tamperedExtDex)
        )
        try {
            val tamperedRes = DexInspector.verifyApkMatchesAnyVersion(
                listOf(tamperedApk),
                listOf("1.3.1" to expectedFingerprints)
            )
            assertEquals(ApkVerificationStatus.BYTECODE_MISMATCH, tamperedRes.status)
        } finally {
            tamperedApk.delete()
        }

        // 4. Unpatched APK: only caller DEX without the extension class.
        val unpatchedApk = writeTempApk(mapOf("classes.dex" to callerDex))
        try {
            val unpatchedRes = DexInspector.verifyApkMatchesAnyVersion(
                listOf(unpatchedApk),
                listOf("1.3.1" to expectedFingerprints)
            )
            assertEquals(ApkVerificationStatus.MISSING_EXTENSION, unpatchedRes.status)
        } finally {
            unpatchedApk.delete()
        }
    }

    @Test
    fun dexInspector_sharedMpeRequiresCallSiteForEachSelectedPatch() {
        val patchA = "Lapp/morphe/extension/reddit/HideAdsPatch;"
        val patchB = "Lapp/morphe/extension/reddit/BlockNsfwPatch;"
        val sharedMpe = buildSyntheticMultiClassDex(
            strings = listOf(patchA, patchB, "V", "runA", "runB"),
            classDefs = listOf(
                Triple(0, 0, 3), // patchA defines runA
                Triple(1, 1, 4)  // patchB defines runB
            ),
            insns = shortArrayOf(0x0012.toShort(), 0x000F.toShort())
        )

        val allFp = DexInspector.extractExtensionFingerprints(sharedMpe)
        assertEquals(2, allFp.size)

        // Caller DEX that ONLY hooks patchA (patchB is present in sharedMpe as dead code).
        val callerOnlyA = buildSyntheticDex(
            strings = listOf("Lcom/reddit/frontpage/Main;", patchA, "V", "runA"),
            definedClassIdx = 0,
            methodClassIdx = 1,
            methodNameIdx = 3,
            insns = shortArrayOf(0x000E.toShort())
        )
        // Caller DEX that hooks patchB.
        val callerOnlyB = buildSyntheticDex(
            strings = listOf("Lcom/reddit/frontpage/Feed;", patchB, "V", "runB"),
            definedClassIdx = 0,
            methodClassIdx = 1,
            methodNameIdx = 3,
            insns = shortArrayOf(0x000E.toShort())
        )

        // APK has sharedMpe + callerOnlyA (patchA applied, patchB NOT applied).
        val apkOnlyA = writeTempApk(mapOf("classes.dex" to callerOnlyA, "classes2.dex" to sharedMpe))
        try {
            // Requiring BOTH patchA and patchB must fail because patchB has no call site.
            val bothRes = DexInspector.verifyApkMatchesAnyVersion(
                listOf(apkOnlyA),
                listOf("1.0" to allFp)
            )
            assertEquals(ApkVerificationStatus.NO_EXTERNAL_CALL_SITE, bothRes.status)

            // Requiring ONLY patchA must succeed.
            val onlyARes = DexInspector.verifyApkMatchesAnyVersion(
                listOf(apkOnlyA),
                listOf("1.0" to mapOf(patchA to allFp.getValue(patchA)))
            )
            assertEquals(ApkVerificationStatus.COMPLIANT, onlyARes.status)
        } finally {
            apkOnlyA.delete()
        }

        // APK has sharedMpe + callerOnlyA + callerOnlyB (both applied).
        val apkBoth = writeTempApk(
            mapOf(
                "classes.dex" to callerOnlyA,
                "classes2.dex" to callerOnlyB,
                "classes3.dex" to sharedMpe
            )
        )
        try {
            val bothRes = DexInspector.verifyApkMatchesAnyVersion(
                listOf(apkBoth),
                listOf("1.0" to allFp)
            )
            assertEquals(ApkVerificationStatus.COMPLIANT, bothRes.status)
        } finally {
            apkBoth.delete()
        }
    }

    @Test
    fun fetchedBundle_filtersNonPatchClassesAndListsInlinePatches() {
        val bundle = MorphePatchFetcher.FetchedBundle(
            normalizedSourceUrl = "https://github.com/warleysr/reddit-nsfw-blocker",
            bundleVersion = "1.3.1",
            downloadUrl = "https://example.com/patches-1.3.1.mpp",
            extensions = listOf(
                MorphePatchFetcher.ExtractedExtension(
                    name = "nsfwblocker",
                    entryPath = "extensions/nsfwblocker.mpe",
                    classFingerprints = mapOf(
                        "Lio/github/warleysr/nsfwblocker/extension/BlockNsfwContentPatch;" to "fp1",
                        "Lio/github/warleysr/nsfwblocker/extension/BlockNsfwContentPatch\$\$ExternalSyntheticLambda0;" to "fp2",
                        "Lio/github/warleysr/nsfwblocker/extension/R;" to "fp3",
                        "Lio/github/warleysr/nsfwblocker/extension/BuildConfig;" to "fp4",
                        "Lkotlin/coroutines/CoroutineContext;" to "fp5",
                        "Lkotlin/coroutines/EmptyCoroutineContext;" to "fp6"
                    )
                )
            ),
            declaredPatchClasses = listOf(
                "io.github.warleysr.nsfwblocker.patches.BlockNsfwContentPatchKt",
                "io.github.warleysr.nsfwblocker.patches.RemoveDownloadOptionPatchKt",
                "app.morphe.patches.all.misc.resources.ResourceMappingPatchKt"
            )
        )

        val selectable = bundle.listSelectablePatchClasses()
        assertEquals(1, selectable.size)
        assertEquals("BlockNsfwContentPatch", selectable.first().displayName)

        val allItems = bundle.listAllBundlePatches()
        assertEquals(2, allItems.size)
        assertEquals("BlockNsfwContentPatch", allItems[0].displayName)
        assertTrue(allItems[0].verifiable)
        assertEquals("RemoveDownloadOptionPatch", allItems[1].displayName)
        assertFalse(allItems[1].verifiable)
    }

    @Test
    fun fetchedBundle_groupsMultipleTargetAppsAndFiltersPatches() {
        val redditApp = io.github.warleysr.dechainer.utils.MppMetadataReader.CompatibleApp("Reddit", "com.reddit.frontpage")
        val youtubeApp = io.github.warleysr.dechainer.utils.MppMetadataReader.CompatibleApp("YouTube", "com.google.android.youtube")
        val bundle = MorphePatchFetcher.FetchedBundle(
            normalizedSourceUrl = "https://github.com/MorpheApp/morphe-patches",
            bundleVersion = "2.8.0",
            downloadUrl = "https://example.com/patches-2.8.0.mpp",
            extensions = listOf(
                MorphePatchFetcher.ExtractedExtension(
                    name = "reddit",
                    entryPath = "extensions/reddit.mpe",
                    classFingerprints = mapOf("Lapp/morphe/extension/reddit/HideAdsPatch;" to "fpR")
                ),
                MorphePatchFetcher.ExtractedExtension(
                    name = "youtube",
                    entryPath = "extensions/youtube.mpe",
                    classFingerprints = mapOf("Lapp/morphe/extension/youtube/HideShortsPatch;" to "fpY")
                )
            ),
            patchMetadata = listOf(
                io.github.warleysr.dechainer.utils.MppMetadataReader.PatchClassMetadata(
                    fqcn = "app.morphe.patches.reddit.HideAdsPatchKt",
                    name = "Hide ads",
                    description = "Hides promoted posts.",
                    compatibleApps = listOf(redditApp),
                    referencedExtensionDescriptors = setOf("Lapp/morphe/extension/reddit/HideAdsPatch;")
                ),
                io.github.warleysr.dechainer.utils.MppMetadataReader.PatchClassMetadata(
                    fqcn = "app.morphe.patches.youtube.HideShortsPatchKt",
                    name = "Hide Shorts",
                    description = "Hides Shorts components.",
                    compatibleApps = listOf(youtubeApp),
                    referencedExtensionDescriptors = setOf("Lapp/morphe/extension/youtube/HideShortsPatch;")
                )
            )
        )

        val apps = bundle.listTargetApps()
        assertEquals(2, apps.size)
        val redditPatches = bundle.listPatchesForApp("com.reddit.frontpage")
        assertEquals(1, redditPatches.size)
        assertEquals("Hide ads", redditPatches.first().displayName)
        assertEquals("Hides promoted posts.", redditPatches.first().description)
        assertTrue(redditPatches.first().verifiable)
    }

    @Test
    fun realRedditNsfwBlockerMpp_extractsExactNamesDescriptionsAndRedditApp() {
        val mppFile = File("C:\\Users\\safe\\.gemini\\antigravity\\brain\\a00d675b-b5c1-44c2-b706-37c758a7433b\\scratch\\patches-1.3.1.mpp")
        org.junit.Assume.assumeTrue("Local scratch .mpp not present", mppFile.isFile)

        val inspected = MorphePatchFetcher.inspectMppContents(mppFile.readBytes())
        val bundle = MorphePatchFetcher.FetchedBundle(
            normalizedSourceUrl = "https://github.com/warleysr/reddit-nsfw-blocker",
            bundleVersion = "1.3.1",
            downloadUrl = "https://example.com/patches-1.3.1.mpp",
            extensions = inspected.extensions,
            declaredPatchClasses = inspected.declaredPatchClasses,
            patchMetadata = inspected.patchMetadata
        )

        val apps = bundle.listTargetApps()
        assertEquals(1, apps.size)
        assertEquals("com.reddit.frontpage", apps.first().app.packageName)
        assertEquals("Reddit", apps.first().app.name)

        val patches = bundle.listPatchesForApp("com.reddit.frontpage")
        assertEquals(2, patches.size)
        val nsfw = patches.first { it.displayName == "Block NSFW content" }
        assertTrue(nsfw.verifiable)
        assertTrue(nsfw.description!!.contains("Hides NSFW posts"))
        val removeDl = patches.first { it.displayName == "Remove download option" }
        assertFalse(removeDl.verifiable)
        assertTrue(removeDl.description!!.contains("Removes all image and video download buttons"))
    }

    /**
     * Constructs a minimal DEX defining multiple classes, where each entry in [classDefs] is
     * `(definedClassStringIdx, methodClassStringIdx, methodNameStringIdx)`.
     */
    private fun buildSyntheticMultiClassDex(
        strings: List<String>,
        classDefs: List<Triple<Int, Int, Int>>,
        insns: ShortArray
    ): ByteArray {
        val headerSize = 112
        val stringIdsOff = headerSize
        val stringIdsSize = strings.size
        val typeIdsOff = stringIdsOff + stringIdsSize * 4
        val typeIdsSize = strings.size
        val protoIdsOff = typeIdsOff + typeIdsSize * 4
        val protoIdsSize = 1
        val fieldIdsOff = protoIdsOff + protoIdsSize * 12
        val fieldIdsSize = 0
        val methodIdsOff = fieldIdsOff
        val methodIdsSize = classDefs.size
        val classDefsOff = methodIdsOff + methodIdsSize * 8
        val classDefsSize = classDefs.size
        val dataStart = classDefsOff + classDefsSize * 32

        val data = ByteArrayOutputStream()
        fun align4() {
            while ((dataStart + data.size()) % 4 != 0) data.write(0)
        }
        fun writeUleb128(v: Int) {
            var value = v
            do {
                var b = value and 0x7F
                value = value ushr 7
                if (value != 0) b = b or 0x80
                data.write(b)
            } while (value != 0)
        }

        val stringDataOffsets = IntArray(strings.size)
        for (i in strings.indices) {
            stringDataOffsets[i] = dataStart + data.size()
            val s = strings[i]
            writeUleb128(s.length)
            data.write(s.toByteArray(Charsets.UTF_8))
            data.write(0)
        }

        align4()
        val codeOff = dataStart + data.size()
        val codeHeader = ByteBuffer.allocate(16 + insns.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        codeHeader.putShort(2)
        codeHeader.putShort(1)
        codeHeader.putShort(0)
        codeHeader.putShort(0)
        codeHeader.putInt(0)
        codeHeader.putInt(insns.size)
        for (u in insns) codeHeader.putShort(u)
        data.write(codeHeader.array())

        val classDataOffsets = IntArray(classDefs.size)
        for (i in classDefs.indices) {
            classDataOffsets[i] = dataStart + data.size()
            writeUleb128(0)
            writeUleb128(0)
            writeUleb128(1)
            writeUleb128(0)
            writeUleb128(i) // method_idx_diff = i
            writeUleb128(0x0009)
            writeUleb128(codeOff)
        }

        val totalSize = dataStart + data.size()
        val out = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        out.put("dex\n039\u0000".toByteArray(Charsets.US_ASCII))
        out.putInt(32, totalSize)
        out.putInt(36, headerSize)
        out.putInt(40, 0x12345678)
        out.putInt(56, stringIdsSize)
        out.putInt(60, stringIdsOff)
        out.putInt(64, typeIdsSize)
        out.putInt(68, typeIdsOff)
        out.putInt(72, protoIdsSize)
        out.putInt(76, protoIdsOff)
        out.putInt(80, fieldIdsSize)
        out.putInt(84, fieldIdsOff)
        out.putInt(88, methodIdsSize)
        out.putInt(92, methodIdsOff)
        out.putInt(96, classDefsSize)
        out.putInt(100, classDefsOff)

        for (i in strings.indices) out.putInt(stringIdsOff + i * 4, stringDataOffsets[i])
        for (i in strings.indices) out.putInt(typeIdsOff + i * 4, i)

        val voidIdx = strings.indexOf("V").coerceAtLeast(0)
        out.putInt(protoIdsOff, voidIdx)
        out.putInt(protoIdsOff + 4, voidIdx)
        out.putInt(protoIdsOff + 8, 0)

        for (i in classDefs.indices) {
            val (defCls, mCls, mName) = classDefs[i]
            out.putShort(methodIdsOff + i * 8, mCls.toShort())
            out.putShort(methodIdsOff + i * 8 + 2, 0)
            out.putInt(methodIdsOff + i * 8 + 4, mName)

            out.putInt(classDefsOff + i * 32, defCls)
            out.putInt(classDefsOff + i * 32 + 24, classDataOffsets[i])
        }

        out.position(dataStart)
        out.put(data.toByteArray())
        return out.array()
    }

    private fun writeTempApk(entries: Map<String, ByteArray>): File {
        val file = File.createTempFile("test_patched_", ".apk")
        FileOutputStream(file).use { fos ->
            fos.write(buildZipBytes(entries))
        }
        return file
    }

    private fun buildZipBytes(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    /**
     * Constructs a minimal, valid little-endian DEX binary with a single class definition,
     * a single method reference in `method_ids`, and one encoded direct method with [insns].
     */
    private fun buildSyntheticDex(
        strings: List<String>,
        definedClassIdx: Int,
        methodClassIdx: Int,
        methodNameIdx: Int,
        insns: ShortArray
    ): ByteArray {
        val headerSize = 112
        val stringIdsOff = headerSize
        val stringIdsSize = strings.size
        val typeIdsOff = stringIdsOff + stringIdsSize * 4
        val typeIdsSize = strings.size
        val protoIdsOff = typeIdsOff + typeIdsSize * 4
        val protoIdsSize = 1
        val fieldIdsOff = protoIdsOff + protoIdsSize * 12
        val fieldIdsSize = 0
        val methodIdsOff = fieldIdsOff
        val methodIdsSize = 1
        val classDefsOff = methodIdsOff + methodIdsSize * 8
        val classDefsSize = 1
        val dataStart = classDefsOff + classDefsSize * 32

        val data = ByteArrayOutputStream()
        fun align4() {
            while ((dataStart + data.size()) % 4 != 0) data.write(0)
        }
        fun writeUleb128(v: Int) {
            var value = v
            do {
                var b = value and 0x7F
                value = value ushr 7
                if (value != 0) b = b or 0x80
                data.write(b)
            } while (value != 0)
        }

        // Write string_data_items.
        val stringDataOffsets = IntArray(strings.size)
        for (i in strings.indices) {
            stringDataOffsets[i] = dataStart + data.size()
            val s = strings[i]
            writeUleb128(s.length)
            data.write(s.toByteArray(Charsets.UTF_8))
            data.write(0)
        }

        // Write code_item (4-byte aligned).
        align4()
        val codeOff = dataStart + data.size()
        val codeHeader = ByteBuffer.allocate(16 + insns.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        codeHeader.putShort(2) // registers_size
        codeHeader.putShort(1) // ins_size
        codeHeader.putShort(0) // outs_size
        codeHeader.putShort(0) // tries_size
        codeHeader.putInt(0)   // debug_info_off
        codeHeader.putInt(insns.size) // insns_size
        for (u in insns) codeHeader.putShort(u)
        data.write(codeHeader.array())

        // Write class_data_item (0 static fields, 0 instance fields, 1 direct method, 0 virtual methods).
        val classDataOff = dataStart + data.size()
        writeUleb128(0) // static_fields_size
        writeUleb128(0) // instance_fields_size
        writeUleb128(1) // direct_methods_size
        writeUleb128(0) // virtual_methods_size
        writeUleb128(0) // method_idx_diff = 0
        writeUleb128(0x0009) // PUBLIC | STATIC
        writeUleb128(codeOff)

        val totalSize = dataStart + data.size()
        val out = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)

        // Header
        out.put("dex\n039\u0000".toByteArray(Charsets.US_ASCII))
        out.putInt(32, totalSize)
        out.putInt(36, headerSize)
        out.putInt(40, 0x12345678)
        out.putInt(56, stringIdsSize)
        out.putInt(60, stringIdsOff)
        out.putInt(64, typeIdsSize)
        out.putInt(68, typeIdsOff)
        out.putInt(72, protoIdsSize)
        out.putInt(76, protoIdsOff)
        out.putInt(80, fieldIdsSize)
        out.putInt(84, fieldIdsOff)
        out.putInt(88, methodIdsSize)
        out.putInt(92, methodIdsOff)
        out.putInt(96, classDefsSize)
        out.putInt(100, classDefsOff)

        // string_ids
        for (i in strings.indices) {
            out.putInt(stringIdsOff + i * 4, stringDataOffsets[i])
        }
        // type_ids (1:1 with strings for simplicity)
        for (i in strings.indices) {
            out.putInt(typeIdsOff + i * 4, i)
        }
        // proto_id 0: ()V
        val voidIdx = strings.indexOf("V").coerceAtLeast(0)
        out.putInt(protoIdsOff, voidIdx)
        out.putInt(protoIdsOff + 4, voidIdx)
        out.putInt(protoIdsOff + 8, 0)
        // method_id 0
        out.putShort(methodIdsOff, methodClassIdx.toShort())
        out.putShort(methodIdsOff + 2, 0)
        out.putInt(methodIdsOff + 4, methodNameIdx)
        // class_def 0
        out.putInt(classDefsOff, definedClassIdx)
        out.putInt(classDefsOff + 24, classDataOff)

        // data section
        out.position(dataStart)
        out.put(data.toByteArray())
        return out.array()
    }
}
