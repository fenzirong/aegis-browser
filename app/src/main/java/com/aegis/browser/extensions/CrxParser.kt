package com.aegis.browser.extensions

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Parser for Chrome / Microsoft Edge extension packages.
 *
 * Both stores ship CRX containers whose payload after the header is a plain
 * ZIP archive. Two container revisions exist:
 *
 * ```
 * CRX2  "Cr24" | uint32 version=2 | uint32 pubKeyLen | uint32 sigLen | pubKey | sig | zip
 * CRX3  "Cr24" | uint32 version=3 | uint32 headerLen | header(protobuf)         | zip
 * ```
 *
 * All integers are little-endian. This object only cares about locating the ZIP
 * payload, so the CRX3 protobuf header is passed through verbatim instead of
 * being decoded — signature verification is out of scope for the runtime.
 */
object CrxParser {

    /** ASCII magic every CRX container starts with. */
    const val CRX_MAGIC = "Cr24"

    private const val MAGIC_LEN = 4
    private const val VERSION_OFFSET = 4
    private const val V2_PUBKEY_LEN_OFFSET = 8
    private const val V2_SIG_LEN_OFFSET = 12
    private const val V2_HEADER_MIN = 16
    private const val V3_HEADER_SIZE_OFFSET = 8
    private const val V3_HEADER_MIN = 12

    /** Hard ceilings so a malformed/hostile container cannot exhaust memory. */
    private const val MAX_KEY_BYTES = 1L shl 20 // 1 MiB
    private const val MAX_SIGNATURE_BYTES = 1L shl 20 // 1 MiB
    private const val MAX_V3_HEADER_BYTES = 1L shl 22 // 4 MiB
    private const val MAX_EXTRACTED_BYTES = 512L shl 20 // 512 MiB

    /** Result of splitting a CRX container into its parts. */
    data class ParsedCrx(
        /** Container version: `2` or `3`. */
        val version: Int,
        /** The ZIP payload — directly consumable by [java.util.zip.ZipInputStream]. */
        val zipBytes: ByteArray,
        /** CRX2 RSA public key, `null` for CRX3 (the key lives in the header). */
        val publicKey: ByteArray? = null,
        /** CRX2 RSA signature, `null` for CRX3. */
        val signature: ByteArray? = null,
        /** Raw CRX3 protobuf header, `null` for CRX2. */
        val crx3Header: ByteArray? = null,
    ) {
        // Structural equality so callers can compare/deduplicate payloads.
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ParsedCrx) return false
            return version == other.version &&
                zipBytes.contentEquals(other.zipBytes) &&
                publicKey.contentEqualsNullable(other.publicKey) &&
                signature.contentEqualsNullable(other.signature) &&
                crx3Header.contentEqualsNullable(other.crx3Header)
        }

        override fun hashCode(): Int {
            var result = version
            result = 31 * result + zipBytes.contentHashCode()
            result = 31 * result + (publicKey?.contentHashCode() ?: 0)
            result = 31 * result + (signature?.contentHashCode() ?: 0)
            result = 31 * result + (crx3Header?.contentHashCode() ?: 0)
            return result
        }
    }

    /** Raised when a byte blob claims to be a CRX but is structurally invalid. */
    class CrxFormatException(message: String) : IllegalArgumentException(message)

    /** `true` when [bytes] starts with the `Cr24` magic. */
    fun isCrx(bytes: ByteArray): Boolean {
        if (bytes.size < MAGIC_LEN) return false
        return bytes[0] == 'C'.code.toByte() &&
            bytes[1] == 'r'.code.toByte() &&
            bytes[2] == '2'.code.toByte() &&
            bytes[3] == '4'.code.toByte()
    }

    /**
     * Splits [bytes] into header metadata and the embedded ZIP payload.
     *
     * @throws CrxFormatException when the magic/version/length fields disagree
     *   with the actual byte count.
     */
    fun parse(bytes: ByteArray): ParsedCrx {
        if (!isCrx(bytes)) {
            throw CrxFormatException("Not a CRX container: missing Cr24 magic")
        }
        if (bytes.size < V3_HEADER_MIN) {
            throw CrxFormatException("Truncated CRX header: ${bytes.size} bytes")
        }

        val version = readUInt32LE(bytes, VERSION_OFFSET)
        return when (version) {
            2 -> parseVersion2(bytes)
            3 -> parseVersion3(bytes)
            else -> throw CrxFormatException("Unsupported CRX version: $version")
        }
    }

    private fun parseVersion2(bytes: ByteArray): ParsedCrx {
        if (bytes.size < V2_HEADER_MIN) {
            throw CrxFormatException("Truncated CRX2 header: ${bytes.size} bytes")
        }
        val pubKeyLen = readUInt32LE(bytes, V2_PUBKEY_LEN_OFFSET).toLong() and 0xFFFF_FFFFL
        val sigLen = readUInt32LE(bytes, V2_SIG_LEN_OFFSET).toLong() and 0xFFFF_FFFFL

        if (pubKeyLen > MAX_KEY_BYTES) throw CrxFormatException("CRX2 public key too large: $pubKeyLen")
        if (sigLen > MAX_SIGNATURE_BYTES) throw CrxFormatException("CRX2 signature too large: $sigLen")

        val keyStart = V2_HEADER_MIN.toLong()
        val sigStart = keyStart + pubKeyLen
        val zipStart = sigStart + sigLen
        if (zipStart > bytes.size.toLong()) {
            throw CrxFormatException(
                "CRX2 header declares $zipStart bytes but only ${bytes.size} are available",
            )
        }

        val publicKey = bytes.copyOfRange(keyStart.toInt(), sigStart.toInt())
        val signature = bytes.copyOfRange(sigStart.toInt(), zipStart.toInt())
        val zipBytes = bytes.copyOfRange(zipStart.toInt(), bytes.size)
        if (zipBytes.isEmpty()) throw CrxFormatException("CRX2 payload is empty")

        return ParsedCrx(
            version = 2,
            zipBytes = zipBytes,
            publicKey = publicKey,
            signature = signature,
        )
    }

    private fun parseVersion3(bytes: ByteArray): ParsedCrx {
        val headerLen = readUInt32LE(bytes, V3_HEADER_SIZE_OFFSET).toLong() and 0xFFFF_FFFFL
        if (headerLen > MAX_V3_HEADER_BYTES) throw CrxFormatException("CRX3 header too large: $headerLen")

        val headerStart = V3_HEADER_MIN.toLong()
        val zipStart = headerStart + headerLen
        if (zipStart > bytes.size.toLong()) {
            throw CrxFormatException(
                "CRX3 header declares $zipStart bytes but only ${bytes.size} are available",
            )
        }

        val header = bytes.copyOfRange(headerStart.toInt(), zipStart.toInt())
        val zipBytes = bytes.copyOfRange(zipStart.toInt(), bytes.size)
        if (zipBytes.isEmpty()) throw CrxFormatException("CRX3 payload is empty")

        return ParsedCrx(version = 3, zipBytes = zipBytes, crx3Header = header)
    }

    /**
     * Returns the ZIP payload of [bytes], stripping a CRX wrapper when present
     * and returning the input untouched when it is already a bare ZIP.
     */
    fun zipBytes(bytes: ByteArray): ByteArray = if (isCrx(bytes)) parse(bytes).zipBytes else bytes

    /** Opens the ZIP payload of [bytes] as a stream. */
    fun zipStream(bytes: ByteArray): InputStream = ByteArrayInputStream(zipBytes(bytes))

    /** `true` when the payload looks like a ZIP archive (`PK\u0003\u0004` / `PK\u0005\u0006`). */
    fun isZip(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        if (bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte()) return false
        return (bytes[2] == 3.toByte() && bytes[3] == 4.toByte()) ||
            (bytes[2] == 5.toByte() && bytes[3] == 6.toByte()) ||
            (bytes[2] == 7.toByte() && bytes[3] == 8.toByte())
    }

    /**
     * Extracts [zipBytes] into [destDir] with strict Zip-Slip protection.
     *
     * Every entry name is normalised, rejected when it escapes [destDir] via
     * `..`, absolute paths, drive letters or symlink-style prefixes, and then
     * re-validated against the canonical destination root. Extraction also
     * stops as soon as the cumulative uncompressed size exceeds a fixed budget
     * so a zip bomb cannot fill the device.
     *
     * @return the number of extracted file entries.
     * @throws SecurityException when an entry attempts to escape [destDir].
     * @throws CrxFormatException when the archive is not a readable ZIP or
     *   expands beyond [MAX_EXTRACTED_BYTES].
     */
    fun extractZipSafely(zipBytes: ByteArray, destDir: File): Int {
        val payload = zipBytes(zipBytes)
        if (payload.isEmpty()) throw CrxFormatException("Empty ZIP payload")

        if (!destDir.exists() && !destDir.mkdirs() && !destDir.isDirectory) {
            throw CrxFormatException("Cannot create extraction directory: ${destDir.path}")
        }
        val root = destDir.canonicalFile
        val rootPrefix = root.path + File.separator

        var extracted = 0
        var totalBytes = 0L

        ZipInputStream(ByteArrayInputStream(payload)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val entryName = entry.name
                if (entryName.isNullOrBlank()) {
                    zis.closeEntry()
                    continue
                }

                val target = resolveEntryPath(root, rootPrefix, entryName)

                if (entry.isDirectory) {
                    if (!target.exists() && !target.mkdirs()) {
                        throw CrxFormatException("Cannot create directory: ${target.path}")
                    }
                    zis.closeEntry()
                    continue
                }

                target.parentFile?.let { parent ->
                    if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
                        throw CrxFormatException("Cannot create directory: ${parent.path}")
                    }
                }

                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = zis.read(buffer)
                        if (read <= 0) break
                        totalBytes += read
                        if (totalBytes > MAX_EXTRACTED_BYTES) {
                            throw CrxFormatException("Archive expands beyond the 512 MiB budget")
                        }
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
                extracted++
                zis.closeEntry()
            }
        }
        return extracted
    }

    /**
     * Lists entry names of [zipBytes] without touching the filesystem. Useful
     * for pre-flight validation and for locating `manifest.json`.
     */
    fun listEntries(zipBytes: ByteArray): List<String> {
        val payload = zipBytes(zipBytes)
        if (payload.isEmpty()) return emptyList()
        val names = ArrayList<String>()
        ZipInputStream(ByteArrayInputStream(payload)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                names.add(entry.name)
                zis.closeEntry()
            }
        }
        return names
    }

    /**
     * Reads a single entry out of [zipBytes] as UTF-8 (or `null` when absent).
     * Path lookup is case-sensitive and traversal-safe.
     */
    fun readEntryText(zipBytes: ByteArray, entryPath: String): String? {
        val wanted = entryPath.replace('\\', '/').trimStart('/')
        if (wanted.isEmpty() || wanted.contains("..")) return null
        val payload = zipBytes(zipBytes)
        if (payload.isEmpty()) return null
        ZipInputStream(ByteArrayInputStream(payload)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory && entry.name.replace('\\', '/') == wanted) {
                    return zis.readBytes().toString(Charsets.UTF_8)
                }
                zis.closeEntry()
            }
        }
        return null
    }

    private fun resolveEntryPath(root: File, rootPrefix: String, entryName: String): File {
        var name = entryName.replace('\\', '/')

        // Reject anything that is structurally an absolute path or an escape.
        if (name.startsWith("/")) {
            throw SecurityException("Zip-Slip blocked: absolute entry name '$entryName'")
        }
        if (name.length >= 2 && name[1] == ':' && name[0].isLetter()) {
            throw SecurityException("Zip-Slip blocked: drive-qualified entry name '$entryName'")
        }
        if (name.split('/').any { it == ".." }) {
            throw SecurityException("Zip-Slip blocked: traversal segment in '$entryName'")
        }

        name = name.trimStart('/')
        val candidate = File(root, name)
        val canonical = candidate.canonicalFile
        if (canonical.path != root.path && !canonical.path.startsWith(rootPrefix)) {
            throw SecurityException("Zip-Slip blocked: '$entryName' resolves outside the destination")
        }
        return canonical
    }

    private fun readUInt32LE(bytes: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 4 > bytes.size) {
            throw CrxFormatException("Cannot read uint32 at offset $offset (size=${bytes.size})")
        }
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
    }

    private fun ByteArray?.contentEqualsNullable(other: ByteArray?): Boolean = when {
        this == null && other == null -> true
        this == null || other == null -> false
        else -> this.contentEquals(other)
    }
}
