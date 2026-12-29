package com.aks.voicechanger

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

data class GirlPreset(
    val id: Int,
    val name: String,
    val pitchSemitones: Float,
    val rateRatio: Float,
    val tag: String
)

val tenGirlPresets = listOf(
    GirlPreset(1, "Sweet Angel", 4.5f, 1.12f, "Warm HD Clarity"),
    GirlPreset(2, "Cute Teen", 5.5f, 1.18f, "Crisp Highs"),
    GirlPreset(3, "Soft Whisper", 4.0f, 0.98f, "Airy Breath"),
    GirlPreset(4, "Energetic Girl", 5.0f, 1.22f, "Punchy EQ"),
    GirlPreset(5, "Calm & Gentle", 3.5f, 1.04f, "Smooth Formant"),
    GirlPreset(6, "Bubbly Princess", 6.0f, 1.24f, "Playful Bright"),
    GirlPreset(7, "Studio HD Female", 4.2f, 1.08f, "Broadcast Clear"),
    GirlPreset(8, "Velvet Voice", 3.8f, 1.02f, "Rich Warmth"),
    GirlPreset(9, "Shy Cute Girl", 5.2f, 1.10f, "Soft Attack"),
    GirlPreset(10, "Radio RJ Girl", 4.8f, 1.14f, "Balanced Crisp")
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                AksVoiceChangerScreen()
            }
        }
    }
}

@Composable
fun AksVoiceChangerScreen() {
    val context = LocalContext.current
    var selectedIndex by remember { mutableIntStateOf(0) }
    var isPreviewActive by remember { mutableStateOf(false) }
    var isRecording by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("Ready - Headphones for Preview") }
    var lastClipFile by remember { mutableStateOf<File?>(null) }

    val previewRunning = remember { AtomicBoolean(false) }
    val recordRunning = remember { AtomicBoolean(false) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        statusText = if (granted) "Mic permission granted" else "Mic permission required"
    }

    fun hasMicPermission(): Boolean {
        val ok = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!ok) {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
        return ok
    }

    fun stopPreview() {
        previewRunning.set(false)
        isPreviewActive = false
        statusText = "Preview stopped"
    }

    fun startPreview(preset: GirlPreset) {
        if (!hasMicPermission()) return
        stopPreview()
        previewRunning.set(true)
        isPreviewActive = true
        statusText = "Live Preview: ${preset.name} (+${preset.pitchSemitones} st)"

        thread(start = true) {
            val sampleRate = 44100
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(2048)

            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            if (NoiseSuppressor.isAvailable()) {
                NoiseSuppressor.create(recorder.audioSessionId)?.enabled = true
            }
            if (AcousticEchoCanceler.isAvailable()) {
                AcousticEchoCanceler.create(recorder.audioSessionId)?.enabled = true
            }

            val track = AudioTrack.Builder()
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            val inShorts = ShortArray(minBuf)
            val pitchScale = preset.rateRatio.coerceIn(0.85f, 1.35f)
            try {
                recorder.startRecording()
                track.play()
                while (previewRunning.get()) {
                    val read = recorder.read(inShorts, 0, inShorts.size)
                    if (read > 0) {
                        val outCount = (read / pitchScale).toInt().coerceAtLeast(1)
                        val outShorts = ShortArray(outCount)
                        for (i in 0 until outCount) {
                            val srcIdx = ((i * pitchScale).toInt()).coerceAtMost(read - 1)
                            outShorts[i] = inShorts[srcIdx]
                        }
                        track.write(outShorts, 0, outShorts.size)
                    }
                }
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                runCatching { track.stop() }
                runCatching { track.release() }
            }
        }
    }

    fun recordClip(preset: GirlPreset) {
        if (!hasMicPermission() || recordRunning.get()) return
        recordRunning.set(true)
        isRecording = true
        statusText = "Recording 5s HD clip (${preset.name})..."

        thread(start = true) {
            val sampleRate = 44100
            val channelConfig = AudioFormat.CHANNEL_IN_MONO
            val audioFormat = AudioFormat.ENCODING_PCM_16BIT
            val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
                .coerceAtLeast(2048)

            val recorder = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfig,
                audioFormat,
                minBuf * 2
            )
            val outFile = File(context.cacheDir, "aks_${preset.id}_voice.pcm")
            val pitchScale = preset.rateRatio.coerceIn(0.85f, 1.35f)

            try {
                FileOutputStream(outFile).use { fos ->
                    recorder.startRecording()
                    val startMs = System.currentTimeMillis()
                    val buf = ShortArray(minBuf)
                    while (System.currentTimeMillis() - startMs < 5000L) {
                        val read = recorder.read(buf, 0, buf.size)
                        if (read > 0) {
                            val outCount = (read / pitchScale).toInt().coerceAtLeast(1)
                            val bb = ByteBuffer.allocate(outCount * 2).order(ByteOrder.LITTLE_ENDIAN)
                            for (i in 0 until outCount) {
                                val srcIdx = ((i * pitchScale).toInt()).coerceAtMost(read - 1)
                                bb.putShort(buf[srcIdx])
                            }
                            fos.write(bb.array())
                        }
                    }
                }
                lastClipFile = outFile
                statusText = "Saved: ${outFile.name} (tap Share WhatsApp)"
            } catch (e: Exception) {
                statusText = "Record error: ${e.message}"
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                recordRunning.set(false)
                isRecording = false
            }
        }
    }

    fun shareToWhatsApp() {
        val file = lastClipFile ?: run {
            statusText = "Pehle Record HD clip banayein"
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "audio/*"
            putExtra(Intent.EXTRA_STREAM, Uri.fromFile(file))
            setPackage("com.whatsapp")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(intent)
        }.onFailure {
            context.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = "audio/*"
                        putExtra(Intent.EXTRA_STREAM, Uri.fromFile(file))
                    },
                    "Share Voice Clip"
                )
            )
        }
    }

    fun startOverlayBubble() {
        if (!Settings.canDrawOverlays(context)) {
            statusText = "Allow Display over other apps permission"
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            context.startActivity(intent)
            return
        }
        val preset = tenGirlPresets[selectedIndex]
        val svc = Intent(context, OverlayBubbleService::class.java).apply {
            putExtra("preset_name", preset.name)
        }
        ContextCompat.startForegroundService(context, svc)
        statusText = "Floating AKS Bubble active (${preset.name})"
    }

    DisposableEffect(Unit) {
        onDispose { previewRunning.set(false) }
    }

    val currentPreset = tenGirlPresets[selectedIndex]
    val bgBrush = Brush.verticalGradient(
        listOf(Color(0xFF0A0A12), Color(0xFF1A0D2E), Color(0xFF0A0A12))
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(bgBrush)
            .padding(16.dp),
        contentPadding = PaddingValues(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text(
                    "AKS VOICE CHANGER",
                    color = Color(0xFF00F5D4),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "10 Young Girl Presets • NS/AEC Ready",
                    color = Color(0xFFFF2E93),
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(6.dp))
                Text(statusText, color = Color.White, fontSize = 12.sp)
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { if (isPreviewActive) stopPreview() else startPreview(currentPreset) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7B2CBF))
                ) {
                    Text(if (isPreviewActive) "Stop Preview" else "Live Preview")
                }
                Button(
                    onClick = { recordClip(currentPreset) },
                    enabled = !isRecording,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF2E93))
                ) {
                    Text(if (isRecording) "Recording..." else "Record 5s")
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { shareToWhatsApp() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Share WhatsApp", color = Color(0xFF00F5D4))
                }
                Button(
                    onClick = { startOverlayBubble() },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00A896))
                ) {
                    Text("AKS Bubble", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }
        }

        item {
            Text(
                "10 HD Girl Presets (Selected: ${currentPreset.name})",
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp
            )
        }

        itemsIndexed(tenGirlPresets) { index, preset ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (selected) Color(0xFF2D144D) else Color(0xFF141424))
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) Color(0xFFFF2E93) else Color(0xFF2E2E4A),
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable {
                        selectedIndex = index
                        if (isPreviewActive) startPreview(preset)
                    }
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("#${preset.id} ${preset.name}", color = Color.White, fontWeight = FontWeight.Bold)
                        Text(preset.tag, color = Color(0xFFB8B8D2), fontSize = 12.sp)
                    }
                    Text("+${preset.pitchSemitones} st", color = Color(0xFF00F5D4), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
