package com.example.asr

import com.example.toHex
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.DigestInputStream
import java.security.MessageDigest

/**
 * Unpacks the files named in [wanted] from a .tar.bz2 into [target]; archives also hold test audio
 * and bigger variants. [checkActive] throws to stop it. Returns the SHA-256 of the whole archive.
 */
fun unpackModelArchive(
    archive: File,
    target: File,
    wanted: Set<String>,
    checkActive: () -> Unit = {},
    onProgress: (fileName: String, progress: Float) -> Unit = { _, _ -> }
): String {
    val targetRoot = target.canonicalPath + File.separator
    val buffer = ByteArray(64 * 1024)
    var currentName = ""
    val digest = MessageDigest.getInstance("SHA-256")
    val archiveInput = ProgressInputStream(DigestInputStream(FileInputStream(archive), digest), archive.length(), { percent ->
        checkActive()
        onProgress(currentName, percent / 100f)
    })
    archiveInput.use { input ->
        val tar = TarArchiveInputStream(BZip2CompressorInputStream(input))
        while (true) {
            val entry = tar.nextEntry ?: break
            val file = File(target, entry.name)
            // Protect against Zip/Tar Slip vulnerability
            if (!file.canonicalPath.startsWith(targetRoot) && file.canonicalPath != target.canonicalPath) {
                throw SecurityException("Archive entry is outside of its folder: ${entry.name}")
            }
            if (entry.isDirectory || file.name !in wanted) continue
            file.parentFile?.mkdirs()
            currentName = file.name
            FileOutputStream(file).use { output ->
                while (true) {
                    checkActive()
                    val count = tar.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
        }
        // The tar ends before its padding does; the checksum needs every byte
        while (input.read(buffer) >= 0) checkActive()
    }
    return digest.toHex()
}
