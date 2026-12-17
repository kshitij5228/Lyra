package app.lyra.music.ui.state

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import app.lyra.music.LyraApplication
import app.lyra.music.LyraModel
import app.lyra.music.ui.viewmodel.EqualizerViewModel
import app.lyra.music.ui.viewmodel.JamViewModel

/**
 * Single root bundle of decoupled presentation facades backed by [LyraModel], [EqualizerViewModel], and [JamViewModel].
 *
 * Keeps a single lifecycle-aware [JamViewModel] bound to [LyraModel.ui] playback so navigating
 * between Jam, Listen, Search, and Player never drops an active Jam room or sync session.
 */
@Stable
class LyraStudioFacades(
    val playback: PlayerViewModelPlaybackFacade,
    val discovery: LyraModelDiscoveryFacade,
    val library: LyraModelLibraryFacade,
    val accountAndSettings: LyraModelAccountAndSettingsFacade,
    val equalizerFactory: () -> EqualizerViewModelFacade,
    val jamFactory: () -> LyraJamViewModelFacade,
)

@Composable
fun rememberLyraStudioFacades(
    model: LyraModel,
    equalizerViewModelProvider: () -> EqualizerViewModel = {
        EqualizerViewModel(model.getApplication())
    },
    jamViewModelProvider: () -> JamViewModel = {
        val app = model.getApplication<Application>()
        (app as? LyraApplication)?.jamSession ?: JamViewModel(app)
    },
): LyraStudioFacades {
    val sharedJam = remember(model) {
        jamViewModelProvider().apply { attachPlayback(model.ui, model) }
    }
    LaunchedEffect(sharedJam, model, model.ui) {
        sharedJam.attachPlayback(model.ui, model)
    }
    return remember(model, sharedJam) {
        LyraStudioFacades(
            playback = PlayerViewModelPlaybackFacade(model.ui),
            discovery = LyraModelDiscoveryFacade(model),
            library = LyraModelLibraryFacade(model),
            accountAndSettings = LyraModelAccountAndSettingsFacade(model),
            equalizerFactory = { EqualizerViewModelFacade(equalizerViewModelProvider()) },
            jamFactory = { LyraJamViewModelFacade(sharedJam) },
        )
    }
}
