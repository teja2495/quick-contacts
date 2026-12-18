package com.tk.quickcontacts.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import com.tk.quickcontacts.ui.theme.ExpressiveMotion
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.app.ActivityCompat
import com.tk.quickcontacts.Contact
import com.tk.quickcontacts.ContactsViewModel
import com.tk.quickcontacts.R
import com.tk.quickcontacts.actions.GoogleSearchActions
import com.tk.quickcontacts.models.MessagingApp
import com.tk.quickcontacts.ui.components.*
import kotlinx.coroutines.delay

private sealed class NavDestination(val depth: Int) {
    data object Permission : NavDestination(0)
    data object Home : NavDestination(1)
    data object Search : NavDestination(2)
    data object Settings : NavDestination(2)
    data object SettingsPermission : NavDestination(3)
    data object ActionEditor : NavDestination(2)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNavigation(viewModel: ContactsViewModel) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val horizontalSwipeThreshold = with(LocalDensity.current) { 72.dp.toPx() }

    var isSearching by remember { mutableStateOf(false) }
    var isSettingsScreenOpen by remember { mutableStateOf(false) }
    var isPermissionsScreenFromSettingsOpen by remember { mutableStateOf(false) }
    var actionEditorContact by remember { mutableStateOf<Contact?>(null) }
    var actionEditorContactForTransition by remember { mutableStateOf<Contact?>(null) }

    var hasCallPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CALL_PHONE
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    var hasContactsPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CONTACTS
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    var hasCallLogPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CALL_LOG
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    var hasRequestedPermissions by remember { mutableStateOf(false) }
    var isRequestingPermissions by remember { mutableStateOf(false) }
    var hasContinuedFromPermissionScreen by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasDeniedPermissionsAfterFirstRequest by remember { mutableStateOf(false) }
    var hasRequestedPhonePermissionFromSettings by remember { mutableStateOf(false) }
    var hasRequestedCallLogPermissionFromSettings by remember { mutableStateOf(false) }
    var hasRequestedContactsPermissionOnce by remember { mutableStateOf(false) }
    var hasRequestedPhonePermissionOnce by remember { mutableStateOf(false) }
    var hasRequestedCallLogPermissionOnce by remember { mutableStateOf(false) }
    var hasRequestedPhonePermissionFromAction by remember { mutableStateOf(false) }
    var phonePermissionRequestedFromAction by remember { mutableStateOf(false) }
    var callLogPermissionJustDenied by remember { mutableStateOf(false) }
    var phonePermissionJustDenied by remember { mutableStateOf(false) }
    var showPhonePermissionSettingsDialog by remember { mutableStateOf(false) }
    var pendingPhonePermissionAction by remember { mutableStateOf<Pair<String, String>?>(null) }
    fun arePermissionsPermanentlyDenied(): Boolean {
        val activity = context as? Activity ?: return false
        if (!hasRequestedPermissions) return false
        if (isRequestingPermissions) return false
        val contactsPermissionDenied = !hasContactsPermission &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.READ_CONTACTS)
        return contactsPermissionDenied
    }

    fun isCallLogPermissionPermanentlyDenied(): Boolean {
        val activity = context as? Activity ?: return false
        if (callLogPermissionJustDenied && !hasCallLogPermission) return true
        if (!hasRequestedCallLogPermissionFromSettings) return false
        return !hasCallLogPermission &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.READ_CALL_LOG)
    }

    fun isCallPermissionPermanentlyDenied(): Boolean {
        val activity = context as? Activity ?: return false
        if (phonePermissionJustDenied && !hasCallPermission) return true
        if (!hasRequestedPhonePermissionFromSettings) return false
        return !hasCallPermission &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CALL_PHONE)
    }

    fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
        context.startActivity(intent)
    }

    fun isPermissionRequestBlocked(permission: String, hasRequestedOnce: Boolean): Boolean {
        val activity = context as? Activity ?: return false
        if (!hasRequestedOnce) return false
        return !ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
    }

    fun launchExternalSearch(urlBase: String, query: String, packageName: String? = null) {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return
        val encodedQuery = Uri.encode(trimmedQuery)
        val searchUri = Uri.parse("$urlBase$encodedQuery")
        val baseIntent = Intent(Intent.ACTION_VIEW, searchUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (packageName.isNullOrBlank()) {
            context.startActivity(baseIntent)
            return
        }
        try {
            context.startActivity(
                baseIntent.apply {
                    setPackage(packageName)
                }
            )
        } catch (_: ActivityNotFoundException) {
            context.startActivity(Intent(Intent.ACTION_VIEW, searchUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }

    val callLogPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasCallLogPermission = isGranted
        hasRequestedCallLogPermissionOnce = true
        hasRequestedPermissions = true
        isRequestingPermissions = false
        if (!hasContactsPermission) {
            hasDeniedPermissionsAfterFirstRequest = true
        }
        if (isGranted) {
            viewModel.enableRecentCallsVisibility()
        }
    }

    val callLogPermissionFromSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasCallLogPermission = isGranted
        hasRequestedCallLogPermissionFromSettings = true
        val isRecentCallsVisible = viewModel.isRecentCallsVisible.value
        if (isGranted && !isRecentCallsVisible) {
            viewModel.toggleRecentCallsVisibility()
            callLogPermissionJustDenied = false
        } else if (!isGranted) {
            callLogPermissionJustDenied = true
        }
    }

    val phoneOnlyLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasCallPermission = isGranted
        hasRequestedPhonePermissionOnce = true
        if (!isGranted) {
            pendingPhonePermissionAction = null
            val activity = context as? Activity
            val canShowSystemPermissionDialog = activity?.let {
                ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CALL_PHONE)
            } ?: true
            if (!canShowSystemPermissionDialog) {
                if (phonePermissionRequestedFromAction) {
                    showPhonePermissionSettingsDialog = true
                } else {
                    openAppSettings()
                }
            }
        }
        phonePermissionRequestedFromAction = false
    }

    val phonePermissionFromSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasCallPermission = isGranted
        hasRequestedPhonePermissionFromSettings = true
        val isDirectDialEnabled = viewModel.isDirectDialEnabled.value
        if (isGranted && !isDirectDialEnabled) {
            viewModel.toggleDirectDial()
            phonePermissionJustDenied = false
        } else if (!isGranted) {
            phonePermissionJustDenied = true
        }
    }

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasContactsPermission = isGranted
        hasRequestedContactsPermissionOnce = true
        hasRequestedPermissions = true
        isRequestingPermissions = false
        if (!isGranted) {
            hasDeniedPermissionsAfterFirstRequest = true
        }
    }

    val selectedContacts by viewModel.selectedContacts.collectAsState()
    val recentCalls by viewModel.recentCalls.collectAsState()
    val filteredSelectedContacts by viewModel.filteredSelectedContacts.collectAsState()
    val allRecentCalls by viewModel.allRecentCalls.collectAsState()
    val searchResults by viewModel.searchResults.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val customActionPreferences by viewModel.customActionPreferences.collectAsState()
    val isRecentCallsVisible by viewModel.isRecentCallsVisible.collectAsState()
    val recentCallsCount by viewModel.recentCallsCount.collectAsState()
    val defaultMessagingApp by viewModel.defaultMessagingApp.collectAsState()
    val availableMessagingApps by viewModel.availableMessagingApps.collectAsState()
    val availableActions by viewModel.availableActions.collectAsState()
    val hasSeenCallWarning by viewModel.hasSeenCallWarning.collectAsState()
    val callActivityMap by viewModel.callActivityMap.collectAsState()
    val phonePermissionRequiredForActions = remember {
        setOf(
            QuickContactAction.WHATSAPP_VOICE_CALL,
            QuickContactAction.WHATSAPP_VIDEO_CALL,
            QuickContactAction.TELEGRAM_VOICE_CALL,
            QuickContactAction.TELEGRAM_VIDEO_CALL,
            QuickContactAction.SIGNAL_VOICE_CALL,
            QuickContactAction.SIGNAL_VIDEO_CALL
        )
    }

    fun executeActionWithPermissionGuard(action: String, phoneNumber: String) {
        if (!hasCallPermission && phonePermissionRequiredForActions.contains(action)) {
            val activity = context as? Activity
            val canShowSystemPermissionDialog = activity?.let {
                ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CALL_PHONE)
            } ?: true
            if (hasRequestedPhonePermissionFromAction && !canShowSystemPermissionDialog) {
                pendingPhonePermissionAction = null
                showPhonePermissionSettingsDialog = true
                return
            }
            pendingPhonePermissionAction = action to phoneNumber
            hasRequestedPhonePermissionFromAction = true
            phonePermissionRequestedFromAction = true
            phoneOnlyLauncher.launch(Manifest.permission.CALL_PHONE)
            return
        }
        viewModel.executeAction(context, action, phoneNumber)
    }
    fun resolvedActionsFor(contact: Contact): ResolvedQuickContactActions {
        return resolveQuickContactActions(
            customActionPreferences[contact.id],
            defaultMessagingApp
        )
    }

    var editMode by remember { mutableStateOf(false) }
    var isRecentCallsExpanded by remember { mutableStateOf(false) }
    var showEditBanner by remember { mutableStateOf(false) }
    var showRecentCallsHint by remember { mutableStateOf(false) }

    val focusRequester = remember { FocusRequester() }

    fun openSearch() {
        isSearching = true
        viewModel.updateSearchQuery("")
    }

    fun closeSearch() {
        keyboardController?.hide()
        focusManager.clearFocus()
        viewModel.updateSearchQuery("")
        isSearching = false
    }

    val currentDestination = when {
        !hasContactsPermission || isRequestingPermissions -> NavDestination.Permission
        !hasContinuedFromPermissionScreen -> NavDestination.Permission
        actionEditorContact != null -> NavDestination.ActionEditor
        isPermissionsScreenFromSettingsOpen -> NavDestination.SettingsPermission
        isSettingsScreenOpen -> NavDestination.Settings
        isSearching -> NavDestination.Search
        else -> NavDestination.Home
    }

    BackHandler(enabled = isSearching || isSettingsScreenOpen || isPermissionsScreenFromSettingsOpen || actionEditorContact != null) {
        when {
            actionEditorContact != null -> actionEditorContact = null
            isSearching -> closeSearch()
            isPermissionsScreenFromSettingsOpen -> isPermissionsScreenFromSettingsOpen = false
            isSettingsScreenOpen -> isSettingsScreenOpen = false
        }
    }

    BackHandler(enabled = isRecentCallsExpanded) {
        isRecentCallsExpanded = false
    }

    BackHandler(enabled = editMode && !isSearching && !isSettingsScreenOpen && !isPermissionsScreenFromSettingsOpen && actionEditorContact == null) {
        editMode = false
    }

    LaunchedEffect(hasCallLogPermission, isRecentCallsVisible) {
        if (isRecentCallsVisible && hasCallLogPermission) {
            viewModel.loadRecentCalls(context)
            // Prefetch the full list so expanding never waits on (or swaps in) data mid-animation.
            viewModel.loadAllRecentCalls(context)
        }
    }

    val quickListKey = remember(selectedContacts) {
        selectedContacts.mapTo(HashSet()) { "${it.id}|${it.phoneNumber}" }
    }
    LaunchedEffect(quickListKey, hasCallLogPermission) {
        if (selectedContacts.isNotEmpty() && hasCallLogPermission) {
            viewModel.loadCallActivityForQuickList(context)
        }
    }

    LaunchedEffect(hasContactsPermission) {
        if (hasContactsPermission) {
            viewModel.checkAndLoadFavoriteContactsOnFirstLaunch(context)
        } else {
            hasContinuedFromPermissionScreen = false
        }
    }

    LaunchedEffect(hasCallPermission) {
        if (hasCallPermission) {
            pendingPhonePermissionAction?.let { (action, phoneNumber) ->
                viewModel.executeAction(context, action, phoneNumber)
                pendingPhonePermissionAction = null
            }
        }
    }

    LaunchedEffect(actionEditorContact) {
        if (actionEditorContact != null) {
            actionEditorContactForTransition = actionEditorContact
        } else {
            delay(350)
            actionEditorContactForTransition = null
        }
    }

    LaunchedEffect(isSearching) {
        if (isSearching) {
            focusRequester.requestFocus()
            keyboardController?.show()
            viewModel.refreshAllContactsFromPhone(context)
        }
    }

    LaunchedEffect(isSearching, isSettingsScreenOpen) {
        if (isSearching || isSettingsScreenOpen) {
            editMode = false
            actionEditorContact = null
        }
    }

    LaunchedEffect(isSearching, isSettingsScreenOpen, isRecentCallsExpanded, selectedContacts) {
        val onQuickListScreen = !isSearching && !isSettingsScreenOpen && !isRecentCallsExpanded && selectedContacts.isNotEmpty()
        if (onQuickListScreen && !viewModel.hasShownEditHint()) {
            showEditBanner = true
        }
    }

    LaunchedEffect(isRecentCallsExpanded) {
        if (isRecentCallsExpanded && !viewModel.hasShownRecentCallsHint()) {
            showRecentCallsHint = true
        }
    }

    fun refreshPermissionStates() {
        val newCallPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        val newContactsPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED

        val newCallLogPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALL_LOG
        ) == PackageManager.PERMISSION_GRANTED

        if (newCallLogPermission && !hasCallLogPermission) {
            callLogPermissionJustDenied = false
        }
        if (newCallPermission && !hasCallPermission) {
            phonePermissionJustDenied = false
        }

        hasCallPermission = newCallPermission
        hasContactsPermission = newContactsPermission
        hasCallLogPermission = newCallLogPermission
    }

    LaunchedEffect(Unit) {
        refreshPermissionStates()
    }

    // Permissions can only change while we're backgrounded (system settings) or via the
    // launchers above, so re-check on resume instead of polling every second.
    LifecycleResumeEffect(Unit) {
        refreshPermissionStates()
        onPauseOrDispose { }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    if (currentDestination == NavDestination.Permission) {
                        Box(modifier = Modifier.fillMaxWidth())
                    } else {
                        Text(
                            text = when {
                                actionEditorContact != null -> "Change Actions for ${actionEditorContact?.name.orEmpty()}"
                                isSearching -> stringResource(R.string.title_search)
                                isPermissionsScreenFromSettingsOpen -> stringResource(R.string.title_permissions_required)
                                isSettingsScreenOpen -> stringResource(R.string.title_settings)
                                else -> stringResource(R.string.title_quick_contacts)
                            },
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                },
                navigationIcon = {
                    if (isSearching || isSettingsScreenOpen || isPermissionsScreenFromSettingsOpen || actionEditorContact != null) {
                        IconButton(
                            onClick = {
                                when {
                                    actionEditorContact != null -> actionEditorContact = null
                                    isSearching -> closeSearch()
                                    isPermissionsScreenFromSettingsOpen -> isPermissionsScreenFromSettingsOpen = false
                                    isSettingsScreenOpen -> isSettingsScreenOpen = false
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back)
                            )
                        }
                    }
                },
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AnimatedContent(
                targetState = currentDestination,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    val homeToSearch = initialState == NavDestination.Home && targetState == NavDestination.Search
                    if (homeToSearch) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        val goingBack = targetState.depth < initialState.depth
                        val slideIn = slideInHorizontally(
                            initialOffsetX = { if (goingBack) -it else it },
                            animationSpec = ExpressiveMotion.defaultSpatialNoBounce()
                        )
                        val slideOut = slideOutHorizontally(
                            targetOffsetX = { if (goingBack) it else -it },
                            animationSpec = ExpressiveMotion.defaultSpatialNoBounce()
                        )
                        slideIn togetherWith slideOut
                    }
                },
                label = "nav"
            ) { destination ->
                when (destination) {
                    NavDestination.Permission -> PermissionRequestScreen(
                        hasCallPermission = hasCallPermission,
                        hasContactsPermission = hasContactsPermission,
                        hasCallLogPermission = hasCallLogPermission,
                        onRequestContactsPermission = {
                            if (isPermissionRequestBlocked(Manifest.permission.READ_CONTACTS, hasRequestedContactsPermissionOnce)) {
                                openAppSettings()
                            } else {
                                isRequestingPermissions = true
                                contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                            }
                        },
                        onRequestPhonePermission = {
                            if (
                                isCallPermissionPermanentlyDenied() ||
                                isPermissionRequestBlocked(Manifest.permission.CALL_PHONE, hasRequestedPhonePermissionOnce)
                            ) {
                                openAppSettings()
                            } else {
                                phonePermissionRequestedFromAction = false
                                phoneOnlyLauncher.launch(Manifest.permission.CALL_PHONE)
                            }
                        },
                        onRequestCallLogPermission = {
                            if (
                                isCallLogPermissionPermanentlyDenied() ||
                                isPermissionRequestBlocked(Manifest.permission.READ_CALL_LOG, hasRequestedCallLogPermissionOnce)
                            ) {
                                openAppSettings()
                            } else {
                                callLogPermissionLauncher.launch(Manifest.permission.READ_CALL_LOG)
                            }
                        },
                        onContinue = { hasContinuedFromPermissionScreen = true }
                    )

                    NavDestination.ActionEditor -> {
                        (actionEditorContact ?: actionEditorContactForTransition)?.let { selectedContact ->
                            QuickContactActionEditorScreen(
                                contact = selectedContact,
                                customActions = customActionPreferences[selectedContact.id],
                                defaultMessagingApp = defaultMessagingApp,
                                availableMessagingApps = availableMessagingApps,
                                availableActions = availableActions,
                                selectedContacts = selectedContacts,
                                hasSeenCallWarning = hasSeenCallWarning,
                                onExecuteAction = { executionContext, action, phoneNumber ->
                                    executeActionWithPermissionGuard(action, phoneNumber)
                                },
                                onUpdateContactNumber = { contactToUpdate, selectedNumber ->
                                    viewModel.updateContactNumber(contactToUpdate, selectedNumber)
                                },
                                onActionUpdated = { updatedActions ->
                                    viewModel.setCustomActions(selectedContact.id, updatedActions)
                                }
                            )
                        }
                    }

                    NavDestination.Settings -> SettingsScreen(
                        viewModel = viewModel,
                        onBackClick = { isSettingsScreenOpen = false },
                        onOpenPermissions = { isPermissionsScreenFromSettingsOpen = true },
                        hasCallLogPermission = hasCallLogPermission,
                        onRequestCallLogPermission = {
                            callLogPermissionFromSettingsLauncher.launch(Manifest.permission.READ_CALL_LOG)
                        },
                        isCallLogPermissionPermanentlyDenied = isCallLogPermissionPermanentlyDenied(),
                        hasCallPermission = hasCallPermission,
                        onRequestCallPermission = {
                            phonePermissionFromSettingsLauncher.launch(Manifest.permission.CALL_PHONE)
                        },
                        isCallPermissionPermanentlyDenied = isCallPermissionPermanentlyDenied(),
                        onOpenAppSettings = { openAppSettings() },
                        onRequestWhatsAppNotificationAccess = {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }
                    )

                    NavDestination.SettingsPermission -> PermissionRequestScreen(
                        hasCallPermission = hasCallPermission,
                        hasContactsPermission = hasContactsPermission,
                        hasCallLogPermission = hasCallLogPermission,
                        onRequestContactsPermission = {
                            if (isPermissionRequestBlocked(Manifest.permission.READ_CONTACTS, hasRequestedContactsPermissionOnce)) {
                                openAppSettings()
                            } else {
                                contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                            }
                        },
                        onRequestPhonePermission = {
                            if (
                                isCallPermissionPermanentlyDenied() ||
                                isPermissionRequestBlocked(Manifest.permission.CALL_PHONE, hasRequestedPhonePermissionOnce)
                            ) {
                                openAppSettings()
                            } else {
                                phonePermissionFromSettingsLauncher.launch(Manifest.permission.CALL_PHONE)
                            }
                        },
                        onRequestCallLogPermission = {
                            if (
                                isCallLogPermissionPermanentlyDenied() ||
                                isPermissionRequestBlocked(Manifest.permission.READ_CALL_LOG, hasRequestedCallLogPermissionOnce)
                            ) {
                                openAppSettings()
                            } else {
                                callLogPermissionFromSettingsLauncher.launch(Manifest.permission.READ_CALL_LOG)
                            }
                        },
                        onContinue = {},
                        showContinueButton = false,
                        isFromSettings = true
                    )

                    NavDestination.Search -> run {
                        var horizontalDragAmount by remember { mutableFloatStateOf(0f) }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(horizontalSwipeThreshold) {
                                    detectHorizontalDragGestures(
                                        onDragStart = { horizontalDragAmount = 0f },
                                        onHorizontalDrag = { _, dragAmount ->
                                            horizontalDragAmount += dragAmount
                                        },
                                        onDragEnd = {
                                            if (horizontalDragAmount >= horizontalSwipeThreshold) {
                                                closeSearch()
                                            }
                                        },
                                        onDragCancel = { horizontalDragAmount = 0f }
                                    )
                                }
                        ) {
                            SearchResultsContent(
                                viewModel = viewModel,
                                searchQuery = searchQuery,
                                searchResults = searchResults,
                                selectedContacts = selectedContacts,
                                defaultMessagingApp = defaultMessagingApp,
                                modifier = Modifier.weight(1f),
                                availableMessagingApps = availableMessagingApps,
                                availableActions = availableActions,
                                onExecuteAction = { ctx, action, phoneNumber ->
                                    executeActionWithPermissionGuard(action, phoneNumber)
                                },
                                onSearchOnGoogle = { query ->
                                    GoogleSearchActions.openGoogleSearch(
                                        context = context,
                                        query = "${query.trim()} phone number?"
                                    )
                                },
                                onSearchInGoogleMaps = { query ->
                                    launchExternalSearch(
                                        urlBase = "https://maps.google.com/?q=",
                                        query = query,
                                        packageName = "com.google.android.apps.maps"
                                    )
                                }
                            )
                        SearchBar(
                            query = searchQuery,
                            onQueryChange = viewModel::updateSearchQuery,
                            focusRequester = focusRequester,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 6.dp)
                                .imePadding()
                        )
                        }
                    }

                    NavDestination.Home -> {
                        var horizontalDragAmount by remember { mutableFloatStateOf(0f) }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(horizontalSwipeThreshold) {
                                    detectHorizontalDragGestures(
                                        onDragStart = { horizontalDragAmount = 0f },
                                        onHorizontalDrag = { _, dragAmount ->
                                            horizontalDragAmount += dragAmount
                                        },
                                        onDragEnd = {
                                            if (horizontalDragAmount <= -horizontalSwipeThreshold) {
                                                openSearch()
                                            }
                                        },
                                        onDragCancel = { horizontalDragAmount = 0f }
                                    )
                                }
                        ) {
                        Column(modifier = Modifier.weight(1f)) {
                            if (isRecentCallsVisible && hasCallLogPermission) {
                                RecentCallsSection(
                                    recentCalls = recentCalls,
                                    expandedRecentCalls = allRecentCalls,
                                    collapsedCount = recentCallsCount,
                                    onContactClick = { contact ->
                                        viewModel.makePhoneCall(context, contact.phoneNumber)
                                    },
                                    onWhatsAppClick = { contact ->
                                        viewModel.openWhatsAppVoiceCall(context, contact.phoneNumber)
                                    },
                                    onContactImageClick = { contact ->
                                        viewModel.openContactInContactsApp(context, contact)
                                    },
                                    isExpanded = isRecentCallsExpanded,
                                    onExpandedChange = { expanded ->
                                        isRecentCallsExpanded = expanded
                                        if (expanded) {
                                            editMode = false
                                        }
                                    },
                                    defaultMessagingApp = defaultMessagingApp,
                                    selectedContacts = selectedContacts,
                                    availableMessagingApps = availableMessagingApps,
                                    availableActions = availableActions,
                                    onExecuteAction = { ctx, action, phoneNumber ->
                                        executeActionWithPermissionGuard(action, phoneNumber)
                                    },
                                    onAddToQuickList = { contact ->
                                        viewModel.addContact(contact)
                                    },
                                    onRemoveFromQuickList = { contact ->
                                        viewModel.removeContact(contact)
                                    },
                                    showRecentCallsHint = showRecentCallsHint,
                                    onDismissRecentCallsHint = {
                                        showRecentCallsHint = false
                                        viewModel.markRecentCallsHintShown()
                                    },
                                    getLastShownPhoneNumber = viewModel::getLastShownPhoneNumber,
                                    setLastShownPhoneNumber = viewModel::setLastShownPhoneNumber
                                )
                            }

                            AnimatedVisibility(
                                visible = !isRecentCallsExpanded || !isRecentCallsVisible,
                                enter = fadeIn(ExpressiveMotion.defaultEffects()) +
                                    expandVertically(ExpressiveMotion.defaultSpatialNoBounce(), expandFrom = Alignment.Top),
                                exit = fadeOut(ExpressiveMotion.fastEffects()) +
                                    shrinkVertically(ExpressiveMotion.defaultSpatialNoBounce(), shrinkTowards = Alignment.Top),
                                label = "quick_list_visibility"
                            ) {
                            Column {
                            if (selectedContacts.isEmpty()) {
                                EmptyContactsScreen()
                            } else {
                                    Column {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 24.dp, end = 20.dp, top = 12.dp, bottom = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = stringResource(R.string.title_quick_list),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary
                                            )

                                            val buttonContainer by animateColorAsState(
                                                targetValue = if (editMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                                                animationSpec = ExpressiveMotion.defaultEffects(),
                                                label = "edit_button_container"
                                            )
                                            val buttonContent by animateColorAsState(
                                                targetValue = if (editMode) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
                                                animationSpec = ExpressiveMotion.defaultEffects(),
                                                label = "edit_button_content"
                                            )
                                            Button(
                                                onClick = { editMode = !editMode },
                                                contentPadding = PaddingValues(horizontal = 16.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = buttonContainer,
                                                    contentColor = buttonContent
                                                ),
                                                modifier = Modifier.height(32.dp)
                                            ) {
                                                AnimatedContent(
                                                    targetState = editMode,
                                                    transitionSpec = {
                                                        (fadeIn(ExpressiveMotion.defaultEffects()) +
                                                            slideInVertically(ExpressiveMotion.fastSpatial()) { it / 2 }) togetherWith
                                                            (fadeOut(ExpressiveMotion.fastEffects()) +
                                                                slideOutVertically(ExpressiveMotion.fastSpatial()) { -it / 2 }) using
                                                            SizeTransform(clip = false) { _, _ -> ExpressiveMotion.defaultSpatialNoBounce() }
                                                    },
                                                    label = "edit_button_label"
                                                ) { editing ->
                                                    Text(
                                                        text = if (editing) stringResource(R.string.action_done) else stringResource(R.string.action_edit),
                                                        style = MaterialTheme.typography.labelLarge
                                                    )
                                                }
                                            }
                                        }

                                        AnimatedVisibility(
                                            visible = editMode,
                                            enter = fadeIn(ExpressiveMotion.defaultEffects()) +
                                                expandVertically(ExpressiveMotion.defaultSpatialNoBounce(), expandFrom = Alignment.Top),
                                            exit = fadeOut(ExpressiveMotion.fastEffects()) +
                                                shrinkVertically(ExpressiveMotion.defaultSpatialNoBounce(), shrinkTowards = Alignment.Top),
                                            label = "edit_hint"
                                        ) {
                                            Text(
                                                text = stringResource(R.string.edit_hint),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)
                                            )
                                        }

                                        if (showEditBanner) {
                                            Card(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 24.dp, vertical = 8.dp),
                                                colors = CardDefaults.cardColors(
                                                    containerColor = MaterialTheme.colorScheme.primaryContainer
                                                ),
                                                shape = MaterialTheme.shapes.extraLarge,
                                                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(16.dp),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.edit_instruction),
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                        modifier = Modifier.weight(1f)
                                                    )

                                                    IconButton(
                                                        onClick = {
                                                            showEditBanner = false
                                                            viewModel.markEditHintShown()
                                                        },
                                                        modifier = Modifier.size(24.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Close,
                                                            contentDescription = stringResource(R.string.cd_close),
                                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                            modifier = Modifier.size(20.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    ContactList(
                                        contacts = filteredSelectedContacts,
                                        onContactClick = { contact ->
                                            val resolvedActions = resolvedActionsFor(contact)
                                            if (resolvedActions.cardTapAction != QuickContactAction.NONE) {
                                                executeActionWithPermissionGuard(resolvedActions.cardTapAction, contact.phoneNumber)
                                            }
                                        },
                                        editMode = editMode,
                                        onDeleteContact = { contact ->
                                            viewModel.removeContact(contact)
                                        },
                                        onMove = { from, to ->
                                            viewModel.moveContact(from, to)
                                        },
                                        onWhatsAppClick = { contact ->
                                            val resolvedActions = resolvedActionsFor(contact)
                                            if (resolvedActions.firstButtonTapAction != QuickContactAction.NONE) {
                                                executeActionWithPermissionGuard(resolvedActions.firstButtonTapAction, contact.phoneNumber)
                                            }
                                        },
                                        onContactImageClick = { contact ->
                                            viewModel.openContactInContactsApp(context, contact)
                                        },
                                        onLongClick = { },
                                        onOpenActionEditor = { contact ->
                                            actionEditorContact = contact
                                        },
                                        customActionPreferences = customActionPreferences,
                                        defaultMessagingApp = defaultMessagingApp,
                                        availableMessagingApps = availableMessagingApps,
                                        availableActions = availableActions,
                                        selectedContacts = selectedContacts,
                                        onExecuteAction = { ctx, action, phoneNumber ->
                                            executeActionWithPermissionGuard(action, phoneNumber)
                                        },
                                        onUpdateContactNumber = { contact, selectedNumber ->
                                            viewModel.updateContactNumber(contact, selectedNumber)
                                        },
                                        hasSeenCallWarning = hasSeenCallWarning,
                                        onMarkCallWarningSeen = { viewModel.markCallWarningSeen() },
                                        onEditContactName = { contact, newName ->
                                            viewModel.updateContactName(contact, newName)
                                        },
                                        callActivityMap = callActivityMap
                                    )
                            }
                            }
                            }
                        }

                        FakeSearchBar(
                            onClick = {
                                openSearch()
                            },
                            onSettingsClick = { isSettingsScreenOpen = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 16.dp)
                                .imePadding()
                        )
                        }
                    }
                }
            }
        }
        if (showPhonePermissionSettingsDialog) {
            AlertDialog(
                onDismissRequest = { showPhonePermissionSettingsDialog = false },
                title = {
                    Text(
                        text = "Phone permission needed",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        text = "Phone permission is needed for this to work.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                dismissButton = {
                    TextButton(onClick = { showPhonePermissionSettingsDialog = false }) {
                        Text("Close")
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showPhonePermissionSettingsDialog = false
                            openAppSettings()
                        }
                    ) {
                        Text("Open Settings")
                    }
                }
            )
        }
    }
}
