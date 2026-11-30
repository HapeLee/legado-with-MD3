package io.legado.app.ui.main.my

import android.Manifest
import android.annotation.SuppressLint
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import io.legado.app.ui.widget.components.coui.appVerticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.filled.Rule
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Source
import androidx.compose.material.icons.filled.Web
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.feature.settings.search.SearchableSetting
import io.legado.app.ui.file.FileManageActivity
import io.legado.app.ui.main.LocalMainPageIndex
import io.legado.app.ui.main.LocalMainPagerTopBarHost
import io.legado.app.ui.main.MainPagerPageChromeEffect
import io.legado.app.ui.theme.adaptiveContentPadding
import io.legado.app.ui.theme.LocalBottomOverlayPadding
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.SplicedColumnGroup
import io.legado.app.ui.widget.components.button.series.SmallPlainButton
import io.legado.app.ui.widget.components.icon.AppIcons
import io.legado.app.ui.widget.components.settingItem.ClickableSettingItem
import io.legado.app.ui.widget.components.settingItem.SwitchSettingItem
import io.legado.app.ui.widget.components.topbar.GlassMediumFlexibleTopAppBar
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import kotlinx.coroutines.flow.collectLatest
import org.koin.androidx.compose.koinViewModel


@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@SuppressLint("InlinedApi") // 仅 API 37+ 缺少权限时才发出该 effect，权限名常量会被内联
@Composable
fun MyRouteScreen(
    viewModel: MyViewModel = koinViewModel(),
    onOpenSettings: () -> Unit,
    onNavigateToChat: () -> Unit,
    onNavigate: (PrefClickEvent) -> Unit,
    onBackClick: (() -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.onIntent(MyIntent.StartWebService)
        } else {
            Toast.makeText(
                context,
                R.string.web_service_local_network_permission_denied,
                Toast.LENGTH_LONG
            ).show()
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.effects.collectLatest { effect ->
            when (effect) {
                MyEffect.RequestLocalNetworkPermission -> localNetworkPermissionLauncher.launch(
                    Manifest.permission.ACCESS_LOCAL_NETWORK
                )
            }
        }
    }
    MyScreen(
        state = uiState,
        onIntent = viewModel::onIntent,
        onOpenSettings = onOpenSettings,
        onNavigateToChat = onNavigateToChat,
        onNavigate = onNavigate,
        onBackClick = onBackClick,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MyScreen(
    state: MyUiState,
    onIntent: (MyIntent) -> Unit,
    onOpenSettings: () -> Unit,
    onNavigateToChat: () -> Unit,
    onNavigate: (PrefClickEvent) -> Unit,
    onBackClick: (() -> Unit)? = null,
) {
    val scrollBehavior = GlassTopAppBarDefaults.defaultScrollBehavior()
    val pagerTopBarHost = LocalMainPagerTopBarHost.current
    val mainPageIndex = LocalMainPageIndex.current
    if (pagerTopBarHost != null) {
        MainPagerPageChromeEffect(
            host = pagerTopBarHost,
            pageIndex = mainPageIndex,
            subtitle = null,
            actions = {},
        )
    }
    AppScaffold(
        modifier = if (pagerTopBarHost != null) {
            Modifier
        } else {
            Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
        },
        contentWindowInsets = if (pagerTopBarHost != null) {
            WindowInsets(0)
        } else {
            WindowInsets.systemBars
                .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
        },
        topBar = {
            if (pagerTopBarHost == null) {
                GlassMediumFlexibleTopAppBar(
                    title = stringResource(R.string.my),
                    navigationIcon = {
                        if (onBackClick != null) {
                            TopBarNavigationButton(onClick = onBackClick)
                        }
                    },
                    actions = {},
                    scrollBehavior = scrollBehavior
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .appVerticalScroll(rememberScrollState())
                .padding(
                    adaptiveContentPadding(
                        top = padding.calculateTopPadding(),
                        bottom = 120.dp.coerceAtLeast(LocalBottomOverlayPadding.current)
                    )
                )
        ) {
            SplicedColumnGroup(
                title = ""
            ) {
                WebServiceSettingBlock(
                    uiState = state,
                    onToggleWebService = {
                        onIntent(MyIntent.ToggleWebService)
                    },
                    onNavigate = onNavigate
                )
                SearchableSetting("my.eink_global_mode") {
                    SwitchSettingItem(
                        title = stringResource(R.string.eink_global_mode_title),
                        description = stringResource(R.string.eink_global_mode_summary),
                        imageVector = AppIcons.leadingOrNull(AppIcons.EInkReader),
                        checked = state.eInkGlobalMode,
                        onCheckedChange = { enabled ->
                            onIntent(MyIntent.SetEInkGlobalMode(enabled))
                        },
                    )
                }
            }

            SplicedColumnGroup(
                title = stringResource(R.string.rule_segment),
            ) {
                ClickableSettingItem(
                    title = stringResource(R.string.book_source_manage),
                    description = stringResource(R.string.book_source_manage_desc),
                    imageVector = AppIcons.leadingOrNull(Icons.Default.Source),
                    onClick = {
                        onNavigate(
                            PrefClickEvent.OpenBookSourceManage
                        )
                    }
                )
                ClickableSettingItem(
                    title = stringResource(R.string.replace_purify),
                    imageVector = AppIcons.leadingOrNull(Icons.Default.FindReplace),
                    onClick = {
                        onNavigate(
                            PrefClickEvent.OpenReplaceRules
                        )
                    }
                )
                ClickableSettingItem(
                    title = stringResource(R.string.txt_toc_rule),
                    imageVector = AppIcons.leadingOrNull(Icons.AutoMirrored.Filled.Rule),
                    onClick = { onNavigate(PrefClickEvent.OpenTxtTocRule) }
                )
                ClickableSettingItem(
                    title = stringResource(R.string.dict_rule),
                    imageVector = AppIcons.leadingOrNull(Icons.AutoMirrored.Filled.LibraryBooks),
                    onClick = { onNavigate(PrefClickEvent.OpenDictRule) }
                )
                ClickableSettingItem(
                    title = stringResource(R.string.highlight_tag_config),
                    imageVector = AppIcons.leadingOrNull(Icons.Default.Sell),
                    onClick = { onNavigate(PrefClickEvent.OpenHighlightTagRule) }
                )
            }

            SplicedColumnGroup(
                title = stringResource(R.string.other)
            ) {
                ClickableSettingItem(
                    title = stringResource(R.string.ai_chat),
                    imageVector = AppIcons.leadingOrNull(Icons.Default.AutoAwesome),
                    onClick = onNavigateToChat
                )
                ClickableSettingItem(
                    title = stringResource(R.string.setting),
                    imageVector = AppIcons.leadingOrNull(Icons.Default.Settings),
                    onClick = {
                        onOpenSettings()
                    }
                )
                ClickableSettingItem(
                    title = stringResource(R.string.bookmark),
                    imageVector = AppIcons.leadingOrNull(Icons.Default.Bookmark),
                    onClick = { onNavigate(PrefClickEvent.OpenAllBookmark) }
                )
                ClickableSettingItem(
                    title = stringResource(R.string.read_record),
                    imageVector = AppIcons.leadingOrNull(Icons.Default.History),
                    onClick = {
                        onNavigate(PrefClickEvent.OpenReadRecord)
                    }
                )
                ClickableSettingItem(
                    title = stringResource(R.string.cache_management),
                    imageVector = AppIcons.leadingOrNull(Icons.Default.Download),
                    onClick = {
                        onNavigate(PrefClickEvent.OpenBookCacheManage)
                    }
                )
                ClickableSettingItem(
                    title = stringResource(R.string.file_manage),
                    imageVector = AppIcons.leadingOrNull(Icons.Default.Folder),
                    onClick = {
                        onNavigate(PrefClickEvent.StartActivity(FileManageActivity::class.java))
                    }
                )
                ClickableSettingItem(
                    title = stringResource(R.string.about),
                    imageVector = AppIcons.leadingOrNull(Icons.Default.Info),
                    onClick = {
                        onNavigate(PrefClickEvent.OpenAbout)
                    }
                )
                ClickableSettingItem(
                    title = stringResource(R.string.exit),
                    imageVector = AppIcons.leadingOrNull(Icons.AutoMirrored.Filled.ExitToApp),
                    onClick = {
                        onNavigate(PrefClickEvent.ExitApp)
                    }
                )
            }
        }
    }
}


@Composable
fun WebServiceSettingBlock(
    uiState: MyUiState,
    onToggleWebService: () -> Unit,
    onNavigate: (PrefClickEvent) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SwitchSettingItem(
            title = stringResource(R.string.web_service),
            description = if (uiState.isWebServiceRun) {
                uiState.webServiceAddress
            } else {
                stringResource(R.string.web_service_desc)
            },
            imageVector = AppIcons.leadingOrNull(Icons.Default.Web),
            checked = uiState.isWebServiceRun,
            onCheckedChange = { onToggleWebService() }
        )

        AnimatedVisibility(
            visible = uiState.isWebServiceRun,
            enter = expandVertically(),
            exit = shrinkVertically()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.End
            ) {
                SmallPlainButton(
                    onClick = {
                        onNavigate(PrefClickEvent.CopyUrl(uiState.webServiceAddress))
                    },
                    icon = Icons.Default.ContentCopy,
                    text = stringResource(R.string.copy_url)
                )

                Spacer(modifier = Modifier.width(12.dp))

                SmallPlainButton(
                    onClick = {
                        onNavigate(PrefClickEvent.OpenUrl(uiState.webServiceAddress))
                    },
                    icon = Icons.Default.OpenInBrowser,
                    text = stringResource(R.string.open_in_browser)
                )
            }
        }
    }
}
