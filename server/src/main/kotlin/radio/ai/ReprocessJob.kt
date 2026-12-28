package radio.ai

import io.vaxcer.core.ApplicationWorker
import io.vaxcer.core.Component
import io.vaxcer.core.Configuration
import io.vaxcer.core.Vaxel
import io.vaxcer.cronWorker
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import org.slf4j.LoggerFactory
import radio.AppProperties
import radio.ServerMessage
import radio.clip.AudioStore
import radio.clip.Clip
import radio.clip.Clips
import radio.live.Rooms

private const val MAX_ATTEMPTS = 3
private const val MAX_CLIPS_PER_RUN = 200

/** Makes the corrected text (v2) for uploaded clips. */
@Component
class ReprocessJob(
    private val clips: Clips,
    private val audio: AudioStore,
    private val foundry: FoundryClient,
    private val rooms: Rooms,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    suspend fun run() {
        // Each clip runs at most once here, so a failing clip waits for the next schedule.
        for (clip in clips.unprocessed(MAX_CLIPS_PER_RUN)) {
            try {
                process(clip)
            } catch (e: CancellationException) {
                throw e
            } catch (_: FoundryBusyException) {
                log.warn("Foundry is busy, continuing at the next schedule")
                return
            } catch (e: Exception) {
                log.warn("Reprocessing clip {} failed", clip.id, e)
                clips.markFailedAttempt(clip.id, e.toString(), giveUp = clip.attempts + 1 >= MAX_ATTEMPTS)
            }
        }
    }

    private suspend fun process(clip: Clip) {
        val heard = foundry.transcribe(audio.path(clip), clip.mime)
        val correction = if (heard.isEmpty()) null else foundry.correct(clip.textV1, heard)
        clips.markDone(clip.id, correction?.text.orEmpty(), correction?.summary)
        clips.find(clip.id)?.let { rooms[clip.channelId].broadcast(ServerMessage.Clip(it.toDto())) }
    }
}

@Configuration
class ReprocessSchedule {
    @Vaxel
    fun reprocessWorker(job: ReprocessJob, app: AppProperties): ApplicationWorker {
        val log = LoggerFactory.getLogger(ReprocessJob::class.java)
        if (!app.foundry.configured) log.warn("Foundry is not configured, clips keep their first-pass text")
        return cronWorker("reprocess", expression = app.reprocessCron, zone = ZoneId.of("Asia/Seoul")) {
            if (app.foundry.configured) job.run()
        }
    }
}
