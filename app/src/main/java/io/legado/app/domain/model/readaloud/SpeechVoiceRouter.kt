package io.legado.app.domain.model.readaloud

data class SpeechEngineRoute(
    val engineType: String,
    val engineId: String,
    val speakerId: String = "",
)

data class RoutedSpeechVoice(
    val voice: ReadAloudVoice?,
    val usedFallback: Boolean,
)

/** Selects an executable cue voice; a null cue uses the default route without filtering it. */
object SpeechVoiceRouter {

    fun route(
        cue: ReadAloudPlaybackCue?,
        supportedEngineTypes: Set<String>,
        defaultRoute: SpeechEngineRoute,
        isExecutable: (ReadAloudVoice) -> Boolean = { true },
    ): RoutedSpeechVoice {
        val candidates = buildList {
            add(cue?.voice)
            addAll(cue?.fallbackVoices.orEmpty())
        }.filterNotNull()
            .filter {
                it.enabled && it.available && !it.excluded &&
                    it.engineType in supportedEngineTypes
            }
            .distinctBy(ReadAloudVoice::id)

        val selected = candidates.firstOrNull(isExecutable)
        if (selected != null) {
            return RoutedSpeechVoice(
                voice = selected,
                usedFallback = selected.id != cue?.voice?.id,
            )
        }
        return RoutedSpeechVoice(
            voice = ReadAloudVoice(
                id = if (cue == null && defaultRoute.engineType == ReadAloudVoice.ENGINE_HTTP) {
                    "runtime-http:${defaultRoute.engineId}"
                } else {
                    "runtime-default:${defaultRoute.engineType}:${defaultRoute.engineId}:${defaultRoute.speakerId}"
                },
                engineType = defaultRoute.engineType,
                engineId = defaultRoute.engineId,
                speakerId = defaultRoute.speakerId,
                displayName = "",
                managedBy = ReadAloudVoice.MANAGED_BY_USER,
            ),
            usedFallback = true,
        )
    }
}
