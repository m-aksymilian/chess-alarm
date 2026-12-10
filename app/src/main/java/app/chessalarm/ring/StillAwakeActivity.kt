package app.chessalarm.ring

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.chessalarm.alarm.StillAwakeController
import app.chessalarm.alarm.StillAwakePlanner
import app.chessalarm.data.AnswerTask
import app.chessalarm.data.AppStore
import app.chessalarm.data.CheckStage
import app.chessalarm.puzzle.PuzzleSession
import app.chessalarm.ui.ChessAlarmTheme
import app.chessalarm.ui.Icons
import app.chessalarm.ui.Palette
import app.chessalarm.ui.PillButton
import app.chessalarm.ui.PuzzleBoard
import app.chessalarm.ui.Type
import app.chessalarm.ui.rememberBoardSounds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * "Are you still awake?" check screen. Opens over the lock screen. Passing needs a real task
 * (type a code on a shuffled keypad, hold for 3 s, or solve a mate in one), never a single tap.
 * Leaving the screen is allowed: not answering in time simply re-rings the alarm.
 */
class StillAwakeActivity : ComponentActivity() {
    companion object {
        private const val EXTRA_PRACTICE = "practice"

        /** Opens the check screen in practice mode (from Settings): nothing rings if you fail. */
        fun practice(context: Context) = context.startActivity(
            Intent(context, StillAwakeActivity::class.java).putExtra(EXTRA_PRACTICE, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppStore.init(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
        )
        enableEdgeToEdge()
        val practice = intent.getBooleanExtra(EXTRA_PRACTICE, false)
        setContent { ChessAlarmTheme { CheckScreen(practice, onClose = { finishAndRemoveTask() }) } }
    }
}

private enum class Outcome { PASSED, ALL_PASSED, TOO_LATE }

@Composable
private fun CheckScreen(practice: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val data by AppStore.data.collectAsState()
    val series = data.stillAwakeSeries
    val config = if (practice) data.settings.stillAwake else series?.config ?: data.settings.stillAwake
    var outcome by remember { mutableStateOf<Outcome?>(null) }
    val practiceDeadline = remember { System.currentTimeMillis() + config.responseSec * 1000L }
    val deadline = if (practice) practiceDeadline else series?.dueAtMs ?: 0L
    val total = config.responseSec * 1000L
    val seed = if (practice) remember { Random.nextLong() } else (series?.seed ?: 0L) * 31 + (series?.checkNumber ?: 0)

    // Nothing to answer (already answered, missed, or no check running): close.
    LaunchedEffect(series?.stage, outcome) {
        if (outcome != null) {
            delay(1800)
            onClose()
        } else if (!practice && series?.stage != CheckStage.ASKING) {
            onClose()
        }
    }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(200) } }
    val left = (deadline - now).coerceAtLeast(0)

    fun submit() {
        outcome = if (practice) {
            Outcome.PASSED
        } else {
            if (StillAwakeController.answer(context)) {
                if (AppStore.current.stillAwakeSeries == null) Outcome.ALL_PASSED else Outcome.PASSED
            } else {
                Outcome.TOO_LATE
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.Background).safeDrawingPadding()) {
        val o = outcome
        if (o != null) {
            Result(o, nextInMin = AppStore.current.stillAwakeSeries?.config?.delayMin)
            return@Box
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(24.dp))
            Text(if (practice) "Practice check" else "Are you still awake?", style = Type.LargeTitle.copy(fontSize = 30.sp), textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            val subtitle = when {
                practice -> "This is how a check works. Nothing rings in practice."
                series != null && series.config.checks > 1 ->
                    "Check ${series.config.checks - series.passesLeft + 1} of ${series.config.checks}. Answer before the time runs out, or the alarm rings again."
                else -> "Answer before the time runs out, or the alarm rings again."
            }
            Text(subtitle, style = Type.Secondary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            Countdown(left, total)
            Spacer(Modifier.height(20.dp))
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when (config.answer) {
                    AnswerTask.CODE -> CodeTask(
                        code = if (practice || series == null) remember { (1..4).joinToString("") { Random.nextInt(10).toString() } }
                        else StillAwakePlanner.code(series),
                        seed = seed,
                        onPass = ::submit,
                    )
                    AnswerTask.HOLD -> HoldTask(::submit)
                    AnswerTask.MATE -> MateTask(seed, ::submit)
                }
            }
            if (practice) {
                PillButton("Close", Modifier.fillMaxWidth().padding(bottom = 16.dp), color = Palette.Grouped, onClick = onClose)
            }
        }
    }
}

@Composable
private fun Countdown(leftMs: Long, totalMs: Long) {
    val frac = if (totalMs <= 0) 0f else (leftMs.toFloat() / totalMs).coerceIn(0f, 1f)
    val color = if (frac < 0.25f) Palette.Danger else Palette.Accent
    Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 6.dp.toPx()
            drawArc(Palette.Grouped, 0f, 360f, false, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = Stroke(w))
            drawArc(color, -90f, 360f * frac, false, Offset(w / 2, w / 2), Size(size.width - w, size.height - w),
                style = Stroke(w, cap = StrokeCap.Round))
        }
        Text("${(leftMs + 999) / 1000}", style = Type.BigTime.copy(fontSize = 34.sp, fontWeight = FontWeight.Light))
    }
}

/** Type the 4-digit code on a keypad whose digits are shuffled for every check (no muscle memory). */
@Composable
private fun CodeTask(code: String, seed: Long, onPass: () -> Unit) {
    val keys = remember(seed) { (0..9).map { it.toString() }.shuffled(Random(seed + 7)) }
    var typed by remember { mutableStateOf("") }
    val shake = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val view = LocalView.current

    fun press(k: String) {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (typed.length >= 4) return
        typed += k
        if (typed.length == 4) {
            if (typed == code) onPass() else scope.launch {
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                for (x in listOf(16f, -14f, 10f, -6f, 0f)) shake.animateTo(x, tween(45))
                typed = ""
            }
        }
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Type this code", style = Type.Secondary)
        Spacer(Modifier.height(6.dp))
        Text(code.toList().joinToString("  "), style = Type.BigTime.copy(fontSize = 44.sp, fontWeight = FontWeight.Normal, letterSpacing = 4.sp))
        Spacer(Modifier.height(14.dp))
        Row(Modifier.graphicsLayer { translationX = shake.value * density }, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            for (i in 0 until 4) {
                Box(
                    Modifier.size(16.dp).clip(CircleShape)
                        .background(if (i < typed.length) Palette.Accent else Palette.Elevated),
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        val rows = listOf(keys.subList(0, 3), keys.subList(3, 6), keys.subList(6, 9))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            for (r in rows) Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) { r.forEach { Key(it) { press(it) } } }
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Spacer(Modifier.size(74.dp))
                Key(keys[9]) { press(keys[9]) }
                Box(
                    Modifier.size(74.dp).clip(CircleShape).clickable { if (typed.isNotEmpty()) typed = typed.dropLast(1) },
                    contentAlignment = Alignment.Center,
                ) { Text("Delete", style = Type.Secondary.copy(color = Palette.Text)) }
            }
        }
    }
}

@Composable
private fun Key(label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(74.dp).clip(CircleShape).background(Palette.Elevated).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = Type.BigTime.copy(fontSize = 30.sp, fontWeight = FontWeight.Normal)) }
}

/** Press and hold for 3 seconds; letting go early starts over. */
@Composable
private fun HoldTask(onPass: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    var done by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Press and hold for 3 seconds", style = Type.Secondary)
        Spacer(Modifier.height(24.dp))
        Box(
            Modifier.size(200.dp).pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    val job = scope.launch {
                        progress.animateTo(1f, tween(((1f - progress.value) * 3000).toInt(), easing = LinearEasing))
                        if (!done) {
                            done = true
                            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                            onPass()
                        }
                    }
                    waitForUpOrCancellation()
                    if (!done) {
                        job.cancel()
                        scope.launch { progress.animateTo(0f, tween(250)) }
                    }
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = 10.dp.toPx()
                drawCircle(Palette.Grouped, radius = size.minDimension / 2 - w / 2, style = Stroke(w))
                drawArc(Palette.Accent, -90f, 360f * progress.value, false, Offset(w / 2, w / 2),
                    Size(size.width - w, size.height - w), style = Stroke(w, cap = StrokeCap.Round))
            }
            Box(
                Modifier.size(150.dp).scale(1f - progress.value * 0.08f).clip(CircleShape).background(Palette.Elevated),
                contentAlignment = Alignment.Center,
            ) { Text("Hold", style = Type.Title.copy(fontSize = 22.sp)) }
        }
    }
}

/** Solve a mate in one (any mating move counts). */
@Composable
private fun MateTask(seed: Long, onPass: () -> Unit) {
    val context = LocalContext.current
    val sounds = rememberBoardSounds()
    val pool = remember { PuzzleRepository.all(context).filter { it.theme == "mateIn1" } }
    var pick by remember(seed) { mutableIntStateOf(Random(seed).nextInt(pool.size)) }
    val session = remember(pick) { PuzzleSession(pool[pick]) }
    var version by remember { mutableIntStateOf(0) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "${if (session.solverColor == app.chessalarm.chess.Color.WHITE) "White" else "Black"} to move \u00b7 checkmate in one",
            style = Type.Secondary,
        )
        Spacer(Modifier.height(10.dp))
        PuzzleBoard(
            session = session,
            version = version,
            submit = { m ->
                val r = session.attempt(m)
                if (r is PuzzleSession.Result.Solved) { version++; onPass() }
                r
            },
            onTouch = {},
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
            sounds = sounds,
            showInfo = false,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Different puzzle",
            style = Type.Secondary.copy(color = Palette.Accent),
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { pick = (pick + 1) % pool.size }.padding(8.dp),
        )
    }
}

@Composable
private fun Result(o: Outcome, nextInMin: Int?) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val scale by animateFloatAsState(if (shown) 1f else 0.4f, spring(dampingRatio = 0.45f, stiffness = 260f), label = "r")
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        val ok = o != Outcome.TOO_LATE
        Box(
            Modifier.size(110.dp).scale(scale).background(if (ok) Palette.Accent else Palette.Danger, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (ok) Icon(Icons.Check, null, tint = Color.Black, modifier = Modifier.size(58.dp))
            else Text("!", style = Type.LargeTitle.copy(color = Color.Black))
        }
        Spacer(Modifier.height(24.dp))
        Text(
            when (o) {
                Outcome.ALL_PASSED -> "You’re up"
                Outcome.PASSED -> "Check passed"
                Outcome.TOO_LATE -> "Too late"
            },
            style = Type.LargeTitle.copy(fontWeight = FontWeight.SemiBold),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            when (o) {
                Outcome.ALL_PASSED -> "Have a good day."
                Outcome.PASSED -> if (nextInMin != null) "Next check in $nextInMin min." else "Well done."
                Outcome.TOO_LATE -> "The time ran out, so the alarm rings again."
            },
            style = Type.Secondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(280.dp),
        )
    }
}
