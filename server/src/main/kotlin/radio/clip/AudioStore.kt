package radio.clip

import io.vaxcer.core.Component
import java.nio.file.Files
import java.nio.file.Path
import radio.AppProperties

/** Recordings on the server disk. File names come from the clip ID, never from the client. */
@Component
class AudioStore(app: AppProperties) {
    private val dir: Path = Files.createDirectories(Path.of(app.audioDir).toAbsolutePath())

    fun path(clip: Clip): Path = dir.resolve(clip.fileName)
}
