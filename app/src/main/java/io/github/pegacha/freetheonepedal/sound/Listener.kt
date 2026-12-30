package io.github.pegacha.freetheonepedal.sound

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import io.github.pegacha.freetheonepedal.nam.PitchFinder
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** What was heard, and whether through the pedal or the phone's microphone. */
data class Heard(val pitch: Float?, val fromPedal: Boolean)

/** Listens to the pedal over USB, or to the room if there is none or with [microphone]. Needs the microphone permission either way. */
@SuppressLint("MissingPermission")
fun listen(context: Context, microphone: Boolean): Flow<Heard> = flow {
    val audio = context.getSystemService(AudioManager::class.java)
    val inputs = audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
    val pedal = inputs.takeIf { !microphone }
        ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
    val raw = audio.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
    val format = AudioFormat.Builder().setSampleRate(PitchFinder.RATE).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
    val recorder = try {
        AudioRecord.Builder()
            .setAudioSource(if (raw) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(format)
            .setBufferSizeInBytes(PitchFinder.RATE)
            .build()
    } catch (e: UnsupportedOperationException) {
        throw IOException("The microphone isn't available", e)
    }
    try {
        // Android would take the pedal by itself when it is plugged in.
        (pedal ?: inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC })?.let(recorder::setPreferredDevice)
        recorder.startRecording()
        val finder = PitchFinder()
        val sound = FloatArray(PitchFinder.RATE / 20)
        while (true) {
            val count = recorder.read(sound, 0, sound.size, AudioRecord.READ_BLOCKING)
            if (count <= 0) throw IOException("The microphone isn't available")
            finder.hear(sound, count)
            emit(Heard(finder.find(), fromPedal = pedal != null && recorder.routedDevice?.id == pedal.id))
        }
    } catch (e: IllegalStateException) {
        throw IOException("The microphone isn't available", e)
    } finally {
        recorder.release()
    }
}.flowOn(Dispatchers.Default)
