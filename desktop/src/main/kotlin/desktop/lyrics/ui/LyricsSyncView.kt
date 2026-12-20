package desktop.lyrics.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prism.music.R
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.lyrics.LyricsSyncSession
import com.prism.music.data.model.Song
import com.prism.music.tr
import com.prism.music.trp
import desktop.lyrics.LrclibPayload
import desktop.lyrics.LrclibPublisher
import desktop.lyrics.SyncCommand
import desktop.lyrics.SyncEditorState
import desktop.lyrics.SyncKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/** Test tags of the sync editor and the LRCLIB screen. */
object SyncTags {
    const val EDITOR = "sync_editor"
    const val PROGRESS = "sync_progress"
    const val PLAY = "sync_play"
    const val BACK = "sync_back5"
    const val FORWARD = "sync_forward5"
    const val RESTART = "sync_restart"
    const val UNDO = "sync_undo"
    const val START_OVER = "sync_start_over"
    const val ADJUST = "sync_adjust"
    const val SAVE = "sync_save"
    const val SAVE_FAILED = "sync_save_failed"
    const val SHIFTED = "sync_shifted"
    const val CLOSE = "sync_close"
    const val DISCARD = "sync_discard"
    const val KEEP = "sync_keep"
    const val STAMP_NOW = "sync_stamp_now"
    fun line(i: Int) = "sync_line_$i"
    fun lineTime(i: Int) = "sync_line_time_$i"
    fun shiftAll(ms: Long) = "sync_shift_all_$ms"
    fun nudgeLine(ms: Long) = "sync_nudge_line_$ms"

    const val LRCLIB = "lrclib_screen"
    const val LRCLIB_SEND = "lrclib_send"
    const val LRCLIB_STEP = "lrclib_step"
    const val LRCLIB_DONE = "lrclib_done"
    const val LRCLIB_FAILED = "lrclib_failed"
    const val LRCLIB_CLOSE = "lrclib_close"
}

/** What the editor needs from the player: the song playing, its place, and play / pause / seek. */
class SyncPlayer(
    /** The id of the song playing now (the editor marks only while it is the one being synced). */
    val playingId: () -> String?,
    val playing: () -> Boolean,
    /** The place the listener hears now: the player's own, which already counts the sound device's delay. */
    val positionNow: () -> Long,
    val durationMs: () -> Long,
    val togglePlay: () -> Unit,
    val seekTo: (Long) -> Unit,
)

private const val PLAY_POLL_MS = 33L
private const val PAUSED_POLL_MS = 100L

/**
 * The lyrics sync editor (B32), the phone's "Sync these lyrics" made for a keyboard and mouse: play the song and press
 * Space or Enter as each line starts; ↑ ↓ pick a line, ← → move it (Shift: further), Alt + ← → move them all, Ctrl + ←
 * → skip 5 seconds, Backspace takes the last mark back, P plays or pauses, Ctrl + S saves. A click on a line plays the
 * song from its mark. The line being sung by the marks so far lights up as the song plays (the preview). Saved as the
 * song's own lyrics ([onSave], the phone's "Synced by you"); with every line marked, LRCLIB is offered next.
 */
@Composable
fun LyricsSyncEditor(
    song: Song,
    sourceLines: List<LyricLine>,
    player: SyncPlayer,
    onSave: suspend (lrc: String) -> Boolean,
    onPublish: (suspend (LrclibPayload, (LrclibPublisher.Step) -> Unit) -> LrclibPublisher.Result)?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    startOnAdjust: Boolean = false,
    /** Set by the window: its close button asks here first. */
    closeAsks: CloseAsks = remember { CloseAsks() },
) {
    val state = remember(song.id) { SyncEditorState(sourceLines, keepTimings = startOnAdjust) }
    val scope = rememberCoroutineScope()
    val here = player.playingId() == song.id
    var positionMs by remember { mutableLongStateOf(if (here) player.positionNow() else 0L) }
    val isPlaying = here && player.playing()
    LaunchedEffect(here, isPlaying) {
        while (here) {
            positionMs = player.positionNow()
            delay(if (isPlaying) PLAY_POLL_MS else PAUSED_POLL_MS)
        }
    }
    val durationMs = (if (here) player.durationMs().takeIf { it > 0L } else null) ?: (song.durationSec * 1000L).coerceAtLeast(1L)
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<LrclibPayload?>(null) }

    fun requestClose() { if (saved == null && state.wouldLoseMarks) confirmDiscard = true else onClose() }
    closeAsks.handler = ::requestClose

    fun save() {
        if (saving || !state.canSave) return
        val lrc = state.lrc().takeIf { it.isNotBlank() } ?: return
        val allTimed = state.session.allTimed
        saving = true
        saveFailed = false
        scope.launch {
            val ok = try { onSave(lrc) } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
            saving = false
            if (!ok) { saveFailed = true; return@launch }
            state.saved()
            val durSec = (durationMs / 1000L).toInt().takeIf { it > 0 }
            if (allTimed && onPublish != null) saved = LrclibPayload.from(song, lrc, durSec) else onClose()
        }
    }

    fun run(c: SyncCommand) {
        when (c) {
            SyncCommand.Mark -> if (here) state.mark(player.positionNow())
            SyncCommand.Undo -> state.undo()
            is SyncCommand.Pick -> state.pickBy(c.by)
            is SyncCommand.NudgeLine -> state.nudgePicked(c.ms)
            is SyncCommand.ShiftAll -> state.shiftAll(c.ms)
            is SyncCommand.SeekBy -> if (here) player.seekTo((player.positionNow() + c.ms).coerceIn(0L, durationMs))
            SyncCommand.PlayPause -> if (here) player.togglePlay()
            SyncCommand.Restart -> if (here) { player.seekTo(0L); if (!player.playing()) player.togglePlay() }
            SyncCommand.Save -> save()
            SyncCommand.Close -> requestClose()
        }
    }

    val published = saved
    if (published != null && onPublish != null) {
        LrclibShareContent(published, justSaved = true, onPublish = onPublish, onClose = onClose, modifier = modifier)
        return
    }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxSize().background(scheme.background)
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || confirmDiscard) return@onPreviewKeyEvent false
                val c = SyncKeys.commandFor(e.key, e.isShiftPressed, e.isAltPressed, if (desktop.os.MacWindow.isMac) e.isMetaPressed else e.isCtrlPressed) ?: return@onPreviewKeyEvent false
                run(c)
                true
            }
            .focusRequester(focus).focusable().testTag(SyncTags.EDITOR),
    ) {
        // The song and the transport.
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr(R.string.sync_lyrics_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(listOf(song.title, song.artistText).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = ::requestClose, modifier = Modifier.testTag(SyncTags.CLOSE)) { Text(tr(R.string.close)) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip(tr(R.string.sync_lyrics_restart), SyncTags.RESTART, here) { run(SyncCommand.Restart); runCatching { focus.requestFocus() } }
            Chip(tr(R.string.sync_lyrics_rewind), SyncTags.BACK, here) { run(SyncCommand.SeekBy(-SyncKeys.SEEK_STEP_MS)); runCatching { focus.requestFocus() } }
            Chip(if (isPlaying) tr(R.string.widget_pause) else tr(R.string.widget_play), SyncTags.PLAY, here, strong = true) { run(SyncCommand.PlayPause); runCatching { focus.requestFocus() } }
            Chip(tr(R.string.sync_lyrics_forward), SyncTags.FORWARD, here) { run(SyncCommand.SeekBy(SyncKeys.SEEK_STEP_MS)); runCatching { focus.requestFocus() } }
            Spacer(Modifier.weight(1f))
            Text(
                "${LyricsSyncSession.formatDisplayTime(positionMs)} / ${LyricsSyncSession.formatDisplayTime(durationMs)}",
                style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant,
            )
        }
        LinearProgressIndicator(
            progress = { (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr(R.string.sync_lyrics_progress, state.session.stampedCount, state.lineCount), style = MaterialTheme.typography.labelLarge,
                color = scheme.primary, modifier = Modifier.testTag(SyncTags.PROGRESS))
            Spacer(Modifier.width(12.dp))
            Text(
                if (here) tr(R.string.d_sync_keys) else tr(R.string.d_sync_play_this_song),
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = scheme.onSurface.copy(alpha = 0.08f))

        // The lines: the next to mark outlined, the picked one shaded, the one sung now (by the marks) in the accent.
        val list = rememberLazyListState()
        val singing = state.singingAt(positionMs)
        LaunchedEffect(state.next, state.picked) {
            val target = (if (state.picked >= 0) state.picked else state.next - 1).coerceIn(0, (state.lineCount - 1).coerceAtLeast(0))
            if (state.lineCount > 0 && list.layoutInfo.visibleItemsInfo.none { it.index == target && it.offset >= 0 }) list.animateScrollToItem((target - 2).coerceAtLeast(0))
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list) {
            itemsIndexed(state.session.lines) { i, line ->
                val isNext = i == state.next
                val isPicked = i == state.picked
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (isPicked) scheme.surfaceVariant else androidx.compose.ui.graphics.Color.Transparent)
                        .then(if (isNext) Modifier.border(1.dp, scheme.primary.copy(alpha = 0.7f), RoundedCornerShape(10.dp)) else Modifier)
                        .clickable {
                            state.pick(i)
                            state.seekTargetOf(i)?.let { if (here) player.seekTo(it) }
                            runCatching { focus.requestFocus() }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp).testTag(SyncTags.line(i)),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            line.timeMs?.let { LyricsSyncSession.formatDisplayTime(it) } ?: "–:––.––",
                            style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant,
                            modifier = Modifier.width(72.dp).testTag(SyncTags.lineTime(i)),
                        )
                        Text(
                            line.text, style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (i == singing) FontWeight.Bold else FontWeight.Normal,
                            color = when {
                                i == singing -> scheme.primary
                                line.timeMs == null && !isNext -> scheme.onSurface.copy(alpha = 0.55f)
                                else -> scheme.onSurface
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (isPicked) Row(Modifier.padding(top = 6.dp, start = 72.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(-SyncKeys.LINE_BIG_STEP_MS, -SyncKeys.LINE_STEP_MS, SyncKeys.LINE_STEP_MS, SyncKeys.LINE_BIG_STEP_MS).forEach { d ->
                            Chip(seconds(d, signed = true), SyncTags.nudgeLine(d)) { state.nudgePicked(d); runCatching { focus.requestFocus() } }
                        }
                        Chip(tr(R.string.sync_lyrics_stamp_now), SyncTags.STAMP_NOW, here) {
                            state.stampPicked(player.positionNow())
                            runCatching { focus.requestFocus() }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = scheme.onSurface.copy(alpha = 0.08f))
        // Shift all lines, undo, start over, and save.
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr(R.string.sync_lyrics_nudge_all), style = MaterialTheme.typography.titleSmall)
            listOf(-SyncKeys.ALL_BIG_STEP_MS, -SyncKeys.ALL_STEP_MS, SyncKeys.ALL_STEP_MS, SyncKeys.ALL_BIG_STEP_MS).forEach { d ->
                Chip(seconds(d, signed = true), SyncTags.shiftAll(d), state.session.stampedCount > 0) { state.shiftAll(d); runCatching { focus.requestFocus() } }
            }
            if (state.shiftedMs != 0L) Text(tr(R.string.sync_lyrics_nudge_by, seconds(state.shiftedMs, signed = true)), style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant, modifier = Modifier.testTag(SyncTags.SHIFTED))
        }
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { state.undo(); runCatching { focus.requestFocus() } }, enabled = state.session.canUndo, modifier = Modifier.testTag(SyncTags.UNDO)) { Text(tr(R.string.undo)) }
            OutlinedButton(onClick = { state.startOver(); runCatching { focus.requestFocus() } }, enabled = state.session.stampedCount > 0, modifier = Modifier.testTag(SyncTags.START_OVER)) { Text(tr(R.string.sync_lyrics_re_tap)) }
            if (state.hadTimings) OutlinedButton(onClick = { state.adjustExisting(); runCatching { focus.requestFocus() } }, modifier = Modifier.testTag(SyncTags.ADJUST)) { Text(tr(R.string.sync_lyrics_adjust_existing)) }
            Spacer(Modifier.weight(1f))
            val untimed = state.session.untimedCount
            if (state.canSave && untimed > 0) Text(trp(R.plurals.sync_lyrics_untimed_lines, untimed, untimed), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            if (saveFailed) Text(tr(R.string.sync_lyrics_save_failed), style = MaterialTheme.typography.labelMedium, color = scheme.error, modifier = Modifier.testTag(SyncTags.SAVE_FAILED))
            Button(onClick = ::save, enabled = state.canSave && !saving, modifier = Modifier.testTag(SyncTags.SAVE)) { Text(tr(R.string.save)) }
        }
    }

    if (confirmDiscard) AlertDialog(
        onDismissRequest = { confirmDiscard = false; runCatching { focus.requestFocus() } },
        title = { Text(tr(R.string.sync_lyrics_discard_title)) },
        confirmButton = { TextButton(onClick = { confirmDiscard = false; onClose() }, modifier = Modifier.testTag(SyncTags.DISCARD)) { Text(tr(R.string.sync_lyrics_discard)) } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false; runCatching { focus.requestFocus() } }, modifier = Modifier.testTag(SyncTags.KEEP)) { Text(tr(R.string.sync_lyrics_keep_timing)) } },
    )
}

/** The window's close button, routed through the editor so it can ask before marks are lost. */
class CloseAsks { var handler: () -> Unit = {} }

/** "+0.25 s" / "−0.1 s" (Western digits, as the phone shows them). */
internal fun seconds(ms: Long, signed: Boolean = false): String {
    val sign = if (!signed) "" else if (ms < 0) "−" else "+"
    val value = abs(ms) / 1000.0
    val text = if (abs(ms) % 100L == 0L) "%.1f".format(Locale.ROOT, value) else "%.2f".format(Locale.ROOT, value)
    return "$sign$text s"
}

@Composable
private fun Chip(label: String, tag: String, enabled: Boolean = true, strong: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Text(
        label, style = MaterialTheme.typography.labelLarge,
        color = when { !enabled -> scheme.onSurface.copy(alpha = 0.38f); strong -> scheme.onPrimary; else -> scheme.onSurface },
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (strong && enabled) scheme.primary else scheme.surfaceVariant)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp).testTag(tag),
    )
}

private sealed interface ShareUi {
    data object Confirm : ShareUi
    data class Sending(val step: LrclibPublisher.Step) : ShareUi
    data object Done : ShareUi
    data class Failed(val reason: String?) : ShareUi
}

/**
 * The phone's "Share to LRCLIB" (1.8.9, S2): exactly what will be sent, shown first; nothing goes until Send is pressed.
 * Then LRCLIB's check is solved on this computer and the lyrics sent ([onPublish]).
 */
@Composable
fun LrclibShareContent(
    payload: LrclibPayload,
    justSaved: Boolean,
    onPublish: suspend (LrclibPayload, (LrclibPublisher.Step) -> Unit) -> LrclibPublisher.Result,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<ShareUi>(ShareUi.Confirm) }
    var job by remember { mutableStateOf<Job?>(null) }
    val publish by rememberUpdatedState(onPublish)
    DisposableEffect(Unit) { onDispose { job?.cancel() } }

    fun send() {
        if (!payload.canPublish || ui is ShareUi.Sending) return
        ui = ShareUi.Sending(LrclibPublisher.Step.RequestingChallenge)
        job = scope.launch {
            val result = try {
                publish(payload) { step -> if (isActive && ui is ShareUi.Sending) ui = ShareUi.Sending(step) }
            } catch (e: CancellationException) {
                if (ui is ShareUi.Sending) ui = ShareUi.Confirm
                throw e
            } catch (e: Exception) {
                LrclibPublisher.Result.Failed(e.message)
            }
            ui = when (result) {
                LrclibPublisher.Result.Published -> ShareUi.Done
                is LrclibPublisher.Result.Failed -> ShareUi.Failed(result.reason)
            }
        }
    }

    Column(modifier.fillMaxSize().background(scheme.background).testTag(SyncTags.LRCLIB)) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr(R.string.share_to_lrclib), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { job?.cancel(); onClose() }, modifier = Modifier.testTag(SyncTags.LRCLIB_CLOSE)) { Text(tr(R.string.close)) }
        }
        HorizontalDivider(color = scheme.onSurface.copy(alpha = 0.08f))
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (val s = ui) {
                ShareUi.Confirm -> {
                    if (justSaved) Text(tr(R.string.d_lrclib_saved_note), style = MaterialTheme.typography.bodyLarge)
                    Text(tr(R.string.lrclib_share_intro), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                    if (!payload.canPublish) Text(tr(R.string.lrclib_missing_info), style = MaterialTheme.typography.bodyMedium, color = scheme.error)
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(scheme.surfaceVariant).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(tr(R.string.lrclib_share_what_sent), style = MaterialTheme.typography.titleSmall)
                        Field(tr(R.string.lrclib_field_title), payload.trackName.ifBlank { tr(R.string.none) })
                        Field(tr(R.string.lrclib_field_artist), payload.artistName.ifBlank { tr(R.string.none) })
                        Field(tr(R.string.lrclib_field_album), payload.albumName.ifBlank { tr(R.string.none) })
                        Field(tr(R.string.lrclib_field_length), tr(R.string.lrclib_field_length_sec, payload.duration))
                        HorizontalDivider(color = scheme.onSurface.copy(alpha = 0.08f))
                        Text(tr(R.string.lrclib_field_synced), style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
                        Text(payload.syncedLyrics, style = MaterialTheme.typography.bodySmall, maxLines = 12, overflow = TextOverflow.Ellipsis)
                        Text(tr(R.string.lrclib_field_plain), style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
                        Text(payload.plainLyrics, style = MaterialTheme.typography.bodySmall, maxLines = 12, overflow = TextOverflow.Ellipsis)
                    }
                }
                is ShareUi.Sending -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        when (val step = s.step) {
                            LrclibPublisher.Step.RequestingChallenge -> tr(R.string.lrclib_requesting)
                            is LrclibPublisher.Step.Solving -> if (step.attempts > 0) tr(R.string.lrclib_solving_tries, com.prism.music.localNumber(step.attempts)) else tr(R.string.lrclib_solving)
                            LrclibPublisher.Step.Publishing -> tr(R.string.lrclib_publishing)
                        },
                        style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag(SyncTags.LRCLIB_STEP),
                    )
                }
                ShareUi.Done -> Text(tr(R.string.lrclib_shared), style = MaterialTheme.typography.titleMedium, color = scheme.primary, modifier = Modifier.testTag(SyncTags.LRCLIB_DONE))
                is ShareUi.Failed -> Column(Modifier.testTag(SyncTags.LRCLIB_FAILED), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr(R.string.lrclib_share_failed), style = MaterialTheme.typography.titleMedium, color = scheme.error)
                    s.reason?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant) }
                    Text(tr(R.string.d_lrclib_failed_kept), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            when (ui) {
                ShareUi.Confirm -> Button(onClick = ::send, enabled = payload.canPublish, modifier = Modifier.testTag(SyncTags.LRCLIB_SEND)) { Text(tr(R.string.share_to_lrclib)) }
                is ShareUi.Sending -> OutlinedButton(onClick = { job?.cancel(); ui = ShareUi.Confirm }) { Text(tr(R.string.cancel)) }
                ShareUi.Done -> Button(onClick = onClose) { Text(tr(R.string.done)) }
                is ShareUi.Failed -> {
                    OutlinedButton(onClick = onClose) { Text(tr(R.string.close)) }
                    Button(onClick = ::send) { Text(tr(R.string.try_again)) }
                }
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String) {
    Row {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(110.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}
