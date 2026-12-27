package com.example

import java.io.File
import java.security.MessageDigest

/** The file's SHA-256, in small hex letters. */
fun sha256Of(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.toHex()
}

fun MessageDigest.toHex(): String = digest().joinToString("") { "%02x".format(it) }
