package app.lyra.music.ui.screens.detail

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lyra.music.AccountUi
import app.lyra.music.R
import app.lyra.music.ui.state.LyraAccountAndSettingsActions
import app.lyra.music.ui.components.LyraBadge
import app.lyra.music.ui.components.LyraBadgeTone
import app.lyra.music.ui.components.LyraButton
import app.lyra.music.ui.components.LyraButtonSize
import app.lyra.music.ui.components.LyraButtonStyle
import app.lyra.music.ui.components.LyraCard
import app.lyra.music.ui.components.LyraSegmentedRow
import app.lyra.music.ui.theme.LyraIcons
import app.lyra.music.ui.theme.LyraMotion
import app.lyra.music.ui.theme.LyraShapes
import app.lyra.music.ui.theme.LyraTheme

private enum class LoginAuthMethod {
    EMAIL_CODE,
    PASSWORD,
}

/**
 * LYRA-native Spotify authentication & offline-first entry screen.
 *
 * Uses an adaptive compact/expanded layout with segmented auth mode switching, clear error and
 * loading states, OTP code verification, Google OAuth flow preservation, and guest continuation.
 */
@Composable
fun AccountScreen(accountFacade: LyraAccountAndSettingsActions, account: AccountUi) {
    val colors = LyraTheme.colors
    val spacing = LyraTheme.spacing

    var googleActive by remember { mutableStateOf(false) }
    var googleFailed by remember { mutableStateOf(false) }
    if (googleActive) {
        SpotifyGoogleSignIn(
            onSigned = { code, idToken ->
                googleActive = false
                googleFailed = false
                accountFacade.connectSpotifyGoogle(code, idToken, SPOTIFY_GOOGLE_REDIRECT)
            },
            onFailed = {
                googleActive = false
                googleFailed = true
            },
            onClose = { googleActive = false },
        )
        return
    }

    val googleErrorText = stringResource(R.string.spotify_google_failed)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = colors.canvas,
        contentColor = colors.primaryText,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            val isWide = maxWidth >= 720.dp
            val containerMaxWidth = if (isWide) 920.dp else 460.dp

            if (isWide) {
                Row(
                    modifier = Modifier
                        .widthIn(max = containerMaxWidth)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = maxHeight)
                        .padding(horizontal = spacing.space6, vertical = spacing.space5),
                    horizontalArrangement = Arrangement.spacedBy(spacing.space6),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LoginBrandHeader(
                        modifier = Modifier.weight(1f),
                        centered = false,
                    )
                    LoginStudioAuthColumn(
                        account = account,
                        accountFacade = accountFacade,
                        googleFailed = googleFailed,
                        googleErrorText = googleErrorText,
                        onGoogle = {
                            googleFailed = false
                            googleActive = true
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .widthIn(max = containerMaxWidth)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = maxHeight)
                        .padding(horizontal = spacing.pageGutter, vertical = spacing.space5),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    LoginBrandHeader(
                        modifier = Modifier.fillMaxWidth(),
                        centered = false,
                    )
                    Spacer(Modifier.height(spacing.space4))
                    LoginStudioAuthColumn(
                        account = account,
                        accountFacade = accountFacade,
                        googleFailed = googleFailed,
                        googleErrorText = googleErrorText,
                        onGoogle = {
                            googleFailed = false
                            googleActive = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun LoginBrandHeader(
    modifier: Modifier = Modifier,
    centered: Boolean,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val align = if (centered) Alignment.CenterHorizontally else Alignment.Start
    val textAlign = if (centered) TextAlign.Center else TextAlign.Start

    Column(
        modifier = modifier,
        horizontalAlignment = align,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.space3),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(LyraShapes.LargeControl)
                    .background(colors.surfaceLow)
                    .border(spacing.hairline, colors.artworkHairline, LyraShapes.LargeControl),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_lyra_preview),
                    contentDescription = stringResource(R.string.lyra_splash_name),
                    modifier = Modifier.size(32.dp),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.lyra_splash_name),
                    style = typography.launchWordmark,
                    color = colors.primaryText,
                )
                Text(
                    text = stringResource(R.string.lyra_splash_tagline).uppercase(),
                    style = typography.studioLabel,
                    color = colors.highlight,
                )
            }
        }

        Spacer(Modifier.height(spacing.space5))

        Text(
            text = stringResource(R.string.lyra_intro),
            style = typography.displayEditorial,
            color = colors.primaryText,
            textAlign = textAlign,
        )
        Spacer(Modifier.height(spacing.space2))
        Text(
            text = stringResource(R.string.lyra_intro_sources),
            style = typography.bodyPrimary,
            color = colors.secondaryText,
            textAlign = textAlign,
        )
    }
}

@Composable
private fun LoginStudioAuthColumn(
    account: AccountUi,
    accountFacade: LyraAccountAndSettingsActions,
    googleFailed: Boolean,
    googleErrorText: String,
    onGoogle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LyraTheme.colors
    val typography = LyraTheme.typography
    val spacing = LyraTheme.spacing
    val focus = LocalFocusManager.current
    val autofill = LocalAutofillManager.current

    var authMethod by rememberSaveable { mutableStateOf(LoginAuthMethod.EMAIL_CODE) }
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    val working = account.working
    val codeLength = account.codeLength

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.primaryText,
        unfocusedTextColor = colors.primaryText,
        disabledTextColor = colors.tertiaryText,
        focusedContainerColor = colors.surfaceLowest,
        unfocusedContainerColor = colors.surfaceLowest,
        disabledContainerColor = colors.surface,
        cursorColor = colors.interactiveAccent,
        focusedBorderColor = colors.interactiveAccent,
        unfocusedBorderColor = colors.hairline,
        disabledBorderColor = colors.hairline,
        focusedLabelColor = colors.interactiveAccent,
        unfocusedLabelColor = colors.secondaryText,
        disabledLabelColor = colors.tertiaryText,
    )

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(spacing.space3),
    ) {
        LyraCard(
            shape = LyraShapes.Card,
            containerColor = colors.surfaceLow,
            borderColor = colors.hairline,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(spacing.space4),
                verticalArrangement = Arrangement.spacedBy(spacing.space3),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                ) {
                    Image(
                        painter = painterResource(LyraIcons.SpotifyLogoRes),
                        contentDescription = null,
                        modifier = Modifier.size(spacing.iconDefault),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.lyra_login_kicker),
                            style = typography.studioLabel,
                            color = colors.secondaryText,
                        )
                        Text(
                            text = stringResource(R.string.lyra_badge_spotify),
                            style = typography.headlineSection,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primaryText,
                        )
                    }
                    LyraBadge(
                        text = stringResource(R.string.login_optional),
                        tone = LyraBadgeTone.Neutral,
                    )
                }

                AnimatedContent(
                    targetState = codeLength,
                    transitionSpec = {
                        fadeIn(LyraMotion.fastSpec()) togetherWith fadeOut(LyraMotion.exitStandardSpec())
                    },
                    label = "loginAuthStep",
                ) { activeCodeLen ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(spacing.space3),
                    ) {
                        if (activeCodeLen != null) {
                            Text(
                                text = account.codeEmail?.let { stringResource(R.string.code_prompt_email, it) }
                                    ?: stringResource(R.string.code_prompt),
                                style = typography.bodyPrimary,
                                color = colors.secondaryText,
                            )
                            OutlinedTextField(
                                value = code,
                                onValueChange = { value ->
                                    code = value.filter { it in '0'..'9' }.take(activeCodeLen)
                                },
                                label = {
                                    Text(
                                        text = stringResource(R.string.code_label),
                                        style = typography.bodySecondary,
                                    )
                                },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        if (code.length == activeCodeLen) {
                                            autofill?.cancel()
                                            focus.clearFocus()
                                            accountFacade.submitSpotifyCode(code)
                                            code = ""
                                        }
                                    },
                                ),
                                singleLine = true,
                                shape = LyraShapes.Control,
                                colors = fieldColors,
                                textStyle = typography.bodyPrimary,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            LyraButton(
                                text = stringResource(R.string.code_confirm),
                                onClick = {
                                    autofill?.cancel()
                                    focus.clearFocus()
                                    accountFacade.submitSpotifyCode(code)
                                    code = ""
                                },
                                enabled = code.length == activeCodeLen && !working,
                                loading = working,
                                modifier = Modifier.fillMaxWidth(),
                                size = LyraButtonSize.Large,
                                style = LyraButtonStyle.Primary,
                            )
                            LyraButton(
                                text = stringResource(R.string.action_cancel),
                                onClick = accountFacade::disconnectSpotify,
                                modifier = Modifier.fillMaxWidth(),
                                size = LyraButtonSize.Medium,
                                style = LyraButtonStyle.Ghost,
                            )
                        } else {
                            val passwordMode = authMethod == LoginAuthMethod.PASSWORD
                            LyraSegmentedRow(
                                options = LoginAuthMethod.entries,
                                selected = authMethod,
                                onSelect = { method ->
                                    authMethod = method
                                    password = ""
                                },
                                labelOf = { method ->
                                    when (method) {
                                        LoginAuthMethod.EMAIL_CODE -> stringResource(R.string.lyra_login_method_code)
                                        LoginAuthMethod.PASSWORD -> stringResource(R.string.lyra_login_method_password)
                                    }
                                },
                                enabled = !working,
                            )

                            OutlinedTextField(
                                value = username,
                                onValueChange = { username = it },
                                label = {
                                    Text(
                                        text = if (passwordMode) {
                                            stringResource(R.string.login_user)
                                        } else {
                                            stringResource(R.string.login_email)
                                        },
                                        style = typography.bodySecondary,
                                    )
                                },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Email,
                                    imeAction = if (passwordMode) ImeAction.Next else ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        if (!passwordMode && !working && username.isNotBlank()) {
                                            autofill?.cancel()
                                            focus.clearFocus()
                                            accountFacade.connectSpotifyEmail(username)
                                        }
                                    },
                                ),
                                enabled = !working,
                                singleLine = true,
                                shape = LyraShapes.Control,
                                colors = fieldColors,
                                textStyle = typography.bodyPrimary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics {
                                        contentType = ContentType.Username + ContentType.EmailAddress
                                    },
                            )

                            if (passwordMode) {
                                OutlinedTextField(
                                    value = password,
                                    onValueChange = { password = it },
                                    label = {
                                        Text(
                                            text = stringResource(R.string.login_password),
                                            style = typography.bodySecondary,
                                        )
                                    },
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Password,
                                        imeAction = ImeAction.Done,
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            if (!working && username.isNotBlank() && password.isNotEmpty()) {
                                                focus.clearFocus()
                                                accountFacade.connectSpotify(username, password)
                                                password = ""
                                            }
                                        },
                                    ),
                                    enabled = !working,
                                    singleLine = true,
                                    shape = LyraShapes.Control,
                                    colors = fieldColors,
                                    textStyle = typography.bodyPrimary,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .semantics { contentType = ContentType.Password },
                                )
                            }

                            LyraButton(
                                text = when {
                                    working -> stringResource(R.string.login_connecting)
                                    passwordMode -> stringResource(R.string.login_with_password)
                                    else -> stringResource(R.string.login_with_code)
                                },
                                onClick = {
                                    if (!passwordMode) autofill?.cancel()
                                    focus.clearFocus()
                                    if (passwordMode) accountFacade.connectSpotify(username, password)
                                    else accountFacade.connectSpotifyEmail(username)
                                    password = ""
                                },
                                enabled = !working && username.isNotBlank() && (!passwordMode || password.isNotEmpty()),
                                loading = working,
                                modifier = Modifier.fillMaxWidth(),
                                size = LyraButtonSize.Large,
                                style = LyraButtonStyle.Primary,
                            )

                            if (working) {
                                LyraButton(
                                    text = stringResource(R.string.action_cancel),
                                    onClick = accountFacade::disconnectSpotify,
                                    modifier = Modifier.fillMaxWidth(),
                                    size = LyraButtonSize.Medium,
                                    style = LyraButtonStyle.Ghost,
                                )
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                                ) {
                                    HorizontalDivider(
                                        modifier = Modifier.weight(1f),
                                        color = colors.hairline,
                                    )
                                    Text(
                                        text = stringResource(R.string.lyra_login_divider_or),
                                        style = typography.studioLabel,
                                        color = colors.tertiaryText,
                                    )
                                    HorizontalDivider(
                                        modifier = Modifier.weight(1f),
                                        color = colors.hairline,
                                    )
                                }

                                LyraButton(
                                    text = stringResource(R.string.login_with_google),
                                    onClick = onGoogle,
                                    enabled = !working,
                                    modifier = Modifier.fillMaxWidth(),
                                    size = LyraButtonSize.Large,
                                    style = LyraButtonStyle.Outlined,
                                    leadingContent = {
                                        Image(
                                            painter = painterResource(R.drawable.ic_google),
                                            contentDescription = null,
                                            modifier = Modifier.size(spacing.iconMedium),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }

                val errorMessage = account.error ?: googleErrorText.takeIf { googleFailed && !working }
                if (errorMessage != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(LyraShapes.Control)
                            .background(colors.errorContainer)
                            .border(spacing.hairline, colors.error.copy(alpha = 0.45f), LyraShapes.Control)
                            .padding(horizontal = spacing.space3, vertical = spacing.space2),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.space2),
                    ) {
                        Icon(
                            imageVector = LyraIcons.Error,
                            contentDescription = null,
                            tint = colors.error,
                            modifier = Modifier.size(spacing.iconMedium),
                        )
                        Text(
                            text = errorMessage,
                            style = typography.bodySecondary,
                            color = colors.error,
                        )
                    }
                }
            }
        }

        if (codeLength == null) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(spacing.space2),
            ) {
                LyraButton(
                    text = stringResource(R.string.continue_without_account),
                    onClick = accountFacade::continueWithoutAccount,
                    enabled = !working,
                    modifier = Modifier.fillMaxWidth(),
                    size = LyraButtonSize.Large,
                    style = LyraButtonStyle.Tonal,
                )
                Text(
                    text = stringResource(R.string.lyra_login_guest_note),
                    style = typography.bodySecondary,
                    color = colors.tertiaryText,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
