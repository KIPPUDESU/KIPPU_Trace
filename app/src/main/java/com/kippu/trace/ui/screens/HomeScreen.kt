package com.kippu.trace.ui.screens

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kippu.trace.R
import com.kippu.trace.model.DateEvent
import com.kippu.trace.ui.components.NormalEventCard
import com.kippu.trace.ui.components.PinnedEventCard
import com.kippu.trace.ui.components.ReorderableCardItem
import com.kippu.trace.ui.components.rememberReorderableGridState
import com.kippu.trace.ui.components.rememberReorderableListState
import com.kippu.trace.ui.components.reorderableContainer
import com.kippu.trace.ui.components.syncEventStateList
import com.kippu.trace.utils.TimeUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    events: List<DateEvent>,
    editingEventId: Long? = null,
    onAddClick: () -> Unit,
    onEventClick: (DateEvent) -> Unit,
    onDeleteEvent: (DateEvent) -> Unit,
    onEditEvent: (DateEvent) -> Unit = {},
    onUpdateOrder: (List<DateEvent>) -> Unit = {},
    onDraggingChange: (Boolean) -> Unit = {},
    onOpenStopped: () -> Unit = {},
) {
    val context = LocalContext.current
    val view = LocalView.current
    // 首页顶部继续下拉：顶部出现进度圈，拖到满圈时震动提醒，松手后进入「已停止事件」隐藏页面
    val currentOnOpenStopped by rememberUpdatedState(onOpenStopped)
    val pullThresholdPx = with(LocalDensity.current) { 120.dp.toPx() }
    val maxPullPx = pullThresholdPx * 1.45f
    val pullDistance = remember { Animatable(0f) }
    val pullReadyScale = remember { Animatable(1f) }
    val pullScope = rememberCoroutineScope()

    val pinnedEventsState = remember { events.filter { it.isPinned }.toMutableStateList() }
    val otherEventsState = remember { events.filter { !it.isPinned }.toMutableStateList() }

    val lazyListState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val listReorderState = rememberReorderableListState(
        listState = lazyListState,
        pinnedList = pinnedEventsState,
        normalList = otherEventsState,
        onCommitOrder = onUpdateOrder,
    )
    val gridReorderState = rememberReorderableGridState(
        gridState = gridState,
        pinnedList = pinnedEventsState,
        normalList = otherEventsState,
        onCommitOrder = onUpdateOrder,
    )
    var useGridLayout by remember { mutableStateOf(false) }
    val activeReorderState = if (useGridLayout) gridReorderState else listReorderState
    val isDragging = activeReorderState.isDragging

    var lastObservedEvents by remember { mutableStateOf(events) }
    val isReordering = isDragging || activeReorderState.isSettling
    LaunchedEffect(events, isReordering) {
        if (isReordering) return@LaunchedEffect
        if (events !== lastObservedEvents) {
            lastObservedEvents = events
            syncEventStateList(pinnedEventsState, events.filter { it.isPinned })
            syncEventStateList(otherEventsState, events.filter { !it.isPinned })
        }
    }

    LaunchedEffect(isDragging) {
        onDraggingChange(isDragging)
        if (isDragging && pullDistance.value > 0f) {
            pullDistance.snapTo(0f)
            pullReadyScale.snapTo(1f)
        }
    }

    DisposableEffect(Unit) {
        onDispose { onDraggingChange(false) }
    }

    var eventToDelete by remember { mutableStateOf<DateEvent?>(null) }
    val isPopupOpen by rememberUpdatedState(eventToDelete != null || editingEventId != null)
    val isPullDisabled by rememberUpdatedState(eventToDelete != null || editingEventId != null || isDragging)

    val pullToStoppedConnection = remember(pullThresholdPx, view, context) {
        object : NestedScrollConnection {
            private var reachedThreshold = false

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (isPullDisabled) return Offset.Zero
                // 已经下拉时往回推：先收回进度，不让列表滚动
                if (source == NestedScrollSource.UserInput && available.y < 0f && pullDistance.value > 0f) {
                    val prev = pullDistance.value
                    val newValue = (prev + available.y).coerceAtLeast(0f)
                    val consumedY = newValue - prev
                    pullScope.launch { pullDistance.snapTo(newValue) }
                    if (reachedThreshold && newValue < pullThresholdPx * 0.9f) {
                        reachedThreshold = false
                        pullScope.launch {
                            pullReadyScale.animateTo(1f, tween(durationMillis = 160))
                        }
                    }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (isPullDisabled || source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                val prev = pullDistance.value
                // 达到满圈后进一步加大阻尼，提供拉到底的张力手感
                val damping = if (prev >= pullThresholdPx) 0.18f else 0.55f
                val newValue = (prev + available.y * damping).coerceAtMost(maxPullPx)
                pullScope.launch { pullDistance.snapTo(newValue) }

                // 首次拉满进度圈时触发清脆震动与圆圈平滑放大，等待松手进入
                if (!reachedThreshold && newValue >= pullThresholdPx) {
                    reachedThreshold = true
                    performPullHaptic(context, view, HapticStage.REACH_THRESHOLD)
                    pullScope.launch {
                        pullReadyScale.animateTo(
                            targetValue = 1.18f,
                            animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                        )
                    }
                }
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (isPullDisabled) return Velocity.Zero
                val shouldOpen = pullDistance.value >= pullThresholdPx
                reachedThreshold = false
                if (shouldOpen) {
                    performPullHaptic(context, view, HapticStage.RELEASE_OPEN)
                    currentOnOpenStopped()
                    pullScope.launch {
                        delay(250)
                        pullDistance.snapTo(0f)
                        pullReadyScale.snapTo(1f)
                    }
                    return available
                }
                if (pullDistance.value > 0f) {
                    pullScope.launch {
                        pullReadyScale.animateTo(1f, tween(200))
                    }
                    pullScope.launch { pullDistance.animateTo(0f, tween(250)) }
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    // 各事件可能有各自的 日期变更时间 ：等到下一个最早的切换点再刷新一次，未到点不重组。
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(events.map { it.dayChangeMinutes }) {
        if (events.isEmpty()) return@LaunchedEffect
        nowMillis = System.currentTimeMillis()
        while (true) {
            val now = System.currentTimeMillis()
            val next = events.minOf { TimeUtils.nextRolloverMillis(now, it.dayChangeMinutes) }
            delay((next - now).coerceAtLeast(0L) + 50)
            nowMillis = System.currentTimeMillis()
        }
    }

    if (eventToDelete != null) {
        AlertDialog(
            onDismissRequest = { eventToDelete = null },
            title = { Text(stringResource(R.string.confirm_delete_title)) },
            text = { Text(stringResource(R.string.delete_confirm_message, eventToDelete?.title ?: "")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        eventToDelete?.let { onDeleteEvent(it) }
                        eventToDelete = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text(stringResource(R.string.delete_button)) }
            },
            dismissButton = {
                TextButton(onClick = { eventToDelete = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(text = "TimeTrace", modifier = Modifier.offset(x = 1.5.dp), style = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.secondary))
                        Text(text = stringResource(R.string.timeline_title), style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold))
                    }
                },
                actions = {
                    IconButton(onClick = onAddClick) { Icon(Icons.Default.Add, contentDescription = "Add") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        // 不消费底部导航栏 insets，让内容延伸到导航栏背后实现沉浸式
        contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .nestedScroll(pullToStoppedConnection)
        ) {
            val listOffsetY = (pullDistance.value * 0.78f).roundToInt()
            if (events.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .offset { IntOffset(0, listOffsetY) }
                        .verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.empty_timeline_hint),
                        style = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.secondary),
                    )
                }
            } else {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .offset { IntOffset(0, listOffsetY) }
                ) {
                    val columns = if (maxWidth >= 600.dp) 2 else 1
                    SideEffect {
                        if (useGridLayout != (columns == 2)) {
                            activeReorderState.cancelDrag()
                            useGridLayout = (columns == 2)
                        }
                    }

                    if (columns == 1) {
                        // 手机：单列布局
                        LazyColumn(
                            state = lazyListState,
                            modifier = Modifier
                                .fillMaxSize()
                                .reorderableContainer(
                                    state = listReorderState,
                                    enabled = !isPopupOpen,
                                ),
                            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 120.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            itemsIndexed(pinnedEventsState, key = { _, it -> it.id }) { _, event ->
                                val isFloating = listReorderState.draggedId == event.id || listReorderState.settlingId == event.id
                                ReorderableCardItem(
                                    eventId = event.id,
                                    state = listReorderState,
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = null,
                                        fadeOutSpec = null,
                                        placementSpec = if (isFloating) null else spring(
                                            stiffness = Spring.StiffnessMediumLow,
                                            visibilityThreshold = IntOffset.VisibilityThreshold,
                                        ),
                                    ),
                                ) {
                                    SwipeActionWrapper(
                                        isResetRequested = isDragging || (editingEventId == null && eventToDelete == null),
                                        swipeEnabled = !isDragging,
                                        isDeleting = eventToDelete?.id == event.id,
                                        isEditing = editingEventId == event.id,
                                        onTrashClick = { eventToDelete = event },
                                        onEditClick = { onEditEvent(event) },
                                    ) {
                                        PinnedEventCard(
                                            event = event,
                                            onClick = { if (!isDragging) onEventClick(event) },
                                            nowMillis = nowMillis,
                                        )
                                    }
                                }
                            }

                            itemsIndexed(otherEventsState, key = { _, it -> it.id }) { _, event ->
                                val isFloating = listReorderState.draggedId == event.id || listReorderState.settlingId == event.id
                                ReorderableCardItem(
                                    eventId = event.id,
                                    state = listReorderState,
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = null,
                                        fadeOutSpec = null,
                                        placementSpec = if (isFloating) null else spring(
                                            stiffness = Spring.StiffnessMediumLow,
                                            visibilityThreshold = IntOffset.VisibilityThreshold,
                                        ),
                                    ),
                                ) {
                                    SwipeActionWrapper(
                                        isResetRequested = isDragging || (editingEventId == null && eventToDelete == null),
                                        swipeEnabled = !isDragging,
                                        isDeleting = eventToDelete?.id == event.id,
                                        isEditing = editingEventId == event.id,
                                        onTrashClick = { eventToDelete = event },
                                        onEditClick = { onEditEvent(event) },
                                    ) {
                                        NormalEventCard(
                                            event = event,
                                            onClick = { if (!isDragging) onEventClick(event) },
                                            nowMillis = nowMillis,
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        // 平板：双列网格布局
                        val allEvents = pinnedEventsState.toList() + otherEventsState.toList()
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            state = gridState,
                            modifier = Modifier
                                .fillMaxSize()
                                .reorderableContainer(
                                    state = gridReorderState,
                                    enabled = !isPopupOpen,
                                ),
                            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 120.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            items(allEvents, key = { it.id }) { event ->
                                val isFloating = gridReorderState.draggedId == event.id || gridReorderState.settlingId == event.id
                                ReorderableCardItem(
                                    eventId = event.id,
                                    state = gridReorderState,
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = null,
                                        fadeOutSpec = null,
                                        placementSpec = if (isFloating) null else spring(
                                            stiffness = Spring.StiffnessMediumLow,
                                            visibilityThreshold = IntOffset.VisibilityThreshold,
                                        ),
                                    ),
                                ) {
                                    SwipeActionWrapper(
                                        isResetRequested = isDragging || (editingEventId == null && eventToDelete == null),
                                        swipeEnabled = !isDragging,
                                        isDeleting = eventToDelete?.id == event.id,
                                        isEditing = editingEventId == event.id,
                                        onTrashClick = { eventToDelete = event },
                                        onEditClick = { onEditEvent(event) },
                                    ) {
                                        if (event.isPinned) {
                                            PinnedEventCard(
                                                event = event,
                                                onClick = { if (!isDragging) onEventClick(event) },
                                                nowMillis = nowMillis,
                                            )
                                        } else {
                                            NormalEventCard(
                                                event = event,
                                                onClick = { if (!isDragging) onEventClick(event) },
                                                nowMillis = nowMillis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 顶部下拉进度圆圈指示器 + 下方小字提示：
            // 前 28% 行程优先把圆环完整拉出视野，之后从 0% 画到 100%，这样能完整看清圆弧推进过程
            val rawRatio = (pullDistance.value / pullThresholdPx).coerceIn(0f, 1f)
            val arcProgress = ((rawRatio - 0.28f) / 0.72f).coerceIn(0f, 1f)
            val isPullReady = pullDistance.value >= pullThresholdPx
            if (rawRatio > 0.02f) {
                val density = LocalDensity.current
                val indicatorHeightPx = with(density) { 58.dp.toPx() }
                val indicatorOffsetY = (listOffsetY - indicatorHeightPx).roundToInt()
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset { IntOffset(0, indicatorOffsetY) }
                        .alpha((rawRatio * 2.2f).coerceIn(0f, 1f)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(
                        progress = { arcProgress },
                        modifier = Modifier
                            .size(28.dp)
                            .scale(pullReadyScale.value),
                        strokeWidth = if (isPullReady) 3.2.dp else 2.8.dp,
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f),
                        strokeCap = StrokeCap.Round,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(
                            if (isPullReady) R.string.pull_to_stopped_release
                            else R.string.pull_to_stopped_continue
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.secondary,
                            fontSize = 12.sp,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
fun SwipeActionWrapper(
    isResetRequested: Boolean,
    swipeEnabled: Boolean = true,
    isDeleting: Boolean,
    isEditing: Boolean,
    onTrashClick: () -> Unit,
    onEditClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val context = LocalContext.current
    val view = LocalView.current
    val revealWidth = with(density) { 100.dp.toPx() }
    val snapThreshold = revealWidth * 0.45f
    val hapticThreshold = revealWidth
    val hapticResetThreshold = revealWidth * 0.85f
    val offsetX = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(isResetRequested, swipeEnabled) {
        if ((!swipeEnabled || isResetRequested) && (offsetX.value != 0f)) {
            offsetX.animateTo(0f, spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (!swipeEnabled) {
                    Modifier
                } else {
                    Modifier.pointerInput(Unit) {
                        val touchSlop = viewConfiguration.touchSlop
                        // 提高横向锁定阈值并要求明显偏横向（约 <= 29°），避免上下斜滑列表时误触卡片左右滑
                        val horizontalLockSlop = touchSlop * 1.6f
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var totalDx = 0f
                            var totalDy = 0f
                            var horizontalLocked = false
                            var thresholdTriggered = abs(offsetX.value) >= hapticThreshold

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                if (change.isConsumed) {
                                    break
                                }

                                val delta = change.positionChange()
                                if (!horizontalLocked) {
                                    totalDx += delta.x
                                    totalDy += delta.y
                                    val absX = abs(totalDx)
                                    val absY = abs(totalDy)
                                    if (absY > touchSlop && absY >= absX * 0.7f) {
                                        // 明确是纵向/斜向滚动，立刻放行给列表
                                        break
                                    }
                                    if (absX > horizontalLockSlop && absX > absY * 1.8f) {
                                        horizontalLocked = true
                                        change.consume()
                                    }
                                } else if (delta.x != 0f) {
                                    change.consume()
                                    val nextX = offsetX.value + delta.x
                                    val effectiveX = when {
                                        nextX < -revealWidth -> -revealWidth - (abs(nextX + revealWidth) * 150f / (abs(nextX + revealWidth) + 150f))
                                        nextX > revealWidth -> revealWidth + ((nextX - revealWidth) * 150f / ((nextX - revealWidth) + 150f))
                                        else -> nextX
                                    }
                                    val absEffective = abs(effectiveX)
                                    if (!thresholdTriggered && absEffective >= hapticThreshold) {
                                        thresholdTriggered = true
                                        performPullHaptic(context, view, HapticStage.RELEASE_OPEN)
                                    } else if (thresholdTriggered && absEffective < hapticResetThreshold) {
                                        thresholdTriggered = false
                                    }
                                    scope.launch { offsetX.snapTo(effectiveX) }
                                }
                            }

                            if (horizontalLocked) {
                                val target = when {
                                    offsetX.value < -revealWidth * 0.45f -> -revealWidth
                                    offsetX.value > revealWidth * 0.45f -> revealWidth
                                    else -> 0f
                                }
                                scope.launch {
                                    offsetX.animateTo(
                                        target,
                                        spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
                                    )
                                }
                            }
                        }
                    }
                }
            )
    ) {
        val deleteIconScale by animateFloatAsState(targetValue = if (isDeleting) 1.2f else 1f, animationSpec = spring(stiffness = Spring.StiffnessLow))
        val deleteIconAlpha by animateFloatAsState(targetValue = if (offsetX.value < -20f) (if (isDeleting) 1f else 0.9f) else 0f)
        val editIconScale by animateFloatAsState(targetValue = if (isEditing) 1.2f else 1f, animationSpec = spring(stiffness = Spring.StiffnessLow))
        val editIconAlpha by animateFloatAsState(targetValue = if (offsetX.value > 20f) (if (isEditing) 1f else 0.9f) else 0f)

        val deleteInteractionSource = remember { MutableInteractionSource() }
        val isDeletePressed by deleteInteractionSource.collectIsPressedAsState()
        val editInteractionSource = remember { MutableInteractionSource() }
        val isEditPressed by editInteractionSource.collectIsPressedAsState()

        Box(modifier = Modifier.matchParentSize().padding(end = 24.dp), contentAlignment = Alignment.CenterEnd) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .scale(deleteIconScale)
                    .alpha(deleteIconAlpha)
                    .clickable(interactionSource = deleteInteractionSource, indication = null, onClick = onTrashClick),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Delete",
                    tint = MaterialTheme.colorScheme.error.copy(alpha = if (isDeletePressed || isDeleting) 0.5f else 1f),
                    modifier = Modifier.size(42.dp)
                )
            }
        }
        Box(modifier = Modifier.matchParentSize().padding(start = 24.dp), contentAlignment = Alignment.CenterStart) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .scale(editIconScale)
                    .alpha(editIconAlpha)
                    .clickable(interactionSource = editInteractionSource, indication = null, onClick = onEditClick),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = "Edit",
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = if (isEditPressed || isEditing) 0.5f else 1f),
                    modifier = Modifier.size(38.dp)
                )
            }
        }
        Box(modifier = Modifier.fillMaxWidth().offset { IntOffset(offsetX.value.roundToInt(), 0) }) { content() }
    }
}

internal enum class HapticStage {
    REACH_THRESHOLD,
    RELEASE_OPEN,
}

internal fun performPullHaptic(
    context: Context,
    view: View,
    stage: HapticStage,
) {
    val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    if (vibrator != null && vibrator.hasVibrator()) {
        // Android 10+ (API 29)：拉满使用更强烈饱满的 EFFECT_HEAVY_CLICK（或满幅 255 强脉冲），松手使用清晰的 EFFECT_CLICK
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && vibrator.hasAmplitudeControl()) {
            val effect = when (stage) {
                HapticStage.REACH_THRESHOLD -> VibrationEffect.createOneShot(18L, 255)
                HapticStage.RELEASE_OPEN -> VibrationEffect.createOneShot(10L, 175)
            }
            vibrator.vibrate(effect)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val effect = when (stage) {
                HapticStage.REACH_THRESHOLD -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
                HapticStage.RELEASE_OPEN -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            }
            vibrator.vibrate(effect)
            return
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val effect = when (stage) {
                HapticStage.REACH_THRESHOLD -> VibrationEffect.createOneShot(20L, VibrationEffect.DEFAULT_AMPLITUDE)
                HapticStage.RELEASE_OPEN -> VibrationEffect.createOneShot(10L, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            vibrator.vibrate(effect)
            return
        }
    }

    val feedbackConstant = when (stage) {
        HapticStage.REACH_THRESHOLD -> HapticFeedbackConstants.LONG_PRESS
        HapticStage.RELEASE_OPEN -> HapticFeedbackConstants.CONTEXT_CLICK
    }
    view.performHapticFeedback(feedbackConstant)
}

@Preview(showBackground = true, backgroundColor = 0xFFF8F9FA)
@Composable
fun HomeScreenPreview() {
    com.kippu.trace.ui.theme.KIPPU_TraceTheme {
        HomeScreen(events = emptyList(), onAddClick = {}, onEventClick = {}, onDeleteEvent = {})
    }
}
