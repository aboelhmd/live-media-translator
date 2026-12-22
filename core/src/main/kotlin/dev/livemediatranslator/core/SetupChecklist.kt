package dev.livemediatranslator.core

/**
 * The setup steps, in the order the user does them. The permission comes
 * before Live Caption: on One UI, switching an accessibility service on or
 * off turns Live Caption off.
 */
enum class SetupStepId { SERVICE, LIVE_CAPTION, LANGUAGES, TRY_IT }

enum class SetupStatus {
    DONE,
    TODO,
    /** Started, waiting for the system: service enabled but not bound yet, models downloading. */
    WAITING,
    /** Cannot be checked (Live Caption state unreadable and no caption window seen yet). */
    UNKNOWN,
}

/** What the app knows about the device. */
data class SetupFacts(
    /** Live Caption switch, or null when the app cannot read it. */
    val liveCaptionOn: Boolean?,
    /** The reader service has seen a Live Caption window at least once. */
    val captionWindowSeen: Boolean,
    val serviceEnabled: Boolean,
    val serviceConnected: Boolean,
    /** Languages the user watches videos in. */
    val videoLanguages: Set<String>,
    val target: String,
    val downloadedModels: Set<String>,
    val downloadingModels: Set<String>,
    /** A translation has been shown at least once. */
    val translationShown: Boolean,
)

data class SetupStep(
    val id: SetupStepId,
    val status: SetupStatus,
    /** For [SetupStepId.LANGUAGES]: models still to download, in display order. */
    val missingModels: List<String> = emptyList(),
)

data class SetupReport(
    val steps: List<SetupStep>,
    /** The first step that is not done, or null when all are. */
    val next: SetupStepId?,
    /** Live Caption, service and languages are done: translation can work. */
    val ready: Boolean,
) {
    fun step(id: SetupStepId) = steps.first { it.id == id }
}

/** Turns [SetupFacts] into the onboarding checklist. Pure. */
object SetupChecklist {

    /** ML Kit translates through English, so English is always needed. */
    const val PIVOT = "en"

    fun evaluate(f: SetupFacts): SetupReport {
        val liveCaption = when (f.liveCaptionOn) {
            true -> SetupStatus.DONE
            false -> SetupStatus.TODO
            null -> if (f.captionWindowSeen) SetupStatus.DONE else SetupStatus.UNKNOWN
        }
        val service = when {
            f.serviceConnected -> SetupStatus.DONE
            f.serviceEnabled -> SetupStatus.WAITING
            else -> SetupStatus.TODO
        }
        val missing = neededModels(f.videoLanguages, f.target).filter { it !in f.downloadedModels }
        val languages = when {
            f.videoLanguages.isEmpty() -> SetupStatus.TODO
            missing.isEmpty() -> SetupStatus.DONE
            missing.all { it in f.downloadingModels } -> SetupStatus.WAITING
            else -> SetupStatus.TODO
        }
        val steps = listOf(
            SetupStep(SetupStepId.SERVICE, service),
            SetupStep(SetupStepId.LIVE_CAPTION, liveCaption),
            SetupStep(SetupStepId.LANGUAGES, languages, missing),
            SetupStep(SetupStepId.TRY_IT, if (f.translationShown) SetupStatus.DONE else SetupStatus.TODO),
        )
        return SetupReport(
            steps = steps,
            next = steps.firstOrNull { it.status != SetupStatus.DONE }?.id,
            ready = steps.take(3).all { it.status == SetupStatus.DONE },
        )
    }

    /** Video languages (sorted), then the target, then English; no duplicates. */
    fun neededModels(videoLanguages: Set<String>, target: String): List<String> =
        ((videoLanguages - target - PIVOT).sorted() + target + PIVOT).distinct()
}
