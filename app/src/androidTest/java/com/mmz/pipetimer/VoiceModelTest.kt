package com.mmz.pipetimer

import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.zip.CRC32

class VoiceModelTest {
    @Test
    fun missingAndCorruptFilesAreReplacedFromTheArchive() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(app.cacheDir, UUID.randomUUID().toString())
        val context = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir() = root
        }
        val name = "vosk-model-small-ru-0.22"
        val directory = File(root, name)
        val model = File(directory, "am/final.mdl")
        val config = File(directory, "conf/model.conf")
        try {
            assertTrue(directory.mkdirs())
            VoiceCommands.openModel(context).close()
            assertTrue(model.isFile)
            val expected = config.readBytes()
            config.writeBytes(ByteArray(expected.size))
            VoiceCommands.openModel(context).close()
            assertTrue(expected.contentEquals(config.readBytes()))

            val checksums = app.assets.open("$name.crc32").bufferedReader().use { it.readLines() }
                .associate { it.substringAfter(' ') to it.substringBefore(' ').toLong() }
            val actual = directory.walkTopDown().filter { it.isFile }.associate { file ->
                val crc = CRC32()
                file.inputStream().use { stream ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        crc.update(buffer, 0, count)
                    }
                }
                file.relativeTo(directory).path to crc.value
            }
            assertEquals(checksums, actual)
        } finally {
            root.deleteRecursively()
        }
    }
}
