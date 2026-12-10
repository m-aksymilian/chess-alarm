package app.chessalarm.data

import kotlinx.serialization.Serializable

@Serializable
enum class SoundType { BUILT_IN, SYSTEM, FILE, SPOTIFY }

/**
 * A sound source. [value] is: a raw resource name (BUILT_IN), a content URI (SYSTEM),
 * an absolute path in app storage (FILE), or a Spotify URI (SPOTIFY).
 */
@Serializable
data class SoundChoice(
    val type: SoundType,
    val value: String,
    val title: String,
    val subtitle: String = "",
    val imageUrl: String? = null,
    val shuffle: Boolean = false,
)

@Serializable
enum class VibrationPattern(val label: String) {
    PULSE("Pulse"), HEARTBEAT("Heartbeat"), CONTINUOUS("Continuous"),
    RAPID_BURST("Rapid burst"), ESCALATING("Escalating"), SOS("SOS")
}

@Serializable
enum class Intensity(val label: String) {
    GENTLE("Gentle"), NORMAL("Normal"), STRONG("Strong"), VIOLENT("Violent"), MAXIMUM("Maximum")
}

@Serializable
enum class SolvingMode(val label: String) {
    VIBRATE_ONLY("Vibration only, no sound"),
    LOW_SOUND("Low sound, vibration continues"),
    NO_CHANGE("No change until first correct move"),
}

@Serializable
enum class GentleVibration(val label: String) { OFF("Off"), SOFT("Very soft") }

/** The wake sequence and vibration configuration. Global defaults live in [Settings.wake]. */
@Serializable
data class WakeConfig(
    val fadeInEnabled: Boolean = true,
    val gentleDurationSec: Int = 60,
    val gentleStartPercent: Int = 5,
    val gentleMaxPercent: Int = 50,
    val gentleVibration: GentleVibration = GentleVibration.OFF,
    val violentPreset: Intensity = Intensity.VIOLENT,
    val secondarySoundEnabled: Boolean = false,
    val secondarySound: SoundChoice = BuiltInTunes.default(harsh = true),
    val solvingMode: SolvingMode = SolvingMode.VIBRATE_ONLY,
    val inactivitySec: Int = 20,
    val vibrationEnabled: Boolean = true,
    val vibrationPattern: VibrationPattern = VibrationPattern.PULSE,
    val intensity: Intensity = Intensity.NORMAL,
    val smartEscalation: Boolean = true,
    val volumePercent: Int = 100,
)

/** Per-alarm overrides; null means "use the global default". */
@Serializable
data class WakeOverrides(
    val fadeInEnabled: Boolean? = null,
    val gentleDurationSec: Int? = null,
    val gentleStartPercent: Int? = null,
    val gentleMaxPercent: Int? = null,
    val gentleVibration: GentleVibration? = null,
    val violentPreset: Intensity? = null,
    val secondarySoundEnabled: Boolean? = null,
    val secondarySound: SoundChoice? = null,
    val solvingMode: SolvingMode? = null,
    val inactivitySec: Int? = null,
    val vibrationEnabled: Boolean? = null,
    val vibrationPattern: VibrationPattern? = null,
    val intensity: Intensity? = null,
    val smartEscalation: Boolean? = null,
    val volumePercent: Int? = null,
) {
    fun applyTo(base: WakeConfig) = WakeConfig(
        fadeInEnabled = fadeInEnabled ?: base.fadeInEnabled,
        gentleDurationSec = gentleDurationSec ?: base.gentleDurationSec,
        gentleStartPercent = gentleStartPercent ?: base.gentleStartPercent,
        gentleMaxPercent = gentleMaxPercent ?: base.gentleMaxPercent,
        gentleVibration = gentleVibration ?: base.gentleVibration,
        violentPreset = violentPreset ?: base.violentPreset,
        secondarySoundEnabled = secondarySoundEnabled ?: base.secondarySoundEnabled,
        secondarySound = secondarySound ?: base.secondarySound,
        solvingMode = solvingMode ?: base.solvingMode,
        inactivitySec = inactivitySec ?: base.inactivitySec,
        vibrationEnabled = vibrationEnabled ?: base.vibrationEnabled,
        vibrationPattern = vibrationPattern ?: base.vibrationPattern,
        intensity = intensity ?: base.intensity,
        smartEscalation = smartEscalation ?: base.smartEscalation,
        volumePercent = volumePercent ?: base.volumePercent,
    )
}

@Serializable
data class Alarm(
    val id: Long,
    val hour: Int,
    val minute: Int,
    val label: String = "",
    val enabled: Boolean = true,
    /** ISO day-of-week numbers (1 = Monday ... 7 = Sunday). Empty = one-time alarm. */
    val days: Set<Int> = emptySet(),
    /** Null = use the default sound from Settings. */
    val sound: SoundChoice? = null,
    val wake: WakeOverrides = WakeOverrides(),
    val stillAwakeCheck: Boolean? = null,
    val adaptiveDifficulty: Boolean? = null,
)

/** How you prove you're awake when the still-awake check asks. None of them is a one-tap action. */
@Serializable
enum class AnswerTask(val label: String) {
    CODE("Type a code"),
    HOLD("Hold for 3 seconds"),
    MATE("Solve a mate in one"),
}

/** The "Are you still awake?" check: every part of it is configurable. */
@Serializable
data class StillAwakeConfig(
    /** Minutes after solving (or after a re-ring) before the next check asks. */
    val delayMin: Int = 3,
    /** Seconds you have to answer. */
    val responseSec: Int = 60,
    /** How many checks you must pass. A missed check re-rings and does not count as a pass. */
    val checks: Int = 1,
    /** How you answer a check. */
    val answer: AnswerTask = AnswerTask.CODE,
    /** After this many missed checks (re-rings) in one series, it stops checking. */
    val maxMisses: Int = 3,
    /** Re-ring: seconds of vibration only before any sound. */
    val vibrationOnlySec: Int = 15,
    /** Re-ring: seconds to fade the sound from [startVolumePercent] into the violent phase (0 = straight to violent). */
    val fadeSec: Int = 60,
    val startVolumePercent: Int = 2,
    /** Null = the default alarm sound. */
    val sound: SoundChoice? = null,
    val vibrationPattern: VibrationPattern = VibrationPattern.PULSE,
    val vibrationIntensity: Intensity = Intensity.NORMAL,
    val smartEscalation: Boolean = true,
    val solvingMode: SolvingMode = SolvingMode.VIBRATE_ONLY,
    /** Show a "Skip puzzle" button on the re-ring. */
    val skippable: Boolean = true,
)

@Serializable
data class Settings(
    val onboardingDone: Boolean = false,
    val defaultSound: SoundChoice = BuiltInTunes.default(harsh = false),
    val wake: WakeConfig = WakeConfig(),
    val minRating: Int = 1200,
    val maxRating: Int = 1900,
    // Extra features (all toggles)
    val adaptiveDifficulty: Boolean = true,
    val stillAwakeCheck: Boolean = false,
    val stillAwake: StillAwakeConfig = StillAwakeConfig(),
    val statsEnabled: Boolean = true,
    val bedtimeReminder: Boolean = false,
    val bedtimeHoursBefore: Int = 8,
    val emergencyExitEnabled: Boolean = true,
    val emergencyCode: String = DEFAULT_EMERGENCY_CODE,
    val widgetEnabled: Boolean = true,
    val preventEscape: Boolean = true,
    val spotifyClientId: String = "",
) {
    companion object {
        const val DEFAULT_EMERGENCY_CODE = "I am awake and this is a real emergency"
    }
}

@Serializable
data class EscapeEvent(val atMs: Long, val reason: String)

@Serializable
data class Stats(
    val solved: Int = 0,
    val totalSolveMs: Long = 0,
    val streak: Int = 0,
    val bestStreak: Int = 0,
    /** Epoch day of the last counted wake-up. */
    val lastWakeEpochDay: Long = -1,
    val emergencyExits: List<Long> = emptyList(),
    val escapes: List<EscapeEvent> = emptyList(),
    /** Escapes not yet warned about at bedtime. */
    val pendingEscapeWarning: EscapeEvent? = null,
) {
    val averageSolveMs: Long get() = if (solved == 0) 0 else totalSolveMs / solved
}

@Serializable
data class AppData(
    val alarms: List<Alarm> = emptyList(),
    val settings: Settings = Settings(),
    val stats: Stats = Stats(),
    val adaptiveTarget: Int? = null,
    val recentPuzzles: List<String> = emptyList(),
    /** The running still-awake check, if any. Persisted so reboots and force-stops can't lose it. */
    val stillAwakeSeries: StillAwakeSeries? = null,
    val spotifyToken: String? = null,
    val spotifyTokenExpiresAt: Long = 0,
    val spotifyUser: String? = null,
)

@Serializable
enum class CheckStage {
    /** Waiting until it's time to ask. */
    WAITING,

    /** Asking; the answer deadline is running. */
    ASKING,

    /** The check was missed and the alarm is ringing again. */
    RINGING,
}

/**
 * A series of still-awake checks after an alarm was solved. [config] is a snapshot taken when the
 * series started, so changing Settings half asleep can't weaken a check that is already running.
 */
@Serializable
data class StillAwakeSeries(
    val stage: CheckStage,
    /** WAITING: when to ask. ASKING: the answer deadline. RINGING: when the re-ring started. */
    val dueAtMs: Long,
    /** Passed checks still needed. */
    val passesLeft: Int,
    /** Checks missed so far (each one re-rang). */
    val misses: Int = 0,
    /** 1-based number of the current check. */
    val checkNumber: Int = 1,
    val startedAtMs: Long,
    /** Seeds the code / puzzle of each check, so it stays the same if the screen is reopened. */
    val seed: Long,
    val config: StillAwakeConfig,
)

/** Why the ringing screen was shown. */
@Serializable
enum class RingKind { ALARM, STILL_AWAKE, TEST_ALARM, TEST_SEQUENCE, TEST_STILL_AWAKE }

/** The currently ringing alarm, persisted so a reboot or process death resumes ringing. */
@Serializable
data class ActiveRing(
    val alarmId: Long,
    val kind: RingKind,
    val startedAtMs: Long,
    val puzzleId: String? = null,
    /** Set once the ring service has run for this session in the current boot. */
    val bootCount: Int = -1,
    val label: String = "",
)

object BuiltInTunes {
    data class Tune(val res: String, val title: String, val mood: String)

    val all = listOf(
        Tune("tune_dawn", "Dawn", "Gentle"),
        Tune("tune_meadow", "Meadow", "Gentle"),
        Tune("tune_lumen", "Lumen", "Gentle"),
        Tune("tune_tidal", "Tidal", "Medium"),
        Tune("tune_pulse", "Pulse", "Medium"),
        Tune("tune_ascent", "Ascent", "Harsh"),
        Tune("tune_klaxon", "Klaxon", "Harsh"),
        Tune("tune_siren", "Siren", "Harsh"),
    )

    fun choice(t: Tune) = SoundChoice(SoundType.BUILT_IN, t.res, t.title, t.mood)

    fun default(harsh: Boolean) = choice(if (harsh) all.first { it.res == "tune_klaxon" } else all.first())
}
