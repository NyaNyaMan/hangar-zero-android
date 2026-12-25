package com.hangarzero.android.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hangarzero.android.HangarZeroApp
import com.hangarzero.android.core.MediaStoreSaver
import com.hangarzero.android.engine.CodecBackend
import com.hangarzero.android.engine.CodecCapability
import com.hangarzero.android.engine.CodecCapabilityProber
import com.hangarzero.android.engine.CompressAudioStrategy
import com.hangarzero.android.engine.CompressQualityPreset
import com.hangarzero.android.engine.FpsCap
import com.hangarzero.android.engine.ResolutionCap
import com.hangarzero.android.engine.VideoCodecType
import com.hangarzero.android.engine.VideoCompressor
import com.hangarzero.android.engine.VideoMetadata
import com.hangarzero.android.service.TaskForegroundService
import com.hangarzero.android.service.TaskSpec
import com.hangarzero.android.ui.components.HzBadge
import com.hangarzero.android.ui.components.HzBadgeTone
import com.hangarzero.android.ui.components.HzCard
import com.hangarzero.android.ui.components.HzOutlineButton
import com.hangarzero.android.ui.components.HzPrimaryButton
import com.hangarzero.android.ui.components.HzSegmentedControl
import com.hangarzero.android.ui.theme.LocalHangarColors
import com.hangarzero.android.ui.theme.MonoTabularStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun VideoCompressScreen(
    onBack: () -> Unit,
    onTaskSubmitted: () -> Unit,
) {
    val c = LocalHangarColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var capabilities by remember { mutableStateOf<Map<VideoCodecType, CodecCapability>>(emptyMap()) }
    var probing by remember { mutableStateOf(true) }
    var selectedCodec by remember { mutableStateOf(VideoCodecType.H264) }
    var qualityPreset by remember { mutableStateOf(CompressQualityPreset.BALANCED) }
    var resolutionCap by remember { mutableStateOf(ResolutionCap.ORIGINAL) }
    var fpsCap by remember { mutableStateOf(FpsCap.ORIGINAL) }
    var audioStrategy by remember { mutableStateOf(CompressAudioStrategy.COPY) }
    var advancedExpanded by remember { mutableStateOf(false) }
    var customBitrateText by remember { mutableStateOf("") }
    var customCrfText by remember { mutableStateOf("") }

    var videoMeta by remember { mutableStateOf<VideoMetadata?>(null) }
    var metaError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        probing = true
        val probed = withContext(Dispatchers.IO) {
            // Ensure bundled ffmpeg binary is unpacked so software encoder probing is accurate.
            runCatching { (context.applicationContext as? HangarZeroApp)?.engineManager?.ensureInitialized() }
            CodecCapabilityProber.probe(context)
        }
        capabilities = probed
        val firstSupported = VideoCodecType.entries.firstOrNull { probed[it]?.isSupported == true }
        if (firstSupported != null && probed[selectedCodec]?.isSupported != true) {
            selectedCodec = firstSupported
        }
        probing = false
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                metaError = null
                runCatching {
                    withContext(Dispatchers.IO) {
                        VideoCompressor.probeVideoMetadata(context, uri)
                    }
                }.onSuccess { meta ->
                    videoMeta = meta
                }.onFailure { err ->
                    metaError = "读取视频信息失败: ${err.message ?: "unknown"}"
                }
            }
        }
    }

    val activeCap = capabilities[selectedCodec]

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回",
                        tint = c.textPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column {
                    Text(
                        text = "视频压制",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.textPrimary,
                    )
                    Text(
                        text = "动态探测本机硬编与内置 FFmpeg 软编能力",
                        fontSize = 11.sp,
                        color = c.textSecondary,
                    )
                }
            }
        }

        // Source video picker + metadata card
        item {
            HzCard {
                if (videoMeta == null) {
                    HzPrimaryButton(
                        text = "选择待压制视频",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { videoPicker.launch(arrayOf("video/*")) },
                    )
                } else {
                    val meta = videoMeta!!
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = meta.displayName,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = c.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "${meta.displayWidth}×${meta.displayHeight} · ${String.format("%.1f", meta.durationSeconds)}s · ${String.format("%.0f", meta.fps)}fps · ${MediaStoreSaver.formatBytes(meta.fileSizeBytes)}",
                                style = MonoTabularStyle,
                                color = c.textMuted,
                            )
                        }
                        HzOutlineButton(
                            text = "重选",
                            onClick = { videoPicker.launch(arrayOf("video/*")) },
                        )
                    }
                }
                if (metaError != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = metaError.orEmpty(), fontSize = 11.sp, color = c.danger)
                }
            }
        }

        // Codec selector cards with probed backend badges
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (probing) "编码格式（正在探测设备能力...）" else "编码格式",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = c.textSecondary,
                )
                VideoCodecType.entries.forEach { codec ->
                    val cap = capabilities[codec]
                    val supported = cap?.isSupported == true
                    val selected = codec == selectedCodec && supported
                    val badgeTone = when (cap?.backend) {
                        CodecBackend.HARDWARE -> HzBadgeTone.SUCCESS
                        CodecBackend.SOFTWARE_ONLY -> HzBadgeTone.ACCENT
                        else -> HzBadgeTone.NEUTRAL
                    }
                    val badgeText = when {
                        probing -> "探测中"
                        cap != null -> cap.backend.badgeLabel
                        else -> "未知"
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = supported) { selectedCodec = codec },
                        shape = RoundedCornerShape(6.dp),
                        color = c.bgSurface,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) c.accent else c.borderSubtle,
                        ),
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text(
                                    text = "${codec.label} · ${codec.subtitle}",
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (supported || probing) c.textPrimary else c.textMuted,
                                )
                                if (cap?.backend == CodecBackend.SOFTWARE_ONLY && cap.ffmpegSoftwareEncoder != null) {
                                    Text(
                                        text = "回退软编 (${cap.ffmpegSoftwareEncoder})，长视频耗时较长",
                                        fontSize = 11.sp,
                                        color = c.textMuted,
                                    )
                                }
                            }
                            HzBadge(text = badgeText, tone = badgeTone)
                        }
                    }
                }
            }
        }

        // High-frequency compression params
        item {
            HzCard {
                Text(text = "画质预设", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.textPrimary)
                Spacer(modifier = Modifier.height(6.dp))
                HzSegmentedControl(
                    options = CompressQualityPreset.entries.map { it to it.label },
                    selected = qualityPreset,
                    onSelect = { qualityPreset = it },
                )

                Spacer(modifier = Modifier.height(10.dp))
                Text(text = "分辨率上限", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.textPrimary)
                Spacer(modifier = Modifier.height(6.dp))
                HzSegmentedControl(
                    options = ResolutionCap.entries.map { it to it.label },
                    selected = resolutionCap,
                    onSelect = { resolutionCap = it },
                )

                Spacer(modifier = Modifier.height(10.dp))
                Text(text = "帧率上限", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.textPrimary)
                Spacer(modifier = Modifier.height(6.dp))
                HzSegmentedControl(
                    options = FpsCap.entries.map { it to it.label },
                    selected = fpsCap,
                    onSelect = { fpsCap = it },
                )

                Spacer(modifier = Modifier.height(10.dp))
                Text(text = "音频策略", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.textPrimary)
                Spacer(modifier = Modifier.height(6.dp))
                HzSegmentedControl(
                    options = CompressAudioStrategy.entries.map { it to it.label },
                    selected = audioStrategy,
                    onSelect = { audioStrategy = it },
                )

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { advancedExpanded = !advancedExpanded }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "高级参数（自定义码率 / CRF）",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.textSecondary,
                    )
                    Icon(
                        imageVector = if (advancedExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = c.textMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }

                if (advancedExpanded) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = customBitrateText,
                            onValueChange = { customBitrateText = it.filter(Char::isDigit).take(6) },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("目标码率 (kbps)", fontSize = 11.sp) },
                            placeholder = { Text("自动", style = MonoTabularStyle, color = c.textMuted) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(6.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = c.accent,
                                unfocusedBorderColor = c.borderSubtle,
                                focusedContainerColor = c.bgSubtle,
                                unfocusedContainerColor = c.bgSubtle,
                                focusedTextColor = c.textPrimary,
                                unfocusedTextColor = c.textPrimary,
                            ),
                        )
                        OutlinedTextField(
                            value = customCrfText,
                            onValueChange = { customCrfText = it.filter(Char::isDigit).take(2) },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("CRF (软编生效)", fontSize = 11.sp) },
                            placeholder = {
                                Text(
                                    qualityPreset.crfFor(selectedCodec).toString(),
                                    style = MonoTabularStyle,
                                    color = c.textMuted,
                                )
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(6.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = c.accent,
                                unfocusedBorderColor = c.borderSubtle,
                                focusedContainerColor = c.bgSubtle,
                                unfocusedContainerColor = c.bgSubtle,
                                focusedTextColor = c.textPrimary,
                                unfocusedTextColor = c.textPrimary,
                            ),
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "留空则按画质预设自动计算；硬件编码使用目标码率（VBR），软编优先使用 CRF。",
                        fontSize = 11.sp,
                        color = c.textMuted,
                    )
                }
            }
        }

        item {
            val canSubmit = videoMeta != null && !probing && activeCap?.isSupported == true
            HzPrimaryButton(
                text = if (activeCap?.backend == CodecBackend.SOFTWARE_ONLY) "开始软编压制" else "开始压制",
                enabled = canSubmit,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val meta = videoMeta ?: return@HzPrimaryButton
                    val customBitrate = customBitrateText.toIntOrNull()?.takeIf { it > 0 }
                    val customCrf = customCrfText.toIntOrNull()?.coerceIn(10, 51)
                    TaskForegroundService.enqueueTask(
                        context,
                        TaskSpec.VideoCompress(
                            videoUri = meta.uri,
                            title = "压制 ${meta.displayName}",
                            codec = selectedCodec,
                            qualityPreset = qualityPreset,
                            resolutionCap = resolutionCap,
                            fpsCap = fpsCap,
                            audioStrategy = audioStrategy,
                            customBitrateKbps = customBitrate,
                            customCrf = customCrf,
                        ),
                    )
                    onTaskSubmitted()
                },
            )
        }
    }
}
