package app.paralino.core.ui.settings

import androidx.compose.ui.text.intl.Locale

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.ContentAlpha
import androidx.compose.material.LocalContentAlpha
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.paralino.core.resources.moko.*
import app.paralino.core.models.base.BackendResourceIDs
import app.paralino.core.presentation.settings.SettingsActionItemType
import app.paralino.core.presentation.settings.general.GeneralInfoScreenStateUiEvent
import app.paralino.core.presentation.settings.general.GeneralInfoViewModel
import app.paralino.core.ui.CoreUiState
import app.paralino.core.ui.components.AppButtonState
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.components.FilledButton
import app.paralino.core.ui.components.MainInputField
import app.paralino.core.ui.components.MessageDispatcherEffect
import app.paralino.core.ui.components.SettingsActionItem
import app.paralino.core.ui.theme.ButtonStyle
import dev.icerock.moko.resources.compose.stringResource

@Composable
fun GeneralInfoScreenCore(
    appState: CoreUiState,
    vm: GeneralInfoViewModel,
    paddingValues: PaddingValues,
    onLicencesClick: () -> Unit,
    onShowOnboarding: () -> Unit,
    onShowLegalConsent: () -> Unit = {},
    onContactSupport: () -> Unit,
    // 联系微信可点击行插槽：common 层不引用安卓资源，由平台层注入（默认空，iOS 不受影响）
    contactWechatContent: @Composable () -> Unit = {},
) {
    MessageDispatcherEffect(vm, appState)
    val uiState by vm.uiState.collectAsState()

    val focusManager = LocalFocusManager.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    focusManager.clearFocus()
                }
            )
            .verticalScroll(state = rememberScrollState())
            .padding(paddingValues)
            .padding(horizontal = 20.dp)
            .padding(top = 20.dp, bottom = 60.dp)
    ) {
        // 原作者帮助/邮箱/反馈门户/更新日志/隐私/条款链接全部清除，
        // 只留作者本人联系方式。
        SettingsActionItem(
            name = stringResource(MR.strings.setting_title_contactSupport),
            icon = CoreAppIcons.Email.asPainterResource(),
            tag = (if (Locale.current.language == "zh") "微信 " else "WeChat ") + BackendResourceIDs.supportContact
        ) {
            onContactSupport()
        }
        // 联系项下方：联系微信可点击行（点 JL39023 才弹窗二维码，平台层注入）
        contactWechatContent()
        SettingsActionItem(
            name = stringResource(MR.strings.setting_title_libraries),
            icon = CoreAppIcons.LibraryBooks.asPainterResource(),
            onLongClick = {
                vm.onEvent(GeneralInfoScreenStateUiEvent.ResetNewFeaturesOnboarding)
            }
        ) {
            onLicencesClick()
        }
        SettingsActionItem(
            name = stringResource(MR.strings.setting_title_onboarding),
            icon = CoreAppIcons.Replay.asPainterResource(),
            onLongClick = {
                vm.onEvent(GeneralInfoScreenStateUiEvent.ResetAccountWelcomeOnboarding)
            }
        ) {
            onShowOnboarding()
        }
        SettingsActionItem(
            name = if (Locale.current.language == "zh") "法律告知" else "Legal notice",
            description = if (Locale.current.language == "zh") "重看使用前法律告知" else "Review the legal notice",
            icon = CoreAppIcons.LibraryBooks.asPainterResource(),
        ) {
            onShowLegalConsent()
        }
        SettingsActionItem(
            name = stringResource(MR.strings.setting_title_errorReporting),
            description = stringResource(MR.strings.setting_description_errorReporting),
            icon = CoreAppIcons.Code.asPainterResource(),
            type = SettingsActionItemType.Switch(uiState.isErrorReportingEnabled),
            onClick = { vm.onEvent(GeneralInfoScreenStateUiEvent.ToggleCrashReporting) }
        )

        CompositionLocalProvider(LocalContentAlpha provides ContentAlpha.medium) {
            Text(
                text = uiState.appVersion,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 20.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            vm.onEvent(GeneralInfoScreenStateUiEvent.OnVersionInfoTap)
                        }
                    ),
                style = MaterialTheme.typography.caption,
                textAlign = TextAlign.Center
            )
        }

        AnimatedVisibility(uiState.debugInputText != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 20.dp)
            ) {
                MainInputField(
                    text = uiState.debugInputText ?: "",
                    hint = "Input",
                    hasError = false,
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Done,
                    capitalization = KeyboardCapitalization.None,
                    focusManager = focusManager,
                    onInputChange = { vm.onEvent(GeneralInfoScreenStateUiEvent.OnChangeDebugText(it)) }
                )
                Spacer(modifier = Modifier.size(8.dp))
                FilledButton(
                    style = ButtonStyle.BIG,
                    state = AppButtonState.CONTENT,
                    onClick = { vm.onEvent(GeneralInfoScreenStateUiEvent.OnSubmitDebugText) }
                ) {
                    Text(text = stringResource(MR.strings.button_confirm))
                }
            }
        }
    }
}