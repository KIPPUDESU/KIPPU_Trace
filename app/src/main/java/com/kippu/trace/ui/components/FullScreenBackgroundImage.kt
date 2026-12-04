package com.kippu.trace.ui.components

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import coil.size.Scale
import com.kippu.trace.R
import com.kippu.trace.widget.WidgetImageCrop
import com.kippu.trace.widget.WidgetImageTransform
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val FULLSCREEN_MAX_DECODE_PX = 2560
private const val MIN_DECODE_PX = 512
private const val DECODE_BUCKET_PX = 256

private fun isUsableImageSize(size: Size): Boolean =
    size.width.isFinite() && size.height.isFinite() && size.width > 0f && size.height > 0f

/**
 * 按容器实际像素与缩放倍率动态计算解码尺寸，并按 256px 步进对齐以利于 Coil 内存缓存复用。
 */
private fun computeDecodeTargetPx(boundsWidthPx: Int, boundsHeightPx: Int, scale: Float): Int {
    val basePx = maxOf(boundsWidthPx, boundsHeightPx).coerceAtLeast(MIN_DECODE_PX)
    val scaledPx = (basePx * scale.coerceAtLeast(1f)).roundToInt()
    val bucketed = ceil(scaledPx / DECODE_BUCKET_PX.toFloat()).toInt() * DECODE_BUCKET_PX
    return bucketed.coerceIn(MIN_DECODE_PX, FULLSCREEN_MAX_DECODE_PX)
}

/**
 * 支持平移与缩放裁剪参数的背景图渲染组件（适用于全屏页与置顶卡片）。
 * 与小组件共用 [WidgetImageCrop.computeDrawRect] 算法。
 */
@Composable
fun FullScreenBackgroundImage(
    imageUri: String?,
    transform: WidgetImageTransform,
    modifier: Modifier = Modifier,
) {
    if (imageUri.isNullOrBlank()) return

    val context = LocalContext.current
    val clampedTransform = transform.clamped()

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val targetW = if (constraints.hasBoundedWidth) constraints.maxWidth else FULLSCREEN_MAX_DECODE_PX
        val targetH = if (constraints.hasBoundedHeight) constraints.maxHeight else FULLSCREEN_MAX_DECODE_PX
        val decodePx = computeDecodeTargetPx(targetW, targetH, clampedTransform.scale)

        val request = remember(imageUri, decodePx) {
            ImageRequest.Builder(context)
                .data(imageUri)
                .size(decodePx)
                .scale(Scale.FILL)
                .build()
        }
        val imagePainter = rememberAsyncImagePainter(model = request)

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds(),
        ) {
            val painterState = imagePainter.state
            if (painterState !is AsyncImagePainter.State.Success) return@Canvas
            val imageSize = painterState.painter.intrinsicSize
            if (!isUsableImageSize(imageSize)) return@Canvas

            val drawRect = WidgetImageCrop.computeDrawRect(
                imageWidth = imageSize.width.roundToInt(),
                imageHeight = imageSize.height.roundToInt(),
                boundsWidth = size.width,
                boundsHeight = size.height,
                transform = clampedTransform,
            )

            withTransform({
                translate(drawRect.left, drawRect.top)
                scale(
                    scaleX = drawRect.width() / imageSize.width,
                    scaleY = drawRect.height() / imageSize.height,
                    pivot = Offset.Zero,
                )
            }) {
                with(imagePainter) {
                    draw(size = Size(imageSize.width, imageSize.height))
                }
            }
        }
    }
}

/**
 * 背景图展示区域调整浮层：支持单指平移、双指缩放、重置、取消与确认。
 *
 * - [aspectRatio] 为 null 时按全屏尺寸展示（全屏详情页）。
 * - [aspectRatio] 非空时（例如 `16f / 9f`）居中展示对应比例的卡片框（首页置顶卡片）。
 */
@Composable
fun FullScreenImageCropOverlay(
    imageUri: String,
    maskOpacity: Float,
    initialTransform: WidgetImageTransform = WidgetImageTransform(),
    aspectRatio: Float? = null,
    hintText: String? = null,
    onConfirm: (WidgetImageTransform) -> Unit,
    onDismiss: () -> Unit,
) {
    var backProgress by remember { mutableFloatStateOf(0f) }
    val animatedBackProgress by animateFloatAsState(
        targetValue = backProgress,
        animationSpec = tween(durationMillis = if (backProgress == 0f) 180 else 0),
        label = "crop_predictive_back",
    )

    PredictiveBackHandler { progress ->
        try {
            progress.collect { backEvent ->
                backProgress = backEvent.progress
            }
            backProgress = 0f
            onDismiss()
        } catch (_: CancellationException) {
            backProgress = 0f
        }
    }

    var transform by remember(imageUri, initialTransform, aspectRatio) {
        mutableStateOf(initialTransform.clamped())
    }
    val context = LocalContext.current
    val request = remember(imageUri) {
        ImageRequest.Builder(context)
            .data(imageUri)
            .size(FULLSCREEN_MAX_DECODE_PX)
            .build()
    }
    val imagePainter = rememberAsyncImagePainter(model = request)
    val resolvedHint = hintText ?: stringResource(
        if (aspectRatio == null) R.string.bg_adjust_hint else R.string.bg_adjust_pinned_hint,
    )

    val viewportContent: @Composable (Modifier, Boolean) -> Unit = { viewportModifier, isCardFrame ->
        Box(
            modifier = viewportModifier
                .pointerInput(imageUri, aspectRatio) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val intrinsic = imagePainter.intrinsicSize
                        if (!isUsableImageSize(intrinsic)) return@detectTransformGestures

                        var next = transform
                        if (zoom != 1f) {
                            next = WidgetImageCrop.zoomAround(
                                imageWidth = intrinsic.width.roundToInt(),
                                imageHeight = intrinsic.height.roundToInt(),
                                boundsWidth = size.width.toFloat(),
                                boundsHeight = size.height.toFloat(),
                                current = next,
                                focusX = centroid.x,
                                focusY = centroid.y,
                                zoomFactor = zoom,
                            )
                        } else if (pan != Offset.Zero) {
                            val drawRect = WidgetImageCrop.computeDrawRect(
                                imageWidth = intrinsic.width.roundToInt(),
                                imageHeight = intrinsic.height.roundToInt(),
                                boundsWidth = size.width.toFloat(),
                                boundsHeight = size.height.toFloat(),
                                transform = next,
                            )
                            val panRangeX = drawRect.width() - size.width
                            val panRangeY = drawRect.height() - size.height
                            next = next.copy(
                                offsetX = if (panRangeX > 1f) (next.offsetX - pan.x / panRangeX * 2f).coerceIn(-1f, 1f) else 0f,
                                offsetY = if (panRangeY > 1f) (next.offsetY - pan.y / panRangeY * 2f).coerceIn(-1f, 1f) else 0f,
                            )
                        }
                        transform = next.clamped()
                    }
                },
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds(),
            ) {
                val painterState = imagePainter.state
                if (painterState !is AsyncImagePainter.State.Success) return@Canvas
                val imageSize = painterState.painter.intrinsicSize
                if (!isUsableImageSize(imageSize)) return@Canvas

                val drawRect = WidgetImageCrop.computeDrawRect(
                    imageWidth = imageSize.width.roundToInt(),
                    imageHeight = imageSize.height.roundToInt(),
                    boundsWidth = size.width,
                    boundsHeight = size.height,
                    transform = transform,
                )

                withTransform({
                    translate(drawRect.left, drawRect.top)
                    scale(
                        scaleX = drawRect.width() / imageSize.width,
                        scaleY = drawRect.height() / imageSize.height,
                        pivot = Offset.Zero,
                    )
                }) {
                    with(imagePainter) {
                        draw(size = Size(imageSize.width, imageSize.height))
                    }
                }
            }

            // 与实际展示页一致的遮罩预览
            if (isCardFrame) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.Black.copy(alpha = maskOpacity.coerceIn(0f, 0.85f)),
                                ),
                            ),
                        ),
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = maskOpacity.coerceIn(0f, 0.85f))),
                )
            }

            // 轻微三分线参考网格
            Canvas(modifier = Modifier.fillMaxSize()) {
                val guideColor = Color.White.copy(alpha = 0.24f)
                val stroke = 1.dp.toPx()
                val thirdW = size.width / 3f
                val thirdH = size.height / 3f
                drawLine(guideColor, Offset(thirdW, 0f), Offset(thirdW, size.height), stroke)
                drawLine(guideColor, Offset(thirdW * 2f, 0f), Offset(thirdW * 2f, size.height), stroke)
                drawLine(guideColor, Offset(0f, thirdH), Offset(size.width, thirdH), stroke)
                drawLine(guideColor, Offset(0f, thirdH * 2f), Offset(size.width, thirdH * 2f), stroke)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = (1f - animatedBackProgress * 0.45f).coerceIn(0.4f, 1f)
            }
            .background(Color.Black),
    ) {
        if (aspectRatio == null || aspectRatio <= 0f) {
            viewportContent(Modifier.fillMaxSize(), false)
        } else {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 96.dp),
                contentAlignment = Alignment.Center,
            ) {
                val frameWidth = minOf(maxWidth, maxHeight * aspectRatio)
                val frameHeight = frameWidth / aspectRatio
                viewportContent(
                    Modifier
                        .size(frameWidth, frameHeight)
                        .clip(RoundedCornerShape(24.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(24.dp)),
                    true,
                )
            }
        }

        // 顶部提示条
        Surface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 16.dp, start = 20.dp, end = 20.dp),
            shape = RoundedCornerShape(999.dp),
            color = Color.Black.copy(alpha = 0.55f),
        ) {
            Text(
                text = resolvedHint,
                color = Color.White.copy(alpha = 0.92f),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        // 底部操作条
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = Color.Black.copy(alpha = 0.65f),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onDismiss,
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White.copy(alpha = 0.85f)),
                ) {
                    Text(text = stringResource(R.string.cancel))
                }
                TextButton(
                    onClick = { transform = WidgetImageTransform() },
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White.copy(alpha = 0.85f)),
                ) {
                    Text(text = stringResource(R.string.widget_image_range_reset))
                }
                Button(
                    onClick = { onConfirm(transform.clamped()) },
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Text(text = stringResource(R.string.widget_image_range_confirm))
                }
            }
        }
    }
}
