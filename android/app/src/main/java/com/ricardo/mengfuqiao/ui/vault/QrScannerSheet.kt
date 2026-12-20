package com.ricardo.mengfuqiao.ui.vault

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.EnumMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 二维码扫描（全屏）：CameraX Preview + ImageAnalysis，ZXing core 纯本地解码，零网络。
 *
 * - CAMERA 运行时权限只在本组件打开（进入组合）时申请，不提前索取；
 *   被拒绝时显示说明，并提示可关闭后手动输入，也可去系统设置开启后返回（返回时自动复查）。
 * - 扫到文本后原样回调 [onScanned] 并关闭（随后调用 [onDismiss]，调用方应保证其幂等）。
 *   `otpauth://` 与 `otpauth-migration://` 都不做任何解析/改写，解析由调用方负责。
 * - 扫码内容可能含密钥：不落盘、不进日志、不回显到界面。
 *
 * 用法：
 * ```
 * if (showScanner) {
 *     QrScannerSheet(
 *         onDismiss = { showScanner = false },
 *         onScanned = { text -> /* 解析 otpauth / otpauth-migration */ }
 *     )
 * }
 * ```
 */
@Composable
fun QrScannerSheet(
    onDismiss: () -> Unit,
    onScanned: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentOnScanned by rememberUpdatedState(onScanned)

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    // 是否已经申请过且被拒绝（用于区分“尚未申请”与“被拒绝后显示说明”）
    var permissionDenied by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    // 保证 onScanned 只回调一次（分析线程可能连续命中多帧）
    val delivered = remember { AtomicBoolean(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        permissionDenied = !granted
    }

    // 只在打开扫码时申请权限
    LaunchedEffect(Unit) {
        if (!hasPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // 从系统设置返回时复查权限（用户可能刚在设置里开启）
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    hasPermission = true
                    permissionDenied = false
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Dialog(
        onDismissRequest = { currentOnDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            when {
                hasPermission && cameraError == null -> {
                    QrCameraPreview(
                        onScannedText = { text ->
                            if (delivered.compareAndSet(false, true)) {
                                currentOnScanned(text)
                                currentOnDismiss()
                            }
                        },
                        onCameraError = { message -> cameraError = message },
                        modifier = Modifier.fillMaxSize()
                    )
                    QrScanOverlay(modifier = Modifier.fillMaxSize())
                }

                cameraError != null -> QrScannerMessage(
                    title = "相机打开失败",
                    body = "${cameraError}\n\n可以关闭扫码，改用手动输入或粘贴 otpauth:// 链接添加。",
                    primaryLabel = "关闭，手动输入",
                    onPrimary = { currentOnDismiss() },
                    secondaryLabel = null,
                    onSecondary = null,
                    modifier = Modifier.fillMaxSize()
                )

                permissionDenied -> QrScannerMessage(
                    title = "需要相机权限才能扫码",
                    body = "扫码只在本机识别二维码内容，不联网、不保存画面。\n" +
                        "不授权也可以关闭扫码，改用手动输入密钥，或粘贴 otpauth:// 链接添加。",
                    primaryLabel = "重新申请权限",
                    onPrimary = {
                        permissionLauncher.launch(Manifest.permission.CAMERA)
                    },
                    secondaryLabel = "去系统设置开启",
                    onSecondary = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null)
                                )
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                else -> QrScannerMessage(
                    title = "正在申请相机权限…",
                    body = "授权后即可扫描 otpauth:// 或 otpauth-migration:// 二维码；\n" +
                        "也可以关闭扫码，改用手动输入。",
                    primaryLabel = "关闭，手动输入",
                    onPrimary = { currentOnDismiss() },
                    secondaryLabel = null,
                    onSecondary = null,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // 顶栏：标题 + 关闭（始终可用，含权限被拒/相机失败时）
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "扫描二维码",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp)
                )
                IconButton(onClick = { currentOnDismiss() }) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "关闭扫码",
                        tint = Color.White
                    )
                }
            }
        }
    }
}

/** 取景框 + 提示文案（叠加在预览之上，不拦截触摸）。 */
@Composable
private fun QrScanOverlay(modifier: Modifier = Modifier) {
    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(260.dp)
                    .border(2.dp, Color.White.copy(alpha = 0.9f), RoundedCornerShape(20.dp))
            )
            Spacer(Modifier.height(20.dp))
            Text(
                "将二维码放入框内",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "支持 otpauth:// 与 otpauth-migration://（Google Authenticator 迁移码）\n" +
                    "识别在本机完成，不联网、不保存画面",
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 13.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** 权限被拒 / 相机失败 / 等待授权时的说明页（深色底，与全屏扫码一致）。 */
@Composable
private fun QrScannerMessage(
    title: String,
    body: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String?,
    onSecondary: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.Rounded.QrCodeScanner,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.85f),
            modifier = Modifier.size(56.dp)
        )
        Spacer(Modifier.height(20.dp))
        Text(
            title,
            color = Color.White,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(12.dp))
        Text(
            body,
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(28.dp))
        Button(
            onClick = onPrimary,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(primaryLabel)
        }
        if (secondaryLabel != null && onSecondary != null) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onSecondary, modifier = Modifier.fillMaxWidth()) {
                Text(secondaryLabel, color = Color.White)
            }
        }
    }
}

/** CameraX 绑定状态持有者：处理“异步拿到 provider 前组件已销毁”的竞态。 */
private class QrCameraBinding {
    var provider: ProcessCameraProvider? = null
    var disposed: Boolean = false
}

@Composable
private fun QrCameraPreview(
    onScannedText: (String) -> Unit,
    onCameraError: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnScannedText by rememberUpdatedState(onScannedText)
    val currentOnCameraError by rememberUpdatedState(onCameraError)
    val binding = remember { QrCameraBinding() }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose {
            binding.disposed = true
            runCatching { binding.provider?.unbindAll() }
            analysisExecutor.shutdown()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            // COMPATIBLE（TextureView）在 Dialog/Compose 里比 PERFORMANCE（SurfaceView）更稳
            val previewView = PreviewView(ctx).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }

            val providerFuture = ProcessCameraProvider.getInstance(ctx)
            providerFuture.addListener(
                {
                    if (binding.disposed) return@addListener
                    runCatching {
                        val provider = providerFuture.get()
                        binding.provider = provider

                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }
                        val analysis = ImageAnalysis.Builder()
                            // 迁移码内容密集，分辨率太低解不出；优先 1280×720 附近
                            .setResolutionSelector(
                                ResolutionSelector.Builder()
                                    .setResolutionStrategy(
                                        ResolutionStrategy(
                                            Size(1280, 720),
                                            ResolutionStrategy
                                                .FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                        )
                                    )
                                    .build()
                            )
                            .setBackpressureStrategy(
                                ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
                            )
                            .build()
                            .also {
                                it.setAnalyzer(
                                    analysisExecutor,
                                    QrCodeAnalyzer { text ->
                                        // 分析在后台线程，回调切回主线程
                                        ContextCompat.getMainExecutor(ctx).execute {
                                            currentOnScannedText(text)
                                        }
                                    }
                                )
                            }

                        provider.unbindAll()
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis
                        )
                    }.onFailure {
                        if (!binding.disposed) {
                            currentOnCameraError("无法启动后置相机，请确认没有其他应用正在占用相机。")
                        }
                    }
                },
                ContextCompat.getMainExecutor(ctx)
            )
            previewView
        }
    )
}

/**
 * ZXing QR 解码器（只认 QR_CODE，含 otpauth / otpauth-migration）。
 * 逐帧取 Y 平面亮度数据，按 rotationDegrees 转正后解码；正相解不出再试反相（深色底二维码）。
 * 解码结果原样上抛，不做解析、不打日志。
 */
private class QrCodeAnalyzer(
    private val onResult: (String) -> Unit
) : ImageAnalysis.Analyzer {

    private val reader = MultiFormatReader().apply {
        val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java)
        hints[DecodeHintType.POSSIBLE_FORMATS] = listOf(BarcodeFormat.QR_CODE)
        hints[DecodeHintType.CHARACTER_SET] = "UTF-8"
        // 迁移码模块密集，TRY_HARDER 明显提高命中率；KEEP_ONLY_LATEST 已限制帧积压
        hints[DecodeHintType.TRY_HARDER] = true
        setHints(hints)
    }

    override fun analyze(image: ImageProxy) {
        try {
            val text = decode(image)
            if (!text.isNullOrBlank()) {
                onResult(text)
            }
        } catch (_: Exception) {
            // 单帧解码失败是常态（未对准/模糊），静默等下一帧；不记录帧内容
        } finally {
            image.close()
        }
    }

    private fun decode(image: ImageProxy): String? {
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0 || image.planes.isEmpty()) return null

        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val luminance = ByteArray(width * height)
        if (pixelStride == 1 && rowStride == width) {
            buffer.get(luminance, 0, luminance.size)
        } else {
            for (row in 0 until height) {
                val rowStart = row * rowStride
                if (pixelStride == 1) {
                    buffer.position(rowStart)
                    buffer.get(luminance, row * width, width)
                } else {
                    for (col in 0 until width) {
                        luminance[row * width + col] =
                            buffer.get(rowStart + col * pixelStride)
                    }
                }
            }
        }

        val rotated = rotateLuminance(luminance, width, height, image.imageInfo.rotationDegrees)
        val source = PlanarYUVLuminanceSource(
            rotated.data, rotated.width, rotated.height,
            0, 0, rotated.width, rotated.height, false
        )
        return tryDecode(source) ?: tryDecode(source.invert())
    }

    // 参数用 LuminanceSource：source.invert() 返回的是反相包装源，不是 PlanarYUVLuminanceSource
    private fun tryDecode(source: LuminanceSource): String? {
        return try {
            reader.decode(BinaryBitmap(HybridBinarizer(source))).text
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
    }

    private class RotatedLuminance(
        val data: ByteArray,
        val width: Int,
        val height: Int
    )

    /** 按顺时针角度转正亮度数据（CameraX 的 rotationDegrees 为 0/90/180/270）。 */
    private fun rotateLuminance(
        data: ByteArray,
        width: Int,
        height: Int,
        rotationDegrees: Int
    ): RotatedLuminance {
        return when ((rotationDegrees % 360 + 360) % 360) {
            90 -> {
                val out = ByteArray(data.size)
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        out[x * height + (height - 1 - y)] = data[y * width + x]
                    }
                }
                RotatedLuminance(out, height, width)
            }
            180 -> {
                val out = ByteArray(data.size)
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        out[(height - 1 - y) * width + (width - 1 - x)] =
                            data[y * width + x]
                    }
                }
                RotatedLuminance(out, width, height)
            }
            270 -> {
                val out = ByteArray(data.size)
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        out[(width - 1 - x) * height + y] = data[y * width + x]
                    }
                }
                RotatedLuminance(out, height, width)
            }
            else -> RotatedLuminance(data, width, height)
        }
    }
}
