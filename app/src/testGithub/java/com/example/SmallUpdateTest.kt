package com.example

import com.example.update.BinaryPatch
import com.example.update.ReleaseChange
import com.example.update.ReleaseFile
import com.example.update.ReleaseFiles
import com.example.update.rebuildApk
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmallUpdateTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String, bytes: ByteArray) = File(folder.root, name).apply { writeBytes(bytes) }

    /** Made by the real tool the release script uses (bsdiff4), see src/testGithub/resources. */
    private fun resource(name: String) = file(name, javaClass.getResourceAsStream("/update/$name")!!.readBytes())

    @Test
    fun aRealPatchRebuildsTheExactFile() {
        val output = ByteArrayOutputStream()
        BinaryPatch.apply(resource("old.bin"), resource("small.patch"), output)
        assertArrayEquals(resource("new.bin").readBytes(), output.toByteArray())
    }

    @Test
    fun aPatchForAnotherFileNeverPassesAsTheRelease() {
        val new = resource("new.bin")
        val released = ReleaseFile("LiveSub.apk", new.length(), sha256Of(new))
        val output = ByteArrayOutputStream()
        rebuildApk(resource("old.bin"), resource("small.patch"), released, output)
        assertEquals(new.length(), output.size().toLong())

        val otherOld = file("other.bin", resource("old.bin").readBytes().also { it[1_000] = (it[1_000] + 1).toByte() })
        assertThrows(IOException::class.java) { rebuildApk(otherOld, resource("small.patch"), released, ByteArrayOutputStream()) }
        val shorter = file("shorter.bin", resource("old.bin").readBytes().copyOf(5_000))
        assertThrows(IOException::class.java) { rebuildApk(shorter, resource("small.patch"), released, ByteArrayOutputStream()) }
    }

    @Test
    fun aDamagedPatchIsRefused() {
        val old = resource("old.bin")
        val good = resource("small.patch").readBytes()
        val damaged = listOf(
            ByteArray(0), "<html>".toByteArray(), good.copyOf(40), good.copyOf(good.size / 2),
            good.copyOf().also { it[0] = 'X'.code.toByte() }, good.copyOf().also { it[15] = -1 }, good.copyOf().also { it[40] = (it[40] + 1).toByte() }
        )
        for ((index, bytes) in damaged.withIndex()) {
            assertThrows("damaged patch $index", IOException::class.java) { BinaryPatch.apply(old, file("damaged.patch", bytes), ByteArrayOutputStream()) }
        }
    }

    @Test
    fun aPatchCannotPromiseMoreThanTheNewSize() {
        fun packed(bytes: ByteArray) = ByteArrayOutputStream().also { out -> BZip2CompressorOutputStream(out).use { it.write(bytes) } }.toByteArray()
        fun numbers(vararg values: Long) = ByteBuffer.allocate(values.size * 8).order(ByteOrder.LITTLE_ENDIAN).apply { values.forEach { putLong(it) } }.array()
        val control = packed(numbers(0, 1_000_000, 0))
        val diff = packed(ByteArray(0))
        val patch = "BSDIFF40".toByteArray() + numbers(control.size.toLong(), diff.size.toLong(), 10) + control + diff + packed(ByteArray(1_000_000))
        val output = ByteArrayOutputStream()
        assertThrows(IOException::class.java) { BinaryPatch.apply(file("old", ByteArray(10)), file("patch", patch), output) }
        assertEquals(0, output.size())
    }

    private fun json(versionCode: Int) = """{"version": "9.9.9", "versionCode": $versionCode,
        "apk": {"file": "LiveSub-v9.9.9.apk", "size": 71000000, "sha256": "aa"},
        "patches": [{"fromVersionCode": 13, "fromSha256": "old", "file": "LiveSub-v1.7.0-to-v9.9.9.patch", "size": 900000, "sha256": "bb"}]}"""

    @Test
    fun thePatchIsChosenByTheInstalledFile() {
        val files = ReleaseFiles.parse(json(999))
        assertEquals(ReleaseFile("LiveSub-v1.7.0-to-v9.9.9.patch", 900_000, "bb"), files.patchFor("old"))
        assertNull("another build, such as a debug one, gets the full app", files.patchFor("something else"))
        assertEquals(71_000_000L, files.apk.size)
    }

    @Test
    fun whatIsNewIsReadWhenTheReleaseNamesIt() {
        assertEquals(emptyList<ReleaseChange>(), ReleaseFiles.parse(json(999)).changes)
        val named = json(999).replaceFirst("{", """{"changes": [{"text": "Big", "major": true}, {"text": "Small", "major": false}], """)
        assertEquals(listOf(ReleaseChange("Big", true), ReleaseChange("Small", false)), ReleaseFiles.parse(named).changes)
    }

    @Test
    fun aWrongUpdateFileIsRefused() {
        assertThrows(IOException::class.java) { ReleaseFiles.parse("<html>") }
        assertThrows(IOException::class.java) { ReleaseFiles.parse("{}") }
        assertThrows("never back to an older version", IOException::class.java) { ReleaseFiles.parse(json(BuildConfig.VERSION_CODE)) }
    }
}
