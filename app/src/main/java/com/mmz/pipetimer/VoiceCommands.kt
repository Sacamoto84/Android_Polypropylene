package com.mmz.pipetimer

import android.Manifest
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import androidx.annotation.RequiresPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipInputStream

internal enum class TimerVoiceCommand(val running: Boolean) {
    START(true),
    STOP(false);

    companion object {
        fun fromText(text: String): TimerVoiceCommand? = when (text) {
            "старт" -> START
            "стоп" -> STOP
            else -> null
        }
    }
}

internal object VoiceCommands {
    private const val MODEL_NAME = "vosk-model-small-ru-0.22"
    private const val SAMPLE_RATE = 16_000
    private const val GRAMMAR = """["старт", "стоп", "[unk]"]"""
    private val session = Mutex()

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    suspend fun listen(
        context: Context,
        onMicrophoneState: (silenced: Boolean) -> Unit,
        onCommand: (TimerVoiceCommand) -> Unit
    ) = withContext(Dispatchers.IO) {
        // A recreated activity waits until the previous session releases the microphone.
        session.withLock {
            openModel(context).use { model ->
                ensureActive()
                Recognizer(model, SAMPLE_RATE.toFloat(), GRAMMAR).use { recognizer ->
                    val buffer = ShortArray(SAMPLE_RATE / 10)
                    val minBuffer = AudioRecord.getMinBufferSize(
                        SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                    )
                    check(minBuffer > 0) { "Microphone format is unsupported" }
                    ensureActive()
                    val recorder = AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                        maxOf(minBuffer, buffer.size * Short.SIZE_BYTES * 2)
                    )
                    try {
                        check(recorder.state == AudioRecord.STATE_INITIALIZED)
                        ensureActive()
                        recorder.startRecording()
                        check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                        val audio = context.getSystemService(AudioManager::class.java)
                        var silenced: Boolean? = null

                        while (true) {
                            ensureActive()
                            val count = recorder.read(buffer, 0, buffer.size)
                            check(count > 0) { "Microphone read failed: $count" }
                            // Android can deliver silence while the recorder is still recording.
                            val muted = audio.isMicrophoneMute || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                                recorder.activeRecordingConfiguration?.isClientSilenced == true)
                            if (muted != silenced) {
                                silenced = muted
                                if (muted) recognizer.reset()
                                withContext(Dispatchers.Main) { onMicrophoneState(muted) }
                            }
                            if (muted) continue
                            if (recognizer.acceptWaveForm(buffer, count)) {
                                val text = JSONObject(recognizer.result).optString("text")
                                val command = TimerVoiceCommand.fromText(text)
                                if (command != null) {
                                    withContext(Dispatchers.Main) { onCommand(command) }
                                }
                            }
                        }
                    } finally {
                        recorder.release()
                    }
                }
            }
        }
    }

    internal suspend fun openModel(context: Context): Model {
        val directory = File(context.noBackupFilesDir, MODEL_NAME)
        if (directory.isDirectory) {
            try {
                if (modelIsIntact(context, directory)) {
                    currentCoroutineContext().ensureActive()
                    return Model(directory.path)
                }
            } catch (_: IOException) {
                // Retry a failed cache read or native model load once from the bundled archive.
            }
        }
        currentCoroutineContext().ensureActive()
        unpackModel(context, directory)
        currentCoroutineContext().ensureActive()
        return Model(directory.path)
    }

    // Check every cached file before passing it to the native recognizer.
    private suspend fun modelIsIntact(context: Context, directory: File): Boolean {
        val buffer = ByteArray(64 * 1024)
        val checksums = context.assets.open("$MODEL_NAME.crc32").bufferedReader().use { it.readLines() }
        return checksums.isNotEmpty() && checksums.all { line ->
            val file = File(directory, line.substringAfter(' '))
            if (!file.isFile) return@all false
            val crc = CRC32()
            file.inputStream().use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    crc.update(buffer, 0, count)
                }
            }
            crc.value == line.substringBefore(' ').toLong()
        }
    }

    private suspend fun unpackModel(context: Context, directory: File) {
        val temporary = File(context.noBackupFilesDir, "$MODEL_NAME.unpacking")
        check(temporary.deleteRecursively()) { "Could not clear unfinished model extraction" }
        try {
            ZipInputStream(context.assets.open("$MODEL_NAME.zip").buffered()).use { archive ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val entry = archive.nextEntry ?: break
                    if (entry.isDirectory) continue
                    check(entry.name.startsWith("$MODEL_NAME/"))
                    val file = File(temporary, entry.name.substringAfter('/')).canonicalFile
                    check(file.path.startsWith(temporary.canonicalPath + File.separator))
                    file.parentFile?.mkdirs()
                    file.outputStream().use { archive.copyTo(it) }
                }
            }
            currentCoroutineContext().ensureActive()
            check(directory.deleteRecursively()) { "Could not replace the damaged voice model" }
            check(temporary.renameTo(directory)) { "Could not finish unpacking the voice model" }
        } finally {
            temporary.deleteRecursively()
        }
    }
}
