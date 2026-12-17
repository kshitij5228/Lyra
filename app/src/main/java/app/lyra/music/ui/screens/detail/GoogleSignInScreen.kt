package app.lyra.music.ui.screens.detail

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.lyra.music.R
import app.lyra.music.data.youtube.cookieValue
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.state.LyraAccountAndSettingsActions
import app.lyra.music.ui.state.PlayerViewModelPlaybackFacade
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraPageScaffold
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject

/** Google's sign-in page, then music.youtube.com: the cookies it leaves open the account's playlists. */
private const val SIGN_IN_URL = "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&passive=true" +
    "&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26next%3Dhttps%253A%252F%252Fmusic.youtube.com%252F"
private const val MUSIC_ORIGIN = "https://music.youtube.com"
private const val MUSIC_HOST = "music.youtube.com"
private val YOUTUBE_HOMES = setOf("www.youtube.com", "m.youtube.com", "youtube.com")

/** The WebView's cookies for YouTube once Google has signed the account in, or null before. */
private fun signedInCookie(): String? = CookieManager.getInstance().getCookie(MUSIC_ORIGIN)
    ?.takeIf { cookieValue(it, "SAPISID") != null || cookieValue(it, "__Secure-3PAPISID") != null }
/** The web client's configuration holds the anonymous identity and, for a brand account, its page id. */
/** True once the web client has loaded its configuration: before, the identity it reports is empty. */
private const val CONFIG_READY = "(function(){try{return !!ytcfg.get('VISITOR_DATA')}catch(e){return false}})()"
/** Hides the website's own player: the page is only here to sign in, and LYRA's mini player sits below it. */
private const val HIDE_WEB_PLAYER = "(function(){try{document.querySelectorAll('video,audio').forEach(function(m){m.pause()});" +
    "if(!document.getElementById('lyra-hide')){var s=document.createElement('style');s.id='lyra-hide';" +
    "s.textContent='ytmusic-player-bar,ytmusic-player-page,#player-bar-background{display:none!important}';document.head.appendChild(s)}}catch(e){}})()"

private suspend fun WebView.evaluate(script: String): String = suspendCancellableCoroutine { done ->
    evaluateJavascript(script) { done.resume(it.orEmpty()) }
}

private const val READ_CONFIG = "(function(){try{return {v:ytcfg.get('VISITOR_DATA')||'',d:ytcfg.get('DATASYNC_ID')||''}}catch(e){return {v:'',d:''}}})()"

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun GoogleSignInScreen(
    accountFacade: LyraAccountAndSettingsActions,
    playbackFacade: PlayerViewModelPlaybackFacade,
    navController: NavHostController,
) {
    val scope = rememberCoroutineScope()
    val failed = stringResource(R.string.google_signin_failed)
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var sentToMusic by remember { mutableStateOf(false) }
    var signedIn by remember { mutableStateOf(false) }

    fun finish(view: WebView, cookie: String) {
        if (checking) return
        checking = true
        error = null
        view.evaluateJavascript(READ_CONFIG) { result ->
            val config = runCatching { JSONObject(result) }.getOrNull()
            scope.launch {
                try {
                    accountFacade.connectYouTubeGoogle(cookie, config?.optString("v"), config?.optString("d"))
                    navController.popBackStack()
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) {
                    error = failed
                    checking = false
                    app.lyra.music.data.diagnostics.DiagnosticLog.recordFailure("youtube-account", failure)
                }
            }
        }
    }

    /** Google may end the sign-in on www.youtube.com or m.youtube.com: the session is there, music.youtube.com reads it. */
    fun continueToMusic(view: WebView, host: String) {
        if (sentToMusic) return
        sentToMusic = true
        app.lyra.music.data.diagnostics.DiagnosticLog.record("youtube-account", "sign-in ended on $host, opening music.youtube.com")
        view.loadUrl(MUSIC_ORIGIN)
    }
    /** Leaving after signing in keeps the account instead of dropping it. */
    fun leave() {
        val view = webView
        val cookie = signedInCookie()
        if (view == null || cookie == null || checking) { navController.popBackStack(); return }
        val host = view.url?.let { android.net.Uri.parse(it).host }.orEmpty()
        when {
            host == MUSIC_HOST -> finish(view, cookie)
            // Already sent there once (a consent page in between, for instance): leaving now means leaving.
            sentToMusic -> navController.popBackStack()
            else -> continueToMusic(view, host.ifBlank { "unknown" })
        }
    }
    /*
     * music.youtube.com is a single-page app: its load can finish before the session cookies land, and no
     * later page load comes to try again. Checking on a short timer confirms the account as soon as it can.
     */
    LaunchedEffect(Unit) {
        while (true) {
            delay(700)
            val view = webView ?: continue
            val cookie = signedInCookie()
            signedIn = cookie != null
            val host = view.url?.let { android.net.Uri.parse(it).host }.orEmpty()
            if (host == MUSIC_HOST) view.evaluateJavascript(HIDE_WEB_PLAYER, null)
            if (cookie == null || checking || error != null) continue
            when {
                host == MUSIC_HOST -> if (view.evaluate(CONFIG_READY) == "true") finish(view, cookie)
                host in YOUTUBE_HOMES -> continueToMusic(view, host)
            }
        }
    }
    BackHandler {
        val view = webView
        when {
            checking -> Unit
            signedInCookie() != null -> leave()
            view != null && view.canGoBack() -> view.goBack()
            else -> navController.popBackStack()
        }
    }

    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing

    LyraPageScaffold(
        title = stringResource(R.string.google_signin_title),
        onBack = ::leave,
    ) { inner ->
        val hasSong by playbackFacade.hasActiveSong.collectAsStateWithLifecycle()
        val pageColor = colors.canvas.toArgb()
        Box(
            Modifier
                .padding(inner)
                .padding(bottom = if (hasSong) spacing.dockHeight else 0.dp)
                .fillMaxSize(),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = true
                        CookieManager.getInstance().setAcceptCookie(true)
                        visibility = android.view.View.INVISIBLE
                        setBackgroundColor(pageColor)
                        webViewClient = object : WebViewClient() {
                            override fun onPageCommitVisible(view: WebView, url: String?) {
                                if (view.visibility == android.view.View.INVISIBLE) view.visibility = android.view.View.VISIBLE
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                val host = url?.let { android.net.Uri.parse(it).host }.orEmpty()
                                if (host != MUSIC_HOST && host !in YOUTUBE_HOMES) return
                                if (host == MUSIC_HOST) view.evaluateJavascript(HIDE_WEB_PLAYER, null)
                                val cookie = signedInCookie() ?: return
                                if (host == MUSIC_HOST) finish(view, cookie) else continueToMusic(view, host)
                            }
                        }
                        CookieManager.getInstance().removeAllCookies { loadUrl(SIGN_IN_URL) }
                        webView = this
                    }
                },
                onRelease = { it.stopLoading(); it.destroy() },
            )
            if (checking) {
                Surface(Modifier.fillMaxSize(), color = colors.canvas) {
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        ContainedLoadingIndicator()
                        Text(
                            text = stringResource(R.string.google_signin_checking),
                            modifier = Modifier.padding(spacing.space4),
                            style = typography.bodyPrimary,
                            color = colors.primaryText,
                        )
                    }
                }
            }
            if (signedIn && !checking && error == null) {
                LyraButton(
                    text = stringResource(R.string.google_signin_use_account),
                    onClick = ::leave,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = spacing.pageGutter, vertical = spacing.space4),
                )
            }
            error?.let { message ->
                LyraCard(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(spacing.space4),
                    shape = LyraShapes.Card,
                    containerColor = colors.errorContainer,
                    borderColor = colors.error.copy(alpha = 0.45f),
                ) {
                    Column(
                        modifier = Modifier.padding(spacing.space4),
                        verticalArrangement = Arrangement.spacedBy(spacing.space2),
                    ) {
                        Text(message, style = typography.bodySecondary, color = colors.error)
                        LyraButton(
                            text = stringResource(R.string.google_signin_retry),
                            onClick = { error = null; sentToMusic = false; webView?.loadUrl(SIGN_IN_URL) },
                            size = LyraButtonSize.Compact,
                            style = LyraButtonStyle.Outlined,
                        )
                    }
                }
            }
        }
    }
}
