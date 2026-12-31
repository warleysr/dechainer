package io.github.warleysr.dechainer.utils

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Lightweight, zero-dependency JVM `.class` bytecode metadata extractor for Morphe `.mpp` bundles.
 *
 * Reads patch `name`, `description`, `compatibleWith(...)` target apps (`Compatibility`), and
 * referenced `.mpe` extension class descriptors statically from `.class` files without loading or
 * executing any untrusted bundle code.
 */
object MppMetadataReader {

    data class CompatibleApp(
        val name: String,
        val packageName: String
    )

    data class PatchClassMetadata(
        val fqcn: String,
        val name: String,
        val description: String?,
        val compatibleApps: List<CompatibleApp>,
        val referencedExtensionDescriptors: Set<String>
    )

    private sealed interface CpEntry {
        data class Utf8(val value: String) : CpEntry
        data class ClassRef(val nameIdx: Int) : CpEntry
        data class StringRef(val utf8Idx: Int) : CpEntry
        data class NameAndType(val nameIdx: Int, val descIdx: Int) : CpEntry
        data class MemberRef(val classIdx: Int, val natIdx: Int) : CpEntry
        data object Other : CpEntry
    }

    private data class ParsedClass(
        val internalName: String,
        val cp: Array<CpEntry?>,
        val allStrings: List<String>,
        val methods: List<ParsedMethod>
    ) {
        fun utf8(idx: Int): String? = (cp.getOrNull(idx) as? CpEntry.Utf8)?.value
        fun stringAt(idx: Int): String? {
            val ref = cp.getOrNull(idx) as? CpEntry.StringRef ?: return null
            return utf8(ref.utf8Idx)
        }
        fun className(idx: Int): String? {
            val ref = cp.getOrNull(idx) as? CpEntry.ClassRef ?: return null
            return utf8(ref.nameIdx)
        }
        fun memberRef(idx: Int): Triple<String, String, String>? {
            val ref = cp.getOrNull(idx) as? CpEntry.MemberRef ?: return null
            val owner = className(ref.classIdx) ?: return null
            val nat = cp.getOrNull(ref.natIdx) as? CpEntry.NameAndType ?: return null
            val name = utf8(nat.nameIdx) ?: return null
            val desc = utf8(nat.descIdx) ?: return null
            return Triple(owner, name, desc)
        }
    }

    private data class ParsedMethod(
        val name: String,
        val descriptor: String,
        val code: ByteArray?
    )

    /**
     * Extracts metadata for every patch class listed in [declaredPatchClasses] from the raw
     * `.class` entries of a `.mpp` ZIP archive, resolving `Compatibility` definitions and
     * matching referenced `.mpe` extension class descriptors from [knownExtensionDescriptors].
     */
    fun extractPatchMetadata(
        classFiles: Map<String, ByteArray>,
        declaredPatchClasses: List<String>,
        knownExtensionDescriptors: Set<String>
    ): List<PatchClassMetadata> {
        // Step 1: Collect Compatibility constants across classes in the bundle (e.g. Constants.class).
        val compatibilityMap = HashMap<String, CompatibleApp>()
        for ((entryName, bytes) in classFiles) {
            if (!entryName.endsWith(".class") || '$' in entryName) continue
            // Quick byte scan for "Compatibility" before doing a full parse.
            if (!containsAscii(bytes, "Compatibility")) continue
            val parsed = parseClassFile(bytes) ?: continue
            extractCompatibilityConstants(parsed, compatibilityMap)
        }

        // Ignore Morphe's bundled helper library patches when custom bundle patches exist.
        val customDeclared = declaredPatchClasses.filterNot { it.startsWith("app.morphe.patches.all.") }
        val effectiveDeclared = customDeclared.ifEmpty { declaredPatchClasses }

        // Step 2: Parse each declared patch class.
        // Matches Morphe's PatchLoader rule: only patches with an explicit non-null `name` are
        // user-facing patches; unnamed helper/dependency patches are skipped.
        val result = mutableListOf<PatchClassMetadata>()
        for (fqcn in effectiveDeclared) {
            val entryPath = fqcn.replace('.', '/') + ".class"
            val bytes = classFiles[entryPath] ?: continue
            val parsed = parseClassFile(bytes) ?: continue

            val (patchName, patchDesc) = extractPatchNameAndDescription(parsed)
            if (patchName.isNullOrBlank()) continue

            val compatApps = extractPatchCompatibleApps(parsed, compatibilityMap)
            val referencedExts = extractReferencedExtensions(parsed, knownExtensionDescriptors)

            result.add(
                PatchClassMetadata(
                    fqcn = fqcn,
                    name = patchName,
                    description = patchDesc?.takeIf { it.isNotBlank() },
                    compatibleApps = compatApps,
                    referencedExtensionDescriptors = referencedExts
                )
            )
        }
        return result
    }

    private fun extractCompatibilityConstants(
        parsed: ParsedClass,
        out: MutableMap<String, CompatibleApp>
    ) {
        val owner = parsed.internalName
        val clinit = parsed.methods.firstOrNull { it.name == "<clinit>" }?.code ?: return
        val pendingStrings = ArrayDeque<String>()
        var lastCreatedCompat: CompatibleApp? = null

        scanJvmCode(clinit) { opcode, operand ->
            when (opcode) {
                0x12, 0x13 -> { // ldc, ldc_w
                    parsed.stringAt(operand)?.let { s ->
                        pendingStrings.addLast(s)
                        if (pendingStrings.size > 16) pendingStrings.removeFirst()
                    }
                }
                0xB7 -> { // invokespecial
                    val ref = parsed.memberRef(operand)
                    if (ref != null &&
                        ref.first.endsWith("/Compatibility") &&
                        ref.second == "<init>"
                    ) {
                        val compat = findCompatibleAppInStrings(pendingStrings)
                        if (compat != null) {
                            lastCreatedCompat = compat
                            pendingStrings.clear()
                        }
                    }
                }
                0xB3 -> { // putstatic
                    val ref = parsed.memberRef(operand)
                    val compat = lastCreatedCompat
                    if (ref != null && compat != null && ref.third.endsWith("/Compatibility;")) {
                        val fieldName = ref.second
                        out["$owner.$fieldName"] = compat
                        out["$owner.get$fieldName"] = compat
                        val cap = fieldName.replaceFirstChar { it.uppercaseChar() }
                        out["$owner.get$cap"] = compat
                        lastCreatedCompat = null
                    }
                }
            }
        }
    }

    private fun findCompatibleAppInStrings(strings: ArrayDeque<String>): CompatibleApp? {
        // In Morphe's Compatibility(name, packageName, ...), packageName is a dot-separated Android
        // package name (e.g. "com.reddit.frontpage") and name is the human-readable app label
        // (e.g. "Reddit") pushed just before or after it.
        val list = strings.toList()
        val pkgIdx = list.indexOfLast { isLikelyAndroidPackageName(it) }
        if (pkgIdx < 0) return null
        val pkg = list[pkgIdx]
        val appName = list.getOrNull(pkgIdx - 1)?.takeIf { isLikelyAppLabel(it) }
            ?: list.getOrNull(pkgIdx + 1)?.takeIf { isLikelyAppLabel(it) }
            ?: pkg
        return CompatibleApp(name = appName, packageName = pkg)
    }

    private fun extractPatchNameAndDescription(parsed: ParsedClass): Pair<String?, String?> {
        for (method in parsed.methods) {
            val code = method.code ?: continue
            // Track values pushed since the last stack-clearing boundary (putstatic, return,
            // previous call, etc.) so unrelated constants (e.g. PropertyReference0Impl strings)
            // never bleed into a `patch(...)` call.
            val pushedStrings = mutableListOf<String?>()
            var lastIntConst: Int? = null
            var found: Pair<String?, String?>? = null

            scanJvmCode(code) { opcode, operand ->
                if (found != null) return@scanJvmCode
                when (opcode) {
                    0x01 -> { // aconst_null
                        pushedStrings.add(null)
                    }
                    in 0x03..0x08 -> { // iconst_0..iconst_5
                        lastIntConst = opcode - 0x03
                    }
                    0x10 -> { // bipush
                        lastIntConst = operand
                    }
                    0x12, 0x13 -> { // ldc, ldc_w
                        parsed.stringAt(operand)?.let { s ->
                            pushedStrings.add(s)
                        }
                    }
                    0xB8 -> { // invokestatic
                        val ref = parsed.memberRef(operand)
                        val isPatchFactory = ref != null &&
                            (ref.first.endsWith("/PatchKt") ||
                                ref.first.endsWith("/BytecodePatchKt") ||
                                ref.first.endsWith("/ResourcePatchKt")) &&
                            (ref.second == "patch" || ref.second == "patch\$default" ||
                                ref.second == "bytecodePatch" || ref.second == "bytecodePatch\$default" ||
                                ref.second == "resourcePatch" || ref.second == "resourcePatch\$default")
                        if (isPatchFactory && ref != null) {
                            val isDefault = ref.second.endsWith("\$default")
                            val mask = if (isDefault) lastIntConst ?: 0 else 0
                            // In patch$default(name, description, use, block, mask, marker):
                            // bit 0 = name omitted (null), bit 1 = description omitted (null).
                            // Notice a trailing `aconst_null` is also pushed for `marker`.
                            val nameOmitted = isDefault && ((mask and 1) != 0)
                            val descOmitted = isDefault && ((mask and 2) != 0)

                            if (!nameOmitted) {
                                val name = pushedStrings.getOrNull(0)
                                val desc = if (descOmitted) null else pushedStrings.getOrNull(1)
                                if (!name.isNullOrBlank()) {
                                    found = name to desc
                                }
                            }
                        }
                        pushedStrings.clear()
                        lastIntConst = null
                    }
                    0xB3, 0xB5, 0xB6, 0xB7, 0xB9, 0x57, 0x58, 0xB0, 0xB1 -> {
                        // putstatic, putfield, invokevirtual, invokespecial, invokeinterface,
                        // pop, pop2, areturn, return -> clear argument window.
                        pushedStrings.clear()
                        lastIntConst = null
                    }
                }
            }
            if (found != null) return found!!
        }
        return null to null
    }

    private fun extractPatchCompatibleApps(
        parsed: ParsedClass,
        compatibilityMap: Map<String, CompatibleApp>
    ): List<CompatibleApp> {
        val found = LinkedHashMap<String, CompatibleApp>()
        for (method in parsed.methods) {
            val code = method.code ?: continue
            val pendingStrings = ArrayDeque<String>()
            scanJvmCode(code) { opcode, operand ->
                when (opcode) {
                    0x12, 0x13 -> { // ldc, ldc_w
                        parsed.stringAt(operand)?.let { s ->
                            pendingStrings.addLast(s)
                            if (pendingStrings.size > 8) pendingStrings.removeFirst()
                        }
                    }
                    0xB2, 0xB6, 0xB8 -> { // getstatic, invokevirtual, invokestatic
                        val ref = parsed.memberRef(operand) ?: return@scanJvmCode
                        if (ref.third.endsWith("/Compatibility;") || ref.third.endsWith("/Compatibility;)")) {
                            val key = "${ref.first}.${ref.second}"
                            compatibilityMap[key]?.let { found[it.packageName] = it }
                        } else if (ref.second == "compatibleWith" && pendingStrings.isNotEmpty()) {
                            pendingStrings.lastOrNull { isLikelyAndroidPackageName(it) }?.let { pkg ->
                                found.putIfAbsent(pkg, CompatibleApp(name = pkg, packageName = pkg))
                            }
                        }
                    }
                    0xB7 -> { // inline Compatibility.<init>
                        val ref = parsed.memberRef(operand)
                        if (ref != null && ref.first.endsWith("/Compatibility") && ref.second == "<init>") {
                            findCompatibleAppInStrings(pendingStrings)?.let {
                                found[it.packageName] = it
                                pendingStrings.clear()
                            }
                        }
                    }
                }
            }
        }
        return found.values.toList()
    }

    private fun extractReferencedExtensions(
        parsed: ParsedClass,
        knownExtensionDescriptors: Set<String>
    ): Set<String> {
        if (knownExtensionDescriptors.isEmpty()) return emptySet()
        val matched = LinkedHashSet<String>()
        for (str in parsed.allStrings) {
            for (desc in knownExtensionDescriptors) {
                if (str.contains(desc)) {
                    matched.add(desc)
                }
            }
        }
        return matched
    }

    private fun isLikelyAndroidPackageName(s: String): Boolean {
        if (s.length < 5 || s.length > 100 || ' ' in s || '/' in s || ':' in s) return false
        val parts = s.split('.')
        if (parts.size < 2) return false
        if (parts.first() !in COMMON_PACKAGE_TLDS) return false
        return parts.all { part ->
            part.isNotEmpty() && part.all { it.isLetterOrDigit() || it == '_' } && part.first().isLetter()
        }
    }

    private fun isLikelyAppLabel(s: String): Boolean {
        if (s.isBlank() || s.length > 60) return false
        if (s.contains('/') || s.contains(';') || s.contains("->")) return false
        if (s.all { it.isDigit() || it == '.' }) return false // version string like "2026.51.0"
        if (s.length >= 32 && s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return false // sha256
        return true
    }

    private val COMMON_PACKAGE_TLDS = setOf("com", "org", "net", "io", "app", "tv", "me", "dev", "co", "de", "jp", "br")

    private fun containsAscii(bytes: ByteArray, needle: String): Boolean {
        val pattern = needle.toByteArray(Charsets.US_ASCII)
        if (pattern.isEmpty() || bytes.size < pattern.size) return false
        outer@ for (i in 0..(bytes.size - pattern.size)) {
            for (j in pattern.indices) {
                if (bytes[i + j] != pattern[j]) continue@outer
            }
            return true
        }
        return false
    }

    private fun parseClassFile(bytes: ByteArray): ParsedClass? {
        if (bytes.size < 24) return null
        return runCatching {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            if (buf.int != 0xCAFEBABE.toInt()) return null
            buf.short // minor
            buf.short // major
            val cpCount = buf.short.toInt() and 0xFFFF
            val cp = arrayOfNulls<CpEntry>(cpCount)
            val stringIndices = mutableListOf<Int>()

            var i = 1
            while (i < cpCount) {
                val tag = buf.get().toInt() and 0xFF
                when (tag) {
                    1 -> { // Utf8
                        val len = buf.short.toInt() and 0xFFFF
                        val strBytes = ByteArray(len)
                        buf.get(strBytes)
                        cp[i] = CpEntry.Utf8(String(strBytes, Charsets.UTF_8))
                    }
                    3, 4 -> { // Integer, Float
                        buf.int
                        cp[i] = CpEntry.Other
                    }
                    5, 6 -> { // Long, Double (takes 2 slots)
                        buf.long
                        cp[i] = CpEntry.Other
                        i++
                    }
                    7 -> { // Class
                        cp[i] = CpEntry.ClassRef(buf.short.toInt() and 0xFFFF)
                    }
                    8 -> { // String
                        val utf8Idx = buf.short.toInt() and 0xFFFF
                        cp[i] = CpEntry.StringRef(utf8Idx)
                        stringIndices.add(utf8Idx)
                    }
                    9, 10, 11 -> { // Fieldref, Methodref, InterfaceMethodref
                        val clsIdx = buf.short.toInt() and 0xFFFF
                        val natIdx = buf.short.toInt() and 0xFFFF
                        cp[i] = CpEntry.MemberRef(clsIdx, natIdx)
                    }
                    12 -> { // NameAndType
                        val nameIdx = buf.short.toInt() and 0xFFFF
                        val descIdx = buf.short.toInt() and 0xFFFF
                        cp[i] = CpEntry.NameAndType(nameIdx, descIdx)
                    }
                    15 -> { // MethodHandle
                        buf.get()
                        buf.short
                        cp[i] = CpEntry.Other
                    }
                    16, 19, 20 -> { // MethodType, Module, Package
                        buf.short
                        cp[i] = CpEntry.Other
                    }
                    17, 18 -> { // Dynamic, InvokeDynamic
                        buf.short
                        buf.short
                        cp[i] = CpEntry.Other
                    }
                    else -> return null
                }
                i++
            }

            buf.short // access_flags
            val thisClassIdx = buf.short.toInt() and 0xFFFF
            buf.short // super_class
            val interfacesCount = buf.short.toInt() and 0xFFFF
            buf.position(buf.position() + interfacesCount * 2)

            // Skip fields.
            val fieldsCount = buf.short.toInt() and 0xFFFF
            repeat(fieldsCount) {
                buf.position(buf.position() + 6)
                val attrCount = buf.short.toInt() and 0xFFFF
                repeat(attrCount) {
                    buf.short
                    val attrLen = buf.int
                    buf.position(buf.position() + attrLen)
                }
            }

            // Read methods and their Code attribute.
            val methodsCount = buf.short.toInt() and 0xFFFF
            val methods = ArrayList<ParsedMethod>(methodsCount)
            repeat(methodsCount) {
                buf.short // access_flags
                val nameIdx = buf.short.toInt() and 0xFFFF
                val descIdx = buf.short.toInt() and 0xFFFF
                val attrCount = buf.short.toInt() and 0xFFFF
                var codeBytes: ByteArray? = null
                repeat(attrCount) {
                    val attrNameIdx = buf.short.toInt() and 0xFFFF
                    val attrLen = buf.int
                    val attrStart = buf.position()
                    val attrName = (cp.getOrNull(attrNameIdx) as? CpEntry.Utf8)?.value
                    if (attrName == "Code" && attrLen >= 12) {
                        buf.short // max_stack
                        buf.short // max_locals
                        val codeLen = buf.int
                        if (codeLen > 0 && codeLen <= attrLen - 8) {
                            val arr = ByteArray(codeLen)
                            buf.get(arr)
                            codeBytes = arr
                        }
                    }
                    buf.position(attrStart + attrLen)
                }
                val mName = (cp.getOrNull(nameIdx) as? CpEntry.Utf8)?.value.orEmpty()
                val mDesc = (cp.getOrNull(descIdx) as? CpEntry.Utf8)?.value.orEmpty()
                methods.add(ParsedMethod(mName, mDesc, codeBytes))
            }

            val thisClassName = ((cp.getOrNull(thisClassIdx) as? CpEntry.ClassRef)
                ?.let { (cp.getOrNull(it.nameIdx) as? CpEntry.Utf8)?.value }).orEmpty()
            val allStrings = stringIndices.mapNotNull { (cp.getOrNull(it) as? CpEntry.Utf8)?.value }

            ParsedClass(thisClassName, cp, allStrings, methods)
        }.getOrNull()
    }

    /**
     * Minimal JVM bytecode scanner covering all standard opcodes (including `wide`, `tableswitch`,
     * and `lookupswitch`) and invoking [onInstruction] with `(opcode, operand)` for instructions
     * that reference constant pool entries (`ldc`, `ldc_w`, `getstatic`, `putstatic`, `invoke*`,
     * and `aconst_null`).
     */
    private fun scanJvmCode(code: ByteArray, onInstruction: (opcode: Int, operand: Int) -> Unit) {
        var pc = 0
        val len = code.size
        while (pc < len) {
            val op = code[pc].toInt() and 0xFF
            when (op) {
                0x01, in 0x03..0x08, 0x57, 0x58, 0xB0, 0xB1 -> {
                    // aconst_null, iconst_0..iconst_5, pop, pop2, areturn, return
                    onInstruction(op, 0)
                    pc += 1
                }
                0x10 -> { // bipush (signed 1-byte immediate)
                    if (pc + 1 >= len) return
                    onInstruction(op, code[pc + 1].toInt())
                    pc += 2
                }
                0x12 -> { // ldc (1-byte index)
                    if (pc + 1 >= len) return
                    onInstruction(op, code[pc + 1].toInt() and 0xFF)
                    pc += 2
                }
                0x13, 0xB2, 0xB3, 0xB5, 0xB6, 0xB7, 0xB8 -> {
                    // ldc_w, getstatic, putstatic, putfield, invokevirtual, invokespecial, invokestatic
                    if (pc + 2 >= len) return
                    val idx = ((code[pc + 1].toInt() and 0xFF) shl 8) or (code[pc + 2].toInt() and 0xFF)
                    onInstruction(op, idx)
                    pc += 3
                }
                0xB9 -> { // invokeinterface (5 bytes)
                    if (pc + 4 >= len) return
                    val idx = ((code[pc + 1].toInt() and 0xFF) shl 8) or (code[pc + 2].toInt() and 0xFF)
                    onInstruction(op, idx)
                    pc += 5
                }
                0xAA -> { // tableswitch
                    var p = (pc + 4) and -4
                    if (p + 12 > len) return
                    val low = readIntBE(code, p + 4)
                    val high = readIntBE(code, p + 8)
                    val count = (high - low + 1).coerceAtLeast(0)
                    p += 12 + count * 4
                    pc = p
                }
                0xAB -> { // lookupswitch
                    var p = (pc + 4) and -4
                    if (p + 8 > len) return
                    val npairs = readIntBE(code, p + 4).coerceAtLeast(0)
                    p += 8 + npairs * 8
                    pc = p
                }
                0xC4 -> { // wide
                    if (pc + 1 >= len) return
                    val subOp = code[pc + 1].toInt() and 0xFF
                    pc += if (subOp == 0x84) 6 else 4 // wide iinc vs other wide ops
                }
                else -> {
                    val w = JVM_OPCODE_WIDTHS[op]
                    if (w <= 0) return
                    pc += w
                }
            }
        }
    }

    private fun readIntBE(b: ByteArray, off: Int): Int {
        return ((b[off].toInt() and 0xFF) shl 24) or
            ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or
            (b[off + 3].toInt() and 0xFF)
    }

    /** Instruction lengths in bytes for JVM opcodes 0x00..0xFF (0 for variable-length handled above). */
    private val JVM_OPCODE_WIDTHS = intArrayOf(
        // 0x00..0x0F
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        // 0x10..0x1F (bipush=2, sipush=3, ldc=2, ldc_w=3, ldc2_w=3, iload..aload=2)
        2, 3, 2, 3, 3, 2, 2, 2, 2, 2, 1, 1, 1, 1, 1, 1,
        // 0x20..0x2F
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        // 0x30..0x3F (istore..astore=2)
        1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 2, 1, 1, 1, 1, 1,
        // 0x40..0x4F
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        // 0x50..0x5F
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        // 0x60..0x6F
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        // 0x70..0x7F
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        // 0x80..0x8F (iinc=3)
        1, 1, 1, 1, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        // 0x90..0x9F (ifeq..if_icmpeq=3)
        1, 1, 1, 1, 1, 1, 1, 1, 1, 3, 3, 3, 3, 3, 3, 3,
        // 0xA0..0xAF (if_icmpne..jsr=3, ret=2, tableswitch/lookupswitch=0)
        3, 3, 3, 3, 3, 3, 3, 3, 3, 2, 0, 0, 1, 1, 1, 1,
        // 0xB0..0xBF (getstatic..invokestatic=3, invokeinterface/invokedynamic=5, new=3, newarray=2, anewarray=3)
        1, 1, 3, 3, 3, 3, 3, 3, 3, 5, 5, 3, 2, 3, 1, 1,
        // 0xC0..0xCF (checkcast=3, instanceof=3, wide=0, multianewarray=4, ifnull/ifnonnull=3, goto_w/jsr_w=5)
        3, 3, 1, 1, 0, 4, 3, 3, 5, 5, 1, 1, 1, 1, 1, 1,
        // 0xD0..0xFF
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1
    )
}
