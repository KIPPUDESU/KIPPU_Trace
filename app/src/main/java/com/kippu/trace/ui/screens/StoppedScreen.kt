package com.kippu.trace.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kippu.trace.R
import com.kippu.trace.model.DateEvent
import com.kippu.trace.ui.components.NormalEventCard
import com.kippu.trace.ui.components.PinnedEventCard
import com.kippu.trace.ui.components.ReorderableCardItem
import com.kippu.trace.ui.components.rememberReorderableListState
import com.kippu.trace.ui.components.reorderableContainer
import com.kippu.trace.ui.components.syncEventStateList
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 隐藏页面：放置已停止的事件，点击进入全屏详情，左右滑可恢复或删除，长按拖动可调整顺序。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoppedScreen(
    events: List<DateEvent>,
    onBack: () -> Unit,
    onEventClick: (DateEvent) -> Unit,
    onRestore: (DateEvent) -> Unit,
    onDelete: (DateEvent) -> Unit,
    onUpdateOrder: (List<DateEvent>) -> Unit = {},
) {
    BackHandler(onBack = onBack)

    val pinnedEventsState = remember { events.filter { it.isPinned }.toMutableStateList() }
    val otherEventsState = remember { events.filter { !it.isPinned }.toMutableStateList() }
    val lazyListState = rememberLazyListState()
    val reorderState = rememberReorderableListState(
        listState = lazyListState,
        pinnedList = pinnedEventsState,
        normalList = otherEventsState,
        onCommitOrder = onUpdateOrder,
    )
    val isDragging = reorderState.isDragging

    var lastObservedEvents by remember { mutableStateOf(events) }
    val isReordering = isDragging || reorderState.isSettling
    LaunchedEffect(events, isReordering) {
        if (isReordering) return@LaunchedEffect
        if (events !== lastObservedEvents) {
            lastObservedEvents = events
            syncEventStateList(pinnedEventsState, events.filter { it.isPinned })
            syncEventStateList(otherEventsState, events.filter { !it.isPinned })
        }
    }

    var eventToDelete by remember { mutableStateOf<DateEvent?>(null) }
    var eventToRestore by remember { mutableStateOf<DateEvent?>(null) }
    val isDialogOpen = eventToDelete != null || eventToRestore != null

    eventToRestore?.let { event ->
        AlertDialog(
            onDismissRequest = { eventToRestore = null },
            title = { Text(stringResource(R.string.restore_confirm_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.restore_confirm_message, event.title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRestore(event)
                        eventToRestore = null
                    },
                ) { Text(stringResource(R.string.confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { eventToRestore = null }) { Text(stringResource(R.string.cancel)) }
            },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surface,
        )
    }

    eventToDelete?.let { event ->
        AlertDialog(
            onDismissRequest = { eventToDelete = null },
            title = { Text(stringResource(R.string.confirm_delete_title)) },
            text = { Text(stringResource(R.string.delete_confirm_message, event.title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(event)
                        eventToDelete = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.delete_button)) }
            },
            dismissButton = {
                TextButton(onClick = { eventToDelete = null }) { Text(stringResource(R.string.cancel)) }
            },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surface,
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.stopped_events_title),
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { innerPadding ->
        if (events.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.stopped_empty_hint),
                    style = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.secondary),
                )
            }
        } else {
            LazyColumn(
                state = lazyListState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .reorderableContainer(
                        state = reorderState,
                        enabled = !isDialogOpen,
                    ),
                contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 48.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                itemsIndexed(pinnedEventsState, key = { _, it -> it.id }) { _, event ->
                    val isFloating = reorderState.draggedId == event.id || reorderState.settlingId == event.id
                    ReorderableCardItem(
                        eventId = event.id,
                        state = reorderState,
                        modifier = Modifier.animateItem(
                            fadeInSpec = null,
                            fadeOutSpec = null,
                            placementSpec = if (isFloating) null else spring(
                                stiffness = Spring.StiffnessMediumLow,
                                visibilityThreshold = IntOffset.VisibilityThreshold,
                            ),
                        ),
                    ) {
                        StoppedSwipeActionWrapper(
                            isResetRequested = isDragging || (eventToDelete == null && eventToRestore == null),
                            swipeEnabled = !isDragging,
                            isDeleting = eventToDelete?.id == event.id,
                            isRestoring = eventToRestore?.id == event.id,
                            onTrashClick = { eventToDelete = event },
                            onRestoreClick = { eventToRestore = event },
                        ) {
                            PinnedEventCard(
                                event = event,
                                onClick = { if (!isDragging) onEventClick(event) },
                            )
                        }
                    }
                }

                itemsIndexed(otherEventsState, key = { _, it -> it.id }) { _, event ->
                    val isFloating = reorderState.draggedId == event.id || reorderState.settlingId == event.id
                    ReorderableCardItem(
                        eventId = event.id,
                        state = reorderState,
                        modifier = Modifier.animateItem(
                            fadeInSpec = null,
                            fadeOutSpec = null,
                            placementSpec = if (isFloating) null else spring(
                                stiffness = Spring.StiffnessMediumLow,
                                visibilityThreshold = IntOffset.VisibilityThreshold,
                            ),
                        ),
                    ) {
                        StoppedSwipeActionWrapper(
                            isResetRequested = isDragging || (eventToDelete == null && eventToRestore == null),
                            swipeEnabled = !isDragging,
                            isDeleting = eventToDelete?.id == event.id,
                            isRestoring = eventToRestore?.id == event.id,
                            onTrashClick = { eventToDelete = event },
                            onRestoreClick = { eventToRestore = event },
                        ) {
                            NormalEventCard(
                                event = event,
                                onClick = { if (!isDragging) onEventClick(event) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StoppedSwipeActionWrapper(
    isResetRequested: Boolean,
    swipeEnabled: Boolean = true,
    isDeleting: Boolean,
    isRestoring: Boolean,
    onTrashClick: () -> Unit,
    onRestoreClick: () -> Unit,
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
        if ((!swipeEnabled || isResetRequested) && offsetX.value != 0f) {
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
                                if (!change.pressed || change.isConsumed) break

                                val delta = change.positionChange()
                                if (!horizontalLocked) {
                                    totalDx += delta.x
                                    totalDy += delta.y
                                    val absX = abs(totalDx)
                                    val absY = abs(totalDy)
                                    if (absY > touchSlop && absY >= absX * 0.7f) break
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
                                    offsetX.value < -snapThreshold -> -revealWidth
                                    offsetX.value > snapThreshold -> revealWidth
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
        val restoreIconScale by animateFloatAsState(targetValue = if (isRestoring) 1.2f else 1f, animationSpec = spring(stiffness = Spring.StiffnessLow))
        val restoreIconAlpha by animateFloatAsState(targetValue = if (offsetX.value > 20f) (if (isRestoring) 1f else 0.9f) else 0f)

        val deleteInteractionSource = remember { MutableInteractionSource() }
        val isDeletePressed by deleteInteractionSource.collectIsPressedAsState()
        val restoreInteractionSource = remember { MutableInteractionSource() }
        val isRestorePressed by restoreInteractionSource.collectIsPressedAsState()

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
                    contentDescription = stringResource(R.string.delete_button),
                    tint = MaterialTheme.colorScheme.error.copy(alpha = if (isDeletePressed || isDeleting) 0.5f else 1f),
                    modifier = Modifier.size(42.dp)
                )
            }
        }
        Box(modifier = Modifier.matchParentSize().padding(start = 24.dp), contentAlignment = Alignment.CenterStart) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .scale(restoreIconScale)
                    .alpha(restoreIconAlpha)
                    .clickable(interactionSource = restoreInteractionSource, indication = null, onClick = onRestoreClick),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Restore,
                    contentDescription = stringResource(R.string.restore_event),
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = if (isRestorePressed || isRestoring) 0.5f else 1f),
                    modifier = Modifier.size(38.dp)
                )
            }
        }
        Box(modifier = Modifier.fillMaxWidth().offset { IntOffset(offsetX.value.roundToInt(), 0) }) { content() }
    }
}
