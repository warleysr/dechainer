package io.github.warleysr.dechainer.utils

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * Lightweight, zero-dependency Android DEX header and bytecode inspector.
 *
 * Used by [io.github.warleysr.dechainer.data.PatchedApkEnforcer] to:
 * 1. Extract canonical, index-independent bytecode fingerprints from Morphe `.mpe` extension DEX files.
 * 2. Verify that an installed APK defines those exact extension classes with matching canonical
 *    bytecode and actually invokes them from outside the extension (call-site check).
 * 3. Check optional fallback DEX string markers (e.g. `oauth.reddit.com`) when deep links are stripped.
 */
object DexInspector {

    private const val DEX_MAGIC_PREFIX = "dex\n"

    data class MethodRef(
        val classDescriptor: String,
        val name: String,
        val protoSignature: String
    )

    data class FieldRef(
        val classDescriptor: String,
        val name: String,
        val typeDescriptor: String
    )

    data class EncodedMethodInfo(
        val methodIdx: Int,
        val accessFlags: Int,
        val codeOffset: Int
    )

    data class ClassDefInfo(
        val classDescriptor: String,
        val classDataOffset: Int
    )

    class DexFile(private val bytes: ByteArray) {
        private val buf: ByteBuffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        val stringIdsSize: Int
        val stringIdsOff: Int
        val typeIdsSize: Int
        val typeIdsOff: Int
        val protoIdsSize: Int
        val protoIdsOff: Int
        val fieldIdsSize: Int
        val fieldIdsOff: Int
        val methodIdsSize: Int
        val methodIdsOff: Int
        val classDefsSize: Int
        val classDefsOff: Int

        private val stringCache = arrayOfNulls<String>(0)
        private val strings: Array<String?>
        private val types: Array<String?>
        private val protos: Array<String?>
        private val fields: Array<FieldRef?>
        private val methods: Array<MethodRef?>

        init {
            require(isValidDex(bytes)) { "Not a valid DEX file" }
            stringIdsSize = buf.getInt(56)
            stringIdsOff = buf.getInt(60)
            typeIdsSize = buf.getInt(64)
            typeIdsOff = buf.getInt(68)
            protoIdsSize = buf.getInt(72)
            protoIdsOff = buf.getInt(76)
            fieldIdsSize = buf.getInt(80)
            fieldIdsOff = buf.getInt(84)
            methodIdsSize = buf.getInt(88)
            methodIdsOff = buf.getInt(92)
            classDefsSize = buf.getInt(96)
            classDefsOff = buf.getInt(100)

            strings = arrayOfNulls(stringIdsSize.coerceAtLeast(0))
            types = arrayOfNulls(typeIdsSize.coerceAtLeast(0))
            protos = arrayOfNulls(protoIdsSize.coerceAtLeast(0))
            fields = arrayOfNulls(fieldIdsSize.coerceAtLeast(0))
            methods = arrayOfNulls(methodIdsSize.coerceAtLeast(0))
        }

        fun getString(idx: Int): String {
            if (idx !in strings.indices) return ""
            strings[idx]?.let { return it }
            val dataOff = buf.getInt(stringIdsOff + idx * 4)
            val decoded = readMutf8At(dataOff)
            strings[idx] = decoded
            return decoded
        }

        fun getType(idx: Int): String {
            if (idx !in types.indices) return ""
            types[idx]?.let { return it }
            val descIdx = buf.getInt(typeIdsOff + idx * 4)
            val resolved = getString(descIdx)
            types[idx] = resolved
            return resolved
        }

        fun getProto(idx: Int): String {
            if (idx !in protos.indices) return ""
            protos[idx]?.let { return it }
            val base = protoIdsOff + idx * 12
            val shortyIdx = buf.getInt(base)
            val returnTypeIdx = buf.getInt(base + 4)
            val paramsOff = buf.getInt(base + 8)
            val sb = StringBuilder()
            sb.append('(')
            if (paramsOff != 0 && paramsOff + 4 <= bytes.size) {
                val count = buf.getInt(paramsOff)
                for (i in 0 until count) {
                    val typeIdx = buf.getShort(paramsOff + 4 + i * 2).toInt() and 0xFFFF
                    sb.append(getType(typeIdx))
                }
            }
            sb.append(')')
            sb.append(getType(returnTypeIdx))
            val resolved = if (sb.isEmpty()) getString(shortyIdx) else sb.toString()
            protos[idx] = resolved
            return resolved
        }

        fun getField(idx: Int): FieldRef {
            if (idx !in fields.indices) return FieldRef("", "", "")
            fields[idx]?.let { return it }
            val base = fieldIdsOff + idx * 8
            val classIdx = buf.getShort(base).toInt() and 0xFFFF
            val typeIdx = buf.getShort(base + 2).toInt() and 0xFFFF
            val nameIdx = buf.getInt(base + 4)
            val resolved = FieldRef(getType(classIdx), getString(nameIdx), getType(typeIdx))
            fields[idx] = resolved
            return resolved
        }

        fun getMethod(idx: Int): MethodRef {
            if (idx !in methods.indices) return MethodRef("", "", "")
            methods[idx]?.let { return it }
            val base = methodIdsOff + idx * 8
            val classIdx = buf.getShort(base).toInt() and 0xFFFF
            val protoIdx = buf.getShort(base + 2).toInt() and 0xFFFF
            val nameIdx = buf.getInt(base + 4)
            val resolved = MethodRef(getType(classIdx), getString(nameIdx), getProto(protoIdx))
            methods[idx] = resolved
            return resolved
        }

        fun getDefinedClasses(): List<ClassDefInfo> {
            val result = ArrayList<ClassDefInfo>(classDefsSize)
            for (i in 0 until classDefsSize) {
                val base = classDefsOff + i * 32
                val classIdx = buf.getInt(base)
                val classDataOff = buf.getInt(base + 24)
                result.add(ClassDefInfo(getType(classIdx), classDataOff))
            }
            return result
        }

        fun findClassDef(classDescriptor: String): ClassDefInfo? {
            for (i in 0 until classDefsSize) {
                val base = classDefsOff + i * 32
                val classIdx = buf.getInt(base)
                if (getType(classIdx) == classDescriptor) {
                    val classDataOff = buf.getInt(base + 24)
                    return ClassDefInfo(classDescriptor, classDataOff)
                }
            }
            return null
        }

        fun containsString(needle: String): Boolean {
            for (i in 0 until stringIdsSize) {
                if (getString(i).contains(needle, ignoreCase = true)) return true
            }
            return false
        }

        fun referencesClassInMethodIds(targetClassDescriptor: String): Boolean {
            var targetTypeIdx = -1
            for (i in 0 until typeIdsSize) {
                if (getType(i) == targetClassDescriptor) {
                    targetTypeIdx = i
                    break
                }
            }
            if (targetTypeIdx < 0) return false

            for (i in 0 until methodIdsSize) {
                val classIdx = buf.getShort(methodIdsOff + i * 8).toInt() and 0xFFFF
                if (classIdx == targetTypeIdx) return true
            }
            return false
        }

        fun referencesAnyClassInMethodIds(targetClassDescriptors: Set<String>): Boolean {
            if (targetClassDescriptors.isEmpty()) return false
            // Resolve matching type indices once so scanning method_ids is pure integer comparison.
            val targetTypeIndices = HashSet<Int>()
            for (i in 0 until typeIdsSize) {
                if (getType(i) in targetClassDescriptors) {
                    targetTypeIndices.add(i)
                }
            }
            if (targetTypeIndices.isEmpty()) return false

            for (i in 0 until methodIdsSize) {
                val classIdx = buf.getShort(methodIdsOff + i * 8).toInt() and 0xFFFF
                if (classIdx in targetTypeIndices) return true
            }
            return false
        }

        fun readClassMethods(classDataOffset: Int): List<EncodedMethodInfo> {
            if (classDataOffset <= 0 || classDataOffset >= bytes.size) return emptyList()
            val cursor = IntArray(1) { classDataOffset }
            val staticFieldsSize = readUleb128(cursor)
            val instanceFieldsSize = readUleb128(cursor)
            val directMethodsSize = readUleb128(cursor)
            val virtualMethodsSize = readUleb128(cursor)

            // Skip static & instance fields (2 ULEB128 values each).
            repeat(staticFieldsSize + instanceFieldsSize) {
                readUleb128(cursor)
                readUleb128(cursor)
            }

            val result = ArrayList<EncodedMethodInfo>(directMethodsSize + virtualMethodsSize)
            var methodIdx = 0
            repeat(directMethodsSize) {
                methodIdx += readUleb128(cursor)
                val accessFlags = readUleb128(cursor)
                val codeOff = readUleb128(cursor)
                result.add(EncodedMethodInfo(methodIdx, accessFlags, codeOff))
            }
            methodIdx = 0
            repeat(virtualMethodsSize) {
                methodIdx += readUleb128(cursor)
                val accessFlags = readUleb128(cursor)
                val codeOff = readUleb128(cursor)
                result.add(EncodedMethodInfo(methodIdx, accessFlags, codeOff))
            }
            return result
        }

        /**
         * Computes a deterministic, DEX-index-independent SHA-256 fingerprint for a class.
         *
         * Because Morphe re-indexes string/type/field/method tables when merging an `.mpe` DEX
         * into a target APK's `classes*.dex`, raw instruction words differ between the `.mpe`
         * and the patched APK. Normalizing every Dalvik reference operand to its symbolic name
         * makes the fingerprint identical across both files and across target app updates, while
         * immediately breaking if any method logic is altered or stubbed out.
         */
        fun computeCanonicalClassFingerprint(classDef: ClassDefInfo): String {
            val md = MessageDigest.getInstance("SHA-256")
            md.updateString("class:${classDef.classDescriptor}\n")

            val classMethods = readClassMethods(classDef.classDataOffset)
                .map { info -> info to getMethod(info.methodIdx) }
                .sortedWith(compareBy({ it.second.name }, { it.second.protoSignature }))

            for ((info, ref) in classMethods) {
                md.updateString("m:${ref.name}${ref.protoSignature}:flags=${info.accessFlags}\n")
                if (info.codeOffset > 0 && info.codeOffset + 16 <= bytes.size) {
                    hashCanonicalCodeItem(md, info.codeOffset)
                } else {
                    md.updateString("nocode\n")
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        /**
         * Checks whether any class *not* in [excludedClasses] defined in this DEX invokes any
         * method belonging to [targetClasses]. Used as a fallback when a patch's extension is
         * merged into the same DEX as the hooked target class.
         */
        fun hasCallSiteOutsideClasses(
            targetClasses: Set<String>,
            excludedClasses: Set<String>
        ): Boolean {
            val targetMethodIndices = HashSet<Int>()
            for (i in 0 until methodIdsSize) {
                val classIdx = buf.getShort(methodIdsOff + i * 8).toInt() and 0xFFFF
                if (getType(classIdx) in targetClasses) {
                    targetMethodIndices.add(i)
                }
            }
            if (targetMethodIndices.isEmpty()) return false

            for (i in 0 until classDefsSize) {
                val base = classDefsOff + i * 32
                val classIdx = buf.getInt(base)
                val desc = getType(classIdx)
                if (desc in excludedClasses) continue
                val classDataOff = buf.getInt(base + 24)
                if (classDataOff <= 0) continue

                for (method in readClassMethods(classDataOff)) {
                    if (method.codeOffset <= 0) continue
                    if (codeItemInvokesAny(method.codeOffset, targetMethodIndices)) {
                        return true
                    }
                }
            }
            return false
        }

        private fun codeItemInvokesAny(codeOffset: Int, targetMethodIndices: Set<Int>): Boolean {
            if (codeOffset + 16 > bytes.size) return false
            val insnsSize = buf.getInt(codeOffset + 12)
            if (insnsSize <= 0) return false
            val insnsStart = codeOffset + 16
            if (insnsStart + insnsSize * 2 > bytes.size) return false

            var pc = 0
            while (pc < insnsSize) {
                val unit0 = buf.getShort(insnsStart + pc * 2).toInt() and 0xFFFF
                val opcode = unit0 and 0xFF
                val width = instructionWidth(insnsStart, pc, insnsSize, unit0, opcode)
                if (width <= 0 || pc + width > insnsSize) break

                if (refKindForOpcode(opcode) == RefKind.METHOD && width >= 3) {
                    val methodIdx = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                    if (methodIdx in targetMethodIndices) return true
                }
                pc += width
            }
            return false
        }

        private fun hashCanonicalCodeItem(md: MessageDigest, codeOffset: Int) {
            val registersSize = buf.getShort(codeOffset).toInt() and 0xFFFF
            val insSize = buf.getShort(codeOffset + 2).toInt() and 0xFFFF
            val outsSize = buf.getShort(codeOffset + 4).toInt() and 0xFFFF
            val triesSize = buf.getShort(codeOffset + 6).toInt() and 0xFFFF
            val insnsSize = buf.getInt(codeOffset + 12)
            md.updateString("code:$registersSize,$insSize,$outsSize,$triesSize,$insnsSize\n")

            if (insnsSize <= 0) return
            val insnsStart = codeOffset + 16
            if (insnsStart + insnsSize * 2 > bytes.size) return

            var pc = 0
            while (pc < insnsSize) {
                val unit0 = buf.getShort(insnsStart + pc * 2).toInt() and 0xFFFF
                val opcode = unit0 and 0xFF
                val width = instructionWidth(insnsStart, pc, insnsSize, unit0, opcode)
                if (width <= 0 || pc + width > insnsSize) break

                val refKind = refKindForOpcode(opcode)
                md.updateShort(unit0)
                when (refKind) {
                    RefKind.NONE -> {
                        for (k in 1 until width) {
                            md.updateShort(buf.getShort(insnsStart + (pc + k) * 2).toInt() and 0xFFFF)
                        }
                    }
                    RefKind.STRING_16 -> {
                        val idx = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                        md.updateString("S:${getString(idx)}\u0000")
                    }
                    RefKind.STRING_32 -> {
                        val lo = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                        val hi = buf.getShort(insnsStart + (pc + 2) * 2).toInt() and 0xFFFF
                        val idx = lo or (hi shl 16)
                        md.updateString("S:${getString(idx)}\u0000")
                    }
                    RefKind.TYPE -> {
                        val idx = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                        md.updateString("T:${getType(idx)}\u0000")
                        for (k in 2 until width) {
                            md.updateShort(buf.getShort(insnsStart + (pc + k) * 2).toInt() and 0xFFFF)
                        }
                    }
                    RefKind.FIELD -> {
                        val idx = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                        val f = getField(idx)
                        md.updateString("F:${f.classDescriptor}->${f.name}:${f.typeDescriptor}\u0000")
                        for (k in 2 until width) {
                            md.updateShort(buf.getShort(insnsStart + (pc + k) * 2).toInt() and 0xFFFF)
                        }
                    }
                    RefKind.METHOD -> {
                        val idx = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                        val m = getMethod(idx)
                        md.updateString("M:${m.classDescriptor}->${m.name}${m.protoSignature}\u0000")
                        for (k in 2 until width) {
                            md.updateShort(buf.getShort(insnsStart + (pc + k) * 2).toInt() and 0xFFFF)
                        }
                    }
                    RefKind.METHOD_AND_PROTO -> {
                        // invoke-polymorphic / invoke-polymorphic/range (4 units: op, method@BBBB, regs, proto@HHHH)
                        val methodIdx = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                        val m = getMethod(methodIdx)
                        md.updateString("M:${m.classDescriptor}->${m.name}${m.protoSignature}\u0000")
                        md.updateShort(buf.getShort(insnsStart + (pc + 2) * 2).toInt() and 0xFFFF)
                        val protoIdx = buf.getShort(insnsStart + (pc + 3) * 2).toInt() and 0xFFFF
                        md.updateString("P:${getProto(protoIdx)}\u0000")
                    }
                }
                pc += width
            }
        }

        private fun instructionWidth(
            insnsStart: Int,
            pc: Int,
            insnsSize: Int,
            unit0: Int,
            opcode: Int
        ): Int {
            // Handle pseudo-instruction payloads encoded with opcode 0x00 (nop).
            if (opcode == 0x00) {
                return when (unit0) {
                    0x0100 -> { // packed-switch-payload
                        if (pc + 1 >= insnsSize) return 1
                        val size = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                        (size * 2) + 4
                    }
                    0x0200 -> { // sparse-switch-payload
                        if (pc + 1 >= insnsSize) return 1
                        val size = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                        (size * 4) + 2
                    }
                    0x0300 -> { // fill-array-data-payload
                        if (pc + 3 >= insnsSize) return 1
                        val elemWidth = buf.getShort(insnsStart + (pc + 1) * 2).toInt() and 0xFFFF
                        val lo = buf.getShort(insnsStart + (pc + 2) * 2).toInt() and 0xFFFF
                        val hi = buf.getShort(insnsStart + (pc + 3) * 2).toInt() and 0xFFFF
                        val count = lo or (hi shl 16)
                        ((count * elemWidth + 1) / 2) + 4
                    }
                    else -> 1
                }
            }
            return OPCODE_WIDTHS[opcode]
        }

        private fun readUleb128(cursor: IntArray): Int {
            var result = 0
            var shift = 0
            var pos = cursor[0]
            while (pos < bytes.size) {
                val b = bytes[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F) shl shift)
                if ((b and 0x80) == 0) break
                shift += 7
            }
            cursor[0] = pos
            return result
        }

        private fun readMutf8At(offset: Int): String {
            if (offset < 0 || offset >= bytes.size) return ""
            val cursor = IntArray(1) { offset }
            val utf16Len = readUleb128(cursor)
            var pos = cursor[0]
            val out = CharArray(utf16Len.coerceAtLeast(0))
            var outIdx = 0
            while (pos < bytes.size && outIdx < out.size) {
                val a = bytes[pos++].toInt() and 0xFF
                if (a == 0) break
                when {
                    a < 0x80 -> out[outIdx++] = a.toChar()
                    (a and 0xE0) == 0xC0 -> {
                        if (pos >= bytes.size) break
                        val b = bytes[pos++].toInt() and 0xFF
                        out[outIdx++] = (((a and 0x1F) shl 6) or (b and 0x3F)).toChar()
                    }
                    (a and 0xF0) == 0xE0 -> {
                        if (pos + 1 >= bytes.size) break
                        val b = bytes[pos++].toInt() and 0xFF
                        val c = bytes[pos++].toInt() and 0xFF
                        out[outIdx++] = (((a and 0x0F) shl 12) or ((b and 0x3F) shl 6) or (c and 0x3F)).toChar()
                    }
                    else -> break
                }
            }
            return String(out, 0, outIdx)
        }
    }

    private enum class RefKind {
        NONE,
        STRING_16,
        STRING_32,
        TYPE,
        FIELD,
        METHOD,
        METHOD_AND_PROTO
    }

    fun isValidDex(bytes: ByteArray): Boolean {
        if (bytes.size < 112) return false
        return bytes[0] == 'd'.code.toByte() &&
            bytes[1] == 'e'.code.toByte() &&
            bytes[2] == 'x'.code.toByte() &&
            bytes[3] == '\n'.code.toByte() &&
            bytes[7] == 0.toByte()
    }

    /**
     * Extracts canonical fingerprints for every class defined in a raw `.mpe` extension DEX.
     */
    fun extractExtensionFingerprints(mpeDexBytes: ByteArray): Map<String, String> {
        val dex = DexFile(mpeDexBytes)
        val result = LinkedHashMap<String, String>()
        for (classDef in dex.getDefinedClasses()) {
            result[classDef.classDescriptor] = dex.computeCanonicalClassFingerprint(classDef)
        }
        return result
    }

    /**
     * Checks whether any `classes*.dex` in [apkFiles] contains any of [markers] in its string pool.
     */
    fun apkContainsAnyDexString(apkFiles: List<File>, markers: List<String>): Boolean {
        if (markers.isEmpty()) return false
        for (apk in apkFiles) {
            if (!apk.isFile || !apk.canRead()) continue
            runCatching {
                ZipFile(apk).use { zip ->
                    val dexEntries = zip.entries().asSequence()
                        .filter { isDexEntryName(it.name) }
                        .toList()
                    for (entry in dexEntries) {
                        val bytes = zip.getInputStream(entry).use { it.readBytes() }
                        if (!isValidDex(bytes)) continue
                        val dex = DexFile(bytes)
                        for (marker in markers) {
                            if (marker.isNotBlank() && dex.containsString(marker)) {
                                return true
                            }
                        }
                    }
                }
            }
        }
        return false
    }

    enum class ApkVerificationStatus {
        COMPLIANT,
        MISSING_EXTENSION,
        BYTECODE_MISMATCH,
        NO_EXTERNAL_CALL_SITE,
        UNREADABLE
    }

    data class ApkVerificationResult(
        val status: ApkVerificationStatus,
        val matchedVersion: String? = null
    )

    /**
     * Verifies whether an APK (base + optional splits) satisfies at least one of [acceptedVersions]
     * where each entry maps `version -> (classDescriptor -> canonicalFingerprint)`.
     *
     * Verification confirms:
     * 1. Every class from an accepted version is defined in the APK's DEX files.
     * 2. Each class's canonical bytecode fingerprint matches the official `.mpe` fingerprint.
     * 3. At least one call site outside the extension classes invokes a method of those classes.
     */
    fun verifyApkMatchesAnyVersion(
        apkFiles: List<File>,
        acceptedVersions: List<Pair<String, Map<String, String>>>
    ): ApkVerificationResult {
        if (acceptedVersions.isEmpty()) return ApkVerificationResult(ApkVerificationStatus.MISSING_EXTENSION)

        val readableApks = apkFiles.filter { it.isFile && it.canRead() }
        if (readableApks.isEmpty()) return ApkVerificationResult(ApkVerificationStatus.UNREADABLE)

        val allTargetClasses = acceptedVersions.flatMap { it.second.keys }.toSet()
        if (allTargetClasses.isEmpty()) return ApkVerificationResult(ApkVerificationStatus.MISSING_EXTENSION)

        // Map of classDescriptor -> (canonicalFingerprint, definingDexIndex)
        val foundClasses = HashMap<String, Pair<String, Int>>()
        // Track per-class DEX indices that reference that specific class in their method_ids.
        val referencingDexesByClass = HashMap<String, MutableSet<Int>>()
        // Keep references to DEXs that define or reference any target class so we can verify
        // real invoke-* call sites (not just unreferenced method_ids entries) in every candidate DEX.
        val relevantDexes = HashMap<Int, DexFile>()

        var dexIndex = 0
        var openedAnyDex = false

        for (apk in readableApks) {
            runCatching {
                ZipFile(apk).use { zip ->
                    // Reverse order: Morphe typically appends extension DEXs at the end (classesN.dex).
                    val dexEntries = zip.entries().asSequence()
                        .filter { isDexEntryName(it.name) }
                        .sortedByDescending { it.name }
                        .toList()

                    for (entry in dexEntries) {
                        val bytes = zip.getInputStream(entry).use { it.readBytes() }
                        if (!isValidDex(bytes)) continue
                        openedAnyDex = true
                        val dex = DexFile(bytes)
                        val currentDexIdx = dexIndex++

                        var keepDex = false
                        for (targetClass in allTargetClasses) {
                            if (targetClass !in foundClasses) {
                                val classDef = dex.findClassDef(targetClass)
                                if (classDef != null) {
                                    val fp = dex.computeCanonicalClassFingerprint(classDef)
                                    foundClasses[targetClass] = fp to currentDexIdx
                                    keepDex = true
                                }
                            }
                            if (dex.referencesClassInMethodIds(targetClass)) {
                                referencingDexesByClass.getOrPut(targetClass) { HashSet() }
                                    .add(currentDexIdx)
                                keepDex = true
                            }
                        }

                        if (keepDex) {
                            relevantDexes[currentDexIdx] = dex
                        }
                    }
                }
            }
        }

        if (!openedAnyDex) return ApkVerificationResult(ApkVerificationStatus.UNREADABLE)
        if (foundClasses.isEmpty()) return ApkVerificationResult(ApkVerificationStatus.MISSING_EXTENSION)

        var sawBytecodeMismatch = false
        var sawMissingCallSite = false

        for ((version, expectedMap) in acceptedVersions) {
            if (expectedMap.isEmpty()) continue
            val allDefined = expectedMap.keys.all { it in foundClasses }
            if (!allDefined) continue

            val allFingerprintsMatch = expectedMap.all { (cls, expectedFp) ->
                foundClasses[cls]?.first == expectedFp
            }
            if (!allFingerprintsMatch) {
                sawBytecodeMismatch = true
                continue
            }

            // Verify EVERY required patch class individually has an actual invoke-* call site
            // outside the patch classes themselves (either in its defining DEX or in another DEX).
            // Checking only method_ids in another DEX is insufficient because an APK could include
            // unused method_ids entries without executing the patch.
            val allHaveCallSite = expectedMap.keys.all { cls ->
                val definingIdx = foundClasses[cls]?.second ?: return@all false
                val candidateDexIndices = buildSet {
                    add(definingIdx)
                    addAll(referencingDexesByClass[cls].orEmpty())
                }
                candidateDexIndices.any { idx ->
                    val dex = relevantDexes[idx] ?: return@any false
                    dex.hasCallSiteOutsideClasses(
                        targetClasses = setOf(cls),
                        excludedClasses = expectedMap.keys
                    )
                }
            }

            if (allHaveCallSite) {
                return ApkVerificationResult(ApkVerificationStatus.COMPLIANT, matchedVersion = version)
            } else {
                sawMissingCallSite = true
            }
        }

        return when {
            sawMissingCallSite -> ApkVerificationResult(ApkVerificationStatus.NO_EXTERNAL_CALL_SITE)
            sawBytecodeMismatch -> ApkVerificationResult(ApkVerificationStatus.BYTECODE_MISMATCH)
            else -> ApkVerificationResult(ApkVerificationStatus.MISSING_EXTENSION)
        }
    }

    private fun isDexEntryName(name: String): Boolean {
        return !name.contains('/') && name.startsWith("classes") && name.endsWith(".dex")
    }

    private fun MessageDigest.updateString(s: String) {
        update(s.toByteArray(Charsets.UTF_8))
    }

    private fun MessageDigest.updateShort(v: Int) {
        update((v and 0xFF).toByte())
        update(((v ushr 8) and 0xFF).toByte())
    }

    private fun refKindForOpcode(opcode: Int): RefKind = when (opcode) {
        0x1A -> RefKind.STRING_16 // const-string
        0x1B -> RefKind.STRING_32 // const-string/jumbo
        0x1C, 0x1F, 0x20, 0x22, 0x23, 0x24, 0x25 -> RefKind.TYPE // const-class, check-cast, instance-of, new-instance, new-array, filled-new-array(/range)
        in 0x52..0x6D -> RefKind.FIELD // iget/iput/sget/sput
        in 0x6E..0x72, in 0x74..0x78 -> RefKind.METHOD // invoke-* and invoke-*/range
        0xFA, 0xFB -> RefKind.METHOD_AND_PROTO // invoke-polymorphic(/range)
        else -> RefKind.NONE
    }

    /**
     * Instruction widths in 16-bit code units for Dalvik opcodes 0x00..0xFF.
     * Reference: https://source.android.com/docs/core/runtime/dalvik-bytecode
     */
    private val OPCODE_WIDTHS = intArrayOf(
        // 0x00..0x0F
        1, 1, 2, 3, 1, 2, 3, 1, 2, 3, 1, 1, 1, 1, 1, 1,
        // 0x10..0x1F
        1, 1, 1, 2, 3, 2, 2, 3, 5, 2, 2, 3, 2, 1, 1, 2,
        // 0x20..0x2F
        2, 1, 2, 2, 3, 3, 3, 1, 1, 2, 3, 3, 3, 2, 2, 2,
        // 0x30..0x3F
        2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1,
        // 0x40..0x4F
        1, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
        // 0x50..0x5F
        2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
        // 0x60..0x6F
        2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 3, 3,
        // 0x70..0x7F
        3, 3, 3, 1, 3, 3, 3, 3, 3, 1, 1, 1, 1, 1, 1, 1,
        // 0x80..0x8F
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        // 0x90..0x9F
        2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
        // 0xA0..0xAF
        2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
        // 0xB0..0xBF
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        // 0xC0..0xCF
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        // 0xD0..0xDF
        2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
        // 0xE0..0xEF
        2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        // 0xF0..0xFF
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 4, 4, 3, 3, 2, 2
    )
}
