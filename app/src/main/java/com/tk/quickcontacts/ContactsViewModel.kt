package com.tk.quickcontacts

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tk.quickcontacts.models.CustomActions
import com.tk.quickcontacts.models.MessagingApp
import com.tk.quickcontacts.models.RecentCallsCount
import com.tk.quickcontacts.repository.PreferencesRepository
import com.tk.quickcontacts.ui.components.QuickContactActionSlot
import com.tk.quickcontacts.ui.components.resolveQuickContactActions
import com.tk.quickcontacts.services.ContactService
import com.tk.quickcontacts.services.MessagingService
import com.tk.quickcontacts.services.PhoneService
import com.tk.quickcontacts.utils.ContactUtils
import com.tk.quickcontacts.utils.ContactActionAvailability
import com.tk.quickcontacts.utils.PhoneNumberUtils
import com.tk.quickcontacts.utils.Mocks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted

class ContactsViewModel(application: Application) : AndroidViewModel(application) {
    companion object {
        private val NUMBER_LIKE_REGEX = Regex("^[\\d\\s+\\-()]+$")

        internal fun shouldPublishSearchResults(
            requestId: Long,
            latestRequestId: Long,
            requestQuery: String,
            currentQuery: String
        ): Boolean = requestId == latestRequestId && requestQuery == currentQuery

        internal fun applyPhoneQueryFallback(
            query: String,
            isPhoneNumberQuery: Boolean,
            baseResults: List<Contact>
        ): List<Contact> {
            if (!isPhoneNumberQuery || baseResults.isNotEmpty()) {
                return baseResults
            }

            val normalizedQuery = query.trim()
            val formattedName = PhoneNumberUtils.formatPhoneNumber(query)
            val dummyContact = Contact(
                id = "search_number_${normalizedQuery}",
                name = formattedName,
                phoneNumber = query,
                phoneNumbers = listOf(query),
                photo = null,
                photoUri = null,
                callType = null
            )
            return listOf(dummyContact)
        }
    }

    // Services
    private val preferencesRepository = PreferencesRepository(application)
    private val contactService = ContactService()
    private val messagingService = MessagingService()
    private val phoneService = PhoneService()
    
    // State flows
    private val _selectedContacts = MutableStateFlow<List<Contact>>(emptyList())
    val selectedContacts: StateFlow<List<Contact>> = _selectedContacts.asStateFlow()

    private val _recentCalls = MutableStateFlow<List<Contact>>(emptyList())
    val recentCalls: StateFlow<List<Contact>> = _recentCalls.asStateFlow()
    
    // New state flow for cached recent calls
    private val _cachedRecentCalls = MutableStateFlow<List<Contact>>(emptyList())
    val cachedRecentCalls: StateFlow<List<Contact>> = _cachedRecentCalls.asStateFlow()
    
    // New state flow for cached all recent calls
    private val _cachedAllRecentCalls = MutableStateFlow<List<Contact>>(emptyList())
    val cachedAllRecentCalls: StateFlow<List<Contact>> = _cachedAllRecentCalls.asStateFlow()
    
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()
    
    private val _filteredSelectedContacts = MutableStateFlow<List<Contact>>(emptyList())
    val filteredSelectedContacts: StateFlow<List<Contact>> = _filteredSelectedContacts.asStateFlow()
    
    private val _filteredRecentCalls = MutableStateFlow<List<Contact>>(emptyList())
    val filteredRecentCalls: StateFlow<List<Contact>> = _filteredRecentCalls.asStateFlow()
    
    private val _allRecentCalls = MutableStateFlow<List<Contact>>(emptyList())
    val allRecentCalls: StateFlow<List<Contact>> = _allRecentCalls.asStateFlow()
    
    private val _isLoadingRecentCalls = MutableStateFlow(false)
    val isLoadingRecentCalls: StateFlow<Boolean> = _isLoadingRecentCalls.asStateFlow()
    
    private val _searchResults = MutableStateFlow<List<Contact>>(emptyList())
    val searchResults: StateFlow<List<Contact>> = _searchResults.asStateFlow()

    private val _allContacts = MutableStateFlow<List<Contact>>(emptyList())
    val allContacts: StateFlow<List<Contact>> = _allContacts.asStateFlow()

    // Action preferences
    private val _actionPreferences = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val actionPreferences: StateFlow<Map<String, Boolean>> = _actionPreferences.asStateFlow()

    // Custom action preferences
    private val _customActionPreferences = MutableStateFlow<Map<String, CustomActions>>(emptyMap())
    val customActionPreferences: StateFlow<Map<String, CustomActions>> = _customActionPreferences.asStateFlow()

    private val _searchActionPreferences = MutableStateFlow<Map<String, CustomActions>>(emptyMap())
    val searchActionPreferences: StateFlow<Map<String, CustomActions>> = _searchActionPreferences.asStateFlow()

    // Settings preferences
    private val _isRecentCallsVisible = MutableStateFlow(true)
    val isRecentCallsVisible: StateFlow<Boolean> = _isRecentCallsVisible.asStateFlow()

    private val _recentCallsCount = MutableStateFlow(RecentCallsCount.DEFAULT)
    val recentCallsCount: StateFlow<Int> = _recentCallsCount.asStateFlow()

    private val _isWhatsAppRecentCallsEnabled = MutableStateFlow(false)
    val isWhatsAppRecentCallsEnabled: StateFlow<Boolean> = _isWhatsAppRecentCallsEnabled.asStateFlow()
    
    private val _defaultMessagingApp = MutableStateFlow(MessagingApp.WHATSAPP)
    val defaultMessagingApp: StateFlow<MessagingApp> = _defaultMessagingApp.asStateFlow()
    
    private val _availableMessagingApps = MutableStateFlow<Set<MessagingApp>>(emptySet())
    val availableMessagingApps: StateFlow<Set<MessagingApp>> = _availableMessagingApps.asStateFlow()

    private val _availableActions = MutableStateFlow<Set<String>>(emptySet())
    val availableActions: StateFlow<Set<String>> = _availableActions.asStateFlow()

    private val _isDirectDialEnabled = MutableStateFlow(true)
    val isDirectDialEnabled: StateFlow<Boolean> = _isDirectDialEnabled.asStateFlow()
    
    // Call activity data for quick list contacts
    private val _callActivityMap = MutableStateFlow<Map<String, Contact>>(emptyMap())
    val callActivityMap: StateFlow<Map<String, Contact>> = _callActivityMap.asStateFlow()
    
    // Backward compatibility
    val useWhatsAppAsDefault: StateFlow<Boolean> = _defaultMessagingApp.map { it == MessagingApp.WHATSAPP }
        .stateIn(
            scope = CoroutineScope(Dispatchers.Main),
            started = SharingStarted.Eagerly,
            initialValue = true
        )

    private val _isFirstTimeLaunch = MutableStateFlow(preferencesRepository.isFirstTimeLaunch())
    val isFirstTimeLaunch: StateFlow<Boolean> = _isFirstTimeLaunch.asStateFlow()

    // Call warning state
    private val _hasSeenCallWarning = MutableStateFlow(preferencesRepository.hasSeenCallWarning())
    val hasSeenCallWarning: StateFlow<Boolean> = _hasSeenCallWarning.asStateFlow()

    fun checkCallWarningSeen() {
        _hasSeenCallWarning.value = preferencesRepository.hasSeenCallWarning()
    }

    fun markCallWarningSeen() {
        preferencesRepository.markCallWarningSeen()
        _hasSeenCallWarning.value = true
    }

    // Search debouncing
    private var searchJob: Job? = null
    private val searchDebounceDelay = 120L // in-memory index, keep typing responsive
    private var latestSearchRequestId = 0L

    private var loadRecentCallsJob: Job? = null
    private var loadAllRecentCallsJob: Job? = null
    private var refreshRecentCallsJob: Job? = null
    private var lastResumeRefreshTimeMs = 0L
    private val resumeRefreshThrottleMs = 2000L

    init {
        if (Mocks.ENABLE_MOCK_MODE) {
            loadMockData()
        } else {
            loadContacts()
            loadActionPreferences()
            loadCustomActionPreferences()
            loadSearchActionPreferences()
            loadSettings()
            checkAvailableMessagingApps()
            // Load saved recent calls (this will populate both recent calls and cached calls)
            loadSavedRecentCalls()
        }
        // Initialize filtered lists
        _filteredSelectedContacts.value = _selectedContacts.value
        _filteredRecentCalls.value = _recentCalls.value
    }
    
    // Mock mode methods
    private fun loadMockData() {
        android.util.Log.d("QuickContacts", "Loading mock data for demonstration")
        
        // Load mock contacts to quick list
        _selectedContacts.value = Mocks.MockData.MOCK_QUICK_LIST_CONTACTS
        
        // Create mock recent calls that include current quick list contacts
        val quickListContacts = Mocks.MockData.MOCK_QUICK_LIST_CONTACTS
        val mockRecentCalls = createMockRecentCallsWithQuickList(quickListContacts)
        
        // Load mock recent calls
        _recentCalls.value = mockRecentCalls
        _cachedRecentCalls.value = mockRecentCalls
        _allRecentCalls.value = mockRecentCalls
        _cachedAllRecentCalls.value = mockRecentCalls
        
        // Load all mock contacts for search
        _allContacts.value = Mocks.MockData.MOCK_CONTACTS
        
        // Set default settings for mock mode
        _isRecentCallsVisible.value = true
        _defaultMessagingApp.value = com.tk.quickcontacts.models.MessagingApp.WHATSAPP
        _availableMessagingApps.value = setOf(
            com.tk.quickcontacts.models.MessagingApp.WHATSAPP,
            com.tk.quickcontacts.models.MessagingApp.SMS,
            com.tk.quickcontacts.models.MessagingApp.TELEGRAM,
            com.tk.quickcontacts.models.MessagingApp.SIGNAL
        )
        _availableActions.value = messagingService.checkAvailableActions(getApplication<Application>().packageManager)

        // Load mock call activity for quick list contacts
        loadMockCallActivityForQuickList()
        
        android.util.Log.d("QuickContacts", "Mock data loaded: ${_selectedContacts.value.size} quick list contacts, ${_recentCalls.value.size} recent calls")
    }
    
    private fun createMockRecentCallsWithQuickList(quickListContacts: List<Contact>): List<Contact> {
        val currentTime = System.currentTimeMillis()
        val mockRecentCalls = mutableListOf<Contact>()
        
        // Add quick list contacts to recent calls with recent timestamps
        quickListContacts.forEachIndexed { index, contact ->
            val callType = when (index) {
                0 -> "outgoing"  // First contact - outgoing call
                1 -> "incoming"  // Second contact - incoming call
                else -> "missed"  // Third contact - missed call
            }
            val timestamp = currentTime - (index + 1) * 300000 // 5, 10, 15 minutes ago
            
            val recentCallContact = contact.copy(
                id = "mock_recent_quick_${contact.id}",
                callType = callType,
                callTimestamp = timestamp
            )
            mockRecentCalls.add(recentCallContact)
        }
        
        // Add some additional mock recent calls from other contacts
        val additionalCalls = listOf(
            Contact(
                id = "mock_recent_4",
                name = "Emily Davis",
                phoneNumber = "+1-555-0104",
                phoneNumbers = listOf("+1-555-0104"),
                photo = null,
                photoUri = null,
                callType = "outgoing",
                callTimestamp = currentTime - 3600000 // 1 hour ago
            ),
            Contact(
                id = "mock_recent_5",
                name = "David Wilson",
                phoneNumber = "+1-555-0105",
                phoneNumbers = listOf("+1-555-0105"),
                photo = null,
                photoUri = null,
                callType = "incoming",
                callTimestamp = currentTime - 7200000 // 2 hours ago
            ),
            Contact(
                id = "mock_recent_6",
                name = "Lisa Anderson",
                phoneNumber = "+1-555-0106",
                phoneNumbers = listOf("+1-555-0106"),
                photo = null,
                photoUri = null,
                callType = "missed",
                callTimestamp = currentTime - 10800000 // 3 hours ago
            ),
            Contact(
                id = "mock_recent_7",
                name = "Robert Taylor",
                phoneNumber = "+1-555-0107",
                phoneNumbers = listOf("+1-555-0107"),
                photo = null,
                photoUri = null,
                callType = "outgoing",
                callTimestamp = currentTime - 14400000 // 4 hours ago
            ),
            Contact(
                id = "mock_recent_8",
                name = "Jennifer Martinez",
                phoneNumber = "+1-555-0108",
                phoneNumbers = listOf("+1-555-0108"),
                photo = null,
                photoUri = null,
                callType = "incoming",
                callTimestamp = currentTime - 18000000 // 5 hours ago
            ),
            Contact(
                id = "mock_recent_9",
                name = "Christopher Garcia",
                phoneNumber = "+1-555-0109",
                phoneNumbers = listOf("+1-555-0109"),
                photo = null,
                photoUri = null,
                callType = "missed",
                callTimestamp = currentTime - 21600000 // 6 hours ago
            )
        )
        
        mockRecentCalls.addAll(additionalCalls)
        return mockRecentCalls
    }
    
    private fun refreshMockRecentCalls() {
        if (!Mocks.ENABLE_MOCK_MODE) return
        
        val currentQuickList = _selectedContacts.value
        val updatedRecentCalls = createMockRecentCallsWithQuickList(currentQuickList)
        
        _recentCalls.value = updatedRecentCalls
        _cachedRecentCalls.value = updatedRecentCalls
        _allRecentCalls.value = updatedRecentCalls
        _cachedAllRecentCalls.value = updatedRecentCalls
        
        // Refresh mock call activity for quick list contacts
        loadMockCallActivityForQuickList()
        
        android.util.Log.d("ContactsViewModel", "Refreshed mock recent calls with ${currentQuickList.size} quick list contacts")
    }
    
    // First launch and testing methods
    fun checkAndLoadFavoriteContactsOnFirstLaunch(context: Context) {
        if (Mocks.ENABLE_MOCK_MODE) {
            // Skip in mock mode
            return
        }
        if (preferencesRepository.isFirstTimeLaunch() && _selectedContacts.value.isEmpty()) {
            android.util.Log.d("QuickContacts", "First time launch detected, loading favorite contacts...")
            loadFavoriteContactsOnFirstLaunch(context)
        }
    }
    
    fun loadFavoriteContactsForTesting(context: Context) {
        android.util.Log.d("QuickContacts", "Manually loading favorite contacts for testing...")
        val favoriteContacts = contactService.getFavoriteContacts(context)
        android.util.Log.d("QuickContacts", "Found ${favoriteContacts.size} favorite contacts for testing")
        
        if (favoriteContacts.isNotEmpty()) {
            val contactsToAdd = favoriteContacts.take(5)
            contactsToAdd.forEach { contact ->
                android.util.Log.d("QuickContacts", "Adding favorite contact for testing: ${contact.name} - ${contact.phoneNumber}")
                addContact(contact)
            }
        }
    }
    
    fun resetFirstLaunchFlag() {
        preferencesRepository.resetFirstLaunchFlag()
        _isFirstTimeLaunch.value = true
        android.util.Log.d("QuickContacts", "First launch flag reset for testing")
    }
    
    fun hasShownEditHint(): Boolean {
        return preferencesRepository.hasShownEditHint()
    }
    
    fun markEditHintShown() {
        preferencesRepository.markEditHintShown()
        android.util.Log.d("QuickContacts", "Edit hint marked as shown")
    }
    
    fun resetEditHintFlag() {
        preferencesRepository.resetEditHintFlag()
        android.util.Log.d("QuickContacts", "Edit hint flag reset for testing")
    }
    
    fun hasShownRecentCallsHint(): Boolean {
        return preferencesRepository.hasShownRecentCallsHint()
    }
    
    fun markRecentCallsHintShown() {
        preferencesRepository.markRecentCallsHintShown()
        android.util.Log.d("QuickContacts", "Recent calls hint marked as shown")
    }
    
    fun resetRecentCallsHintFlag() {
        preferencesRepository.resetRecentCallsHintFlag()
        android.util.Log.d("QuickContacts", "Recent calls hint flag reset for testing")
    }
    
    // Private helper methods
    private fun loadFavoriteContactsOnFirstLaunch(context: Context) {
        try {
            android.util.Log.d("QuickContacts", "Loading favorite contacts...")
            val favoriteContacts = contactService.getFavoriteContacts(context)
            android.util.Log.d("QuickContacts", "Found ${favoriteContacts.size} favorite contacts")
            
            if (favoriteContacts.isNotEmpty()) {
                val contactsToAdd = favoriteContacts.take(5)
                android.util.Log.d("QuickContacts", "Adding ${contactsToAdd.size} favorite contacts to quick list")
                contactsToAdd.forEach { contact ->
                    android.util.Log.d("QuickContacts", "Adding favorite contact: ${contact.name} - ${contact.phoneNumber}")
                    addContact(contact)
                }
                preferencesRepository.markFirstLaunchComplete()
                _isFirstTimeLaunch.value = false
                android.util.Log.d("QuickContacts", "First launch setup completed")
            } else {
                preferencesRepository.markFirstLaunchComplete()
                _isFirstTimeLaunch.value = false
            }
        } catch (e: Exception) {
            e.printStackTrace()
            android.util.Log.e("QuickContacts", "Error loading favorite contacts: ${e.message}")
            preferencesRepository.markFirstLaunchComplete()
            _isFirstTimeLaunch.value = false
        }
    }
    
    private fun checkAvailableMessagingApps() {
        val packageManager = getApplication<Application>().packageManager
        val availableApps = messagingService.checkAvailableMessagingApps(packageManager)
        val actions = messagingService.checkAvailableActions(packageManager)

        android.util.Log.d("QuickContacts", "Available messaging apps: $availableApps")
        _availableMessagingApps.value = availableApps
        _availableActions.value = actions

        if (!availableApps.contains(_defaultMessagingApp.value)) {
            android.util.Log.d("QuickContacts", "Current default app ${_defaultMessagingApp.value} not available, switching to SMS")
            _defaultMessagingApp.value = MessagingApp.SMS
            saveSettings()
        }
    }
    
    // Search and filtering
    fun updateSearchQuery(query: String) {
        android.util.Log.d("ContactsViewModel", "Updating search query: '$query'")
        _searchQuery.value = query
        filterContacts()
        
        // Cancel any ongoing search job
        searchJob?.cancel()
        
        if (query.isNotEmpty()) {
            val requestId = ++latestSearchRequestId
            val queryAtRequest = query
            // Use debouncing to avoid excessive database queries
            searchJob = viewModelScope.launch {
                delay(searchDebounceDelay) // Wait for user to finish typing

                if (!shouldPublishSearchResults(requestId, latestSearchRequestId, queryAtRequest, _searchQuery.value)) {
                    return@launch
                }

                val isPhoneNumberQuery = NUMBER_LIKE_REGEX.matches(queryAtRequest)

                val baseResults = if (Mocks.ENABLE_MOCK_MODE) {
                    withContext(Dispatchers.Default) {
                        _allContacts.value.filter { contact ->
                            contact.name.lowercase().contains(queryAtRequest.lowercase()) ||
                            contact.phoneNumber.contains(queryAtRequest)
                        }
                    }
                } else {
                    val context = getApplication<Application>().applicationContext
                    withContext(Dispatchers.IO) {
                        contactService.searchContacts(context, queryAtRequest)
                    }
                }

                val finalResults = applyPhoneQueryFallback(
                    query = queryAtRequest,
                    isPhoneNumberQuery = isPhoneNumberQuery,
                    baseResults = baseResults
                )

                if (shouldPublishSearchResults(requestId, latestSearchRequestId, queryAtRequest, _searchQuery.value)) {
                    _searchResults.value = finalResults
                    if (Mocks.ENABLE_MOCK_MODE) {
                        android.util.Log.d("ContactsViewModel", "Mock search completed: ${finalResults.size} contacts found")
                    }
                }
            }
        } else {
            latestSearchRequestId++
            _searchResults.value = emptyList()
            android.util.Log.d("ContactsViewModel", "Empty query, clearing search results")
        }
    }
    
    private fun filterContacts() {
        val query = _searchQuery.value.lowercase().trim()
        
        if (query.isEmpty()) {
            _filteredSelectedContacts.value = _selectedContacts.value
            _filteredRecentCalls.value = _recentCalls.value
        } else {
            _filteredSelectedContacts.value = _selectedContacts.value.filter { contact ->
                contact.name.lowercase().contains(query)
            }
            
            _filteredRecentCalls.value = _recentCalls.value.filter { contact ->
                contact.name.lowercase().contains(query)
            }
        }
    }
    
    fun searchAllContacts(context: Context, query: String) {
        // This method is now handled by updateSearchQuery with debouncing
        // Keeping for backward compatibility but it's no longer needed
        if (query.isEmpty()) {
            _searchResults.value = emptyList()
        }
    }
    
    // Data loading and saving
    private fun loadContacts() {
        try {
            val contacts = preferencesRepository.loadContacts()
            
            // Validate and sanitize loaded contacts
            val validContacts = contacts.mapNotNull { contact ->
                if (ContactUtils.isValidContact(contact)) {
                    ContactUtils.sanitizeContact(contact)
                } else {
                    android.util.Log.w("ContactsViewModel", "Removing invalid contact from storage: ${contact.id}")
                    null
                }
            }
            
            _selectedContacts.value = validContacts
            android.util.Log.d("ContactsViewModel", "Loaded ${validContacts.size} valid contacts")
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error loading contacts", e)
            _selectedContacts.value = emptyList()
        }
    }

    private fun saveContacts() {
        if (Mocks.ENABLE_MOCK_MODE) {
            // Skip saving in mock mode
            android.util.Log.d("ContactsViewModel", "Skipping saveContacts in mock mode")
            return
        }
        
        try {
            val contacts = _selectedContacts.value
            
            // Validate all contacts before saving
            val validContacts = contacts.filter { ContactUtils.isValidContact(it) }
            
            if (validContacts.size != contacts.size) {
                android.util.Log.w("ContactsViewModel", "Removing ${contacts.size - validContacts.size} invalid contacts before saving")
                _selectedContacts.value = validContacts
            }
            
            preferencesRepository.saveContacts(validContacts)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error saving contacts", e)
        }
    }

    private fun loadActionPreferences() {
        val preferences = preferencesRepository.loadActionPreferences()
        _actionPreferences.value = preferences
    }

    private fun saveActionPreferences() {
        preferencesRepository.saveActionPreferences(_actionPreferences.value)
    }

    private fun loadCustomActionPreferences() {
        val preferences = preferencesRepository.loadCustomActionPreferences()
        _customActionPreferences.value = preferences
    }

    private fun saveCustomActionPreferences() {
        preferencesRepository.saveCustomActionPreferences(_customActionPreferences.value)
    }

    private fun loadSearchActionPreferences() {
        _searchActionPreferences.value = preferencesRepository.loadSearchActionPreferences()
    }

    private fun searchActionPreferenceKey(contactId: String, phoneNumber: String): String =
        "$contactId|${PhoneNumberUtils.normalizePhoneNumber(phoneNumber)}"

    private fun loadSettings() {
        val (isRecentCallsVisible, defaultMessagingApp) = preferencesRepository.loadSettings()
        _isRecentCallsVisible.value = isRecentCallsVisible
        _defaultMessagingApp.value = defaultMessagingApp
        _isDirectDialEnabled.value = preferencesRepository.loadDirectDialEnabled()
        _isWhatsAppRecentCallsEnabled.value = preferencesRepository.loadWhatsAppRecentCallsEnabled()
        _recentCallsCount.value = preferencesRepository.loadRecentCallsCount()
    }

    private fun saveSettings() {
        preferencesRepository.saveSettings(
            _isRecentCallsVisible.value,
            _defaultMessagingApp.value,
            _isDirectDialEnabled.value
        )
    }
    
    // Public methods for preferences
    fun toggleActionPreference(contactId: String) {
        val currentPreferences = _actionPreferences.value.toMutableMap()
        currentPreferences[contactId] = !currentPreferences.getOrDefault(contactId, false)
        _actionPreferences.value = currentPreferences
        saveActionPreferences()
    }

    fun setCustomActions(contactId: String, primaryAction: String, secondaryAction: String) {
        setCustomActions(contactId, CustomActions(primaryAction, secondaryAction))
    }

    fun setCustomActions(contactId: String, customActions: CustomActions) {
        val currentPreferences = _customActionPreferences.value.toMutableMap()
        currentPreferences[contactId] = customActions
        _customActionPreferences.value = currentPreferences
        saveCustomActionPreferences()
    }

    fun removeCustomActions(contactId: String) {
        val currentPreferences = _customActionPreferences.value.toMutableMap()
        currentPreferences.remove(contactId)
        _customActionPreferences.value = currentPreferences
        saveCustomActionPreferences()
    }

    fun getSearchActions(contactId: String, phoneNumber: String): CustomActions? =
        _searchActionPreferences.value[searchActionPreferenceKey(contactId, phoneNumber)]

    fun setSearchAction(contactId: String, phoneNumber: String, actionSlot: QuickContactActionSlot, action: String) {
        val key = searchActionPreferenceKey(contactId, phoneNumber)
        val current = resolveQuickContactActions(_searchActionPreferences.value[key], _defaultMessagingApp.value)
        val updatedPreferences = _searchActionPreferences.value.toMutableMap()
        updatedPreferences[key] = current.update(actionSlot, action).toCustomActions()
        _searchActionPreferences.value = updatedPreferences
        preferencesRepository.saveSearchActionPreferences(updatedPreferences)
    }

    fun getLastShownPhoneNumber(contactId: String): String? =
        preferencesRepository.getLastShownPhoneNumber(contactId)

    fun setLastShownPhoneNumber(contactId: String, phoneNumber: String) {
        preferencesRepository.setLastShownPhoneNumber(contactId, phoneNumber)
    }

    fun toggleRecentCallsVisibility() {
        _isRecentCallsVisible.value = !_isRecentCallsVisible.value
        saveSettings()
    }

    fun enableRecentCallsVisibility() {
        _isRecentCallsVisible.value = true
        saveSettings()
    }

    fun setRecentCallsCount(count: Int) {
        val validCount = count.coerceIn(RecentCallsCount.MIN, RecentCallsCount.MAX)
        if (validCount == _recentCallsCount.value) return
        _recentCallsCount.value = validCount
        preferencesRepository.saveRecentCallsCount(validCount)
    }

    fun setWhatsAppRecentCallsEnabled(isEnabled: Boolean) {
        _isWhatsAppRecentCallsEnabled.value = isEnabled
        preferencesRepository.saveWhatsAppRecentCallsEnabled(isEnabled)
        if (isEnabled) loadRecentCalls(getApplication<Application>().applicationContext)
    }

    fun setMessagingApp(app: MessagingApp) {
        _defaultMessagingApp.value = app
        saveSettings()
    }
    
    fun toggleDirectDial() {
        _isDirectDialEnabled.value = !_isDirectDialEnabled.value
        preferencesRepository.saveDirectDialEnabled(_isDirectDialEnabled.value)
    }
    
    fun toggleMessagingApp() {
        _defaultMessagingApp.value = when (_defaultMessagingApp.value) {
            MessagingApp.WHATSAPP -> MessagingApp.SMS
            MessagingApp.SMS -> MessagingApp.WHATSAPP
            MessagingApp.TELEGRAM -> MessagingApp.WHATSAPP
            MessagingApp.SIGNAL -> MessagingApp.WHATSAPP
        }
        saveSettings()
    }

    // Contact management
    fun addContact(contact: Contact) {
        try {
            // Validate contact before adding
            if (!ContactUtils.isValidContact(contact)) {
                android.util.Log.w("ContactsViewModel", "Invalid contact cannot be added: ${contact.id}")
                return
            }
            val sanitizedContact = ContactUtils.sanitizeContact(contact)
            if (sanitizedContact == null) {
                android.util.Log.w("ContactsViewModel", "Contact sanitization failed: ${contact.id}")
                return
            }
            val currentList = _selectedContacts.value.toMutableList()
            // Remove any contact with the same id (regardless of number)
            val removed = currentList.removeAll { it.id == sanitizedContact.id }
            currentList.add(sanitizedContact)
            _selectedContacts.value = currentList
            if (!Mocks.ENABLE_MOCK_MODE) {
                saveContacts()
            } else {
                // In mock mode, refresh recent calls to include new quick list contacts
                refreshMockRecentCalls()
            }
            filterContacts()
            refreshRecentCallsForQuickListChange()
            // Validate state consistency
            validateStateConsistency()
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error adding contact: ${contact.id}", e)
        }
    }

    fun removeContact(contact: Contact) {
        try {
            val currentList = _selectedContacts.value.toMutableList()
            currentList.removeAll { it.id == contact.id }
            _selectedContacts.value = currentList
            if (!Mocks.ENABLE_MOCK_MODE) {
                saveContacts()
            } else {
                // In mock mode, refresh recent calls to reflect updated quick list
                refreshMockRecentCalls()
            }
            filterContacts()
            refreshRecentCallsForQuickListChange()
            
            // Validate state consistency
            validateStateConsistency()
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error removing contact: ${contact.id}", e)
        }
    }

    fun moveContact(fromIndex: Int, toIndex: Int) {
        try {
            val currentList = _selectedContacts.value.toMutableList()
            if (fromIndex in currentList.indices && toIndex in currentList.indices) {
                val contact = currentList.removeAt(fromIndex)
                currentList.add(toIndex, contact)
                _selectedContacts.value = currentList
                if (!Mocks.ENABLE_MOCK_MODE) {
                    saveContacts()
                }
                filterContacts()
                
                // Validate state consistency
                validateStateConsistency()
            }
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error moving contact from $fromIndex to $toIndex", e)
        }
    }

    private fun refreshRecentCallsForQuickListChange() {
        if (Mocks.ENABLE_MOCK_MODE) return
        val context = getApplication<Application>().applicationContext
        loadRecentCalls(context)
        if (_allRecentCalls.value.isNotEmpty()) {
            loadAllRecentCalls(context)
        }
        loadCallActivityForQuickList(context)
    }

    fun updateContactNumber(contact: Contact, selectedNumber: String) {
        try {
            val currentList = _selectedContacts.value.toMutableList()
            val index = currentList.indexOfFirst { it.id == contact.id }
            if (index != -1) {
                val allNumbers = contact.phoneNumbers.ifEmpty { listOf(selectedNumber) }
                    .distinctBy { PhoneNumberUtils.normalizePhoneNumber(it) }
                val numbersWithDefault = if (allNumbers.any { PhoneNumberUtils.isSameNumber(it, selectedNumber) }) allNumbers
                    else allNumbers + selectedNumber
                val updatedContact = contact.copy(
                    phoneNumber = selectedNumber,
                    phoneNumbers = numbersWithDefault
                )
                currentList[index] = updatedContact
                _selectedContacts.value = currentList
                if (!Mocks.ENABLE_MOCK_MODE) {
                    saveContacts()
                }
                filterContacts()
                validateStateConsistency()
            }
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error updating contact number for: ${contact.id}", e)
        }
    }

    fun updateContactName(contact: Contact, newName: String) {
        try {
            val currentList = _selectedContacts.value.toMutableList()
            val index = currentList.indexOfFirst { it.id == contact.id }
            if (index != -1) {
                val updatedContact = contact.copy(name = newName.trim())
                currentList[index] = updatedContact
                _selectedContacts.value = currentList
                if (!Mocks.ENABLE_MOCK_MODE) {
                    saveContacts()
                }
                filterContacts()
                validateStateConsistency()
            }
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error updating contact name for: ${contact.id}", e)
        }
    }

    // Action execution with validation
    fun makePhoneCall(context: Context, phoneNumber: String) {
        try {
            if (!PhoneNumberUtils.isValidPhoneNumber(phoneNumber)) {
                android.util.Log.w("ContactsViewModel", "Invalid phone number for call: $phoneNumber")
                return
            }
            
            if (Mocks.ENABLE_MOCK_MODE) {
                // Show toast in mock mode instead of making actual call
                android.widget.Toast.makeText(context, "Mock: Calling $phoneNumber", android.widget.Toast.LENGTH_SHORT).show()
                android.util.Log.d("ContactsViewModel", "Mock: Would call $phoneNumber")
                return
            }
            
            // Append country code if needed
            val phoneNumberWithCountryCode = phoneNumber
            phoneService.makePhoneCall(context, phoneNumberWithCountryCode, _isDirectDialEnabled.value)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error making phone call to: $phoneNumber", e)
        }
    }
    
    fun openDialer(context: Context) {
        try {
            phoneService.openDialer(context)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error opening dialer", e)
        }
    }
    
    fun openWhatsAppChat(context: Context, phoneNumber: String) {
        try {
            if (!PhoneNumberUtils.isValidPhoneNumber(phoneNumber)) {
                android.util.Log.w("ContactsViewModel", "Invalid phone number for WhatsApp: $phoneNumber")
                return
            }
            
            if (Mocks.ENABLE_MOCK_MODE) {
                // Show toast in mock mode instead of opening WhatsApp
                android.widget.Toast.makeText(context, "Mock: Opening WhatsApp chat for $phoneNumber", android.widget.Toast.LENGTH_SHORT).show()
                android.util.Log.d("ContactsViewModel", "Mock: Would open WhatsApp chat for $phoneNumber")
                return
            }
            
            // Append country code if needed
            val phoneNumberWithCountryCode = phoneNumber
            messagingService.openWhatsAppChat(context, phoneNumberWithCountryCode)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error opening WhatsApp chat for: $phoneNumber", e)
        }
    }

    fun openSmsApp(context: Context, phoneNumber: String) {
        try {
            if (!PhoneNumberUtils.isValidPhoneNumber(phoneNumber)) {
                android.util.Log.w("ContactsViewModel", "Invalid phone number for SMS: $phoneNumber")
                return
            }
            
            if (Mocks.ENABLE_MOCK_MODE) {
                // Show toast in mock mode instead of opening SMS
                android.widget.Toast.makeText(context, "Mock: Opening SMS for $phoneNumber", android.widget.Toast.LENGTH_SHORT).show()
                android.util.Log.d("ContactsViewModel", "Mock: Would open SMS for $phoneNumber")
                return
            }
            
            // Append country code if needed
            val phoneNumberWithCountryCode = phoneNumber
            messagingService.openSmsApp(context, phoneNumberWithCountryCode)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error opening SMS app for: $phoneNumber", e)
        }
    }

    fun openTelegramChat(context: Context, phoneNumber: String) {
        try {
            if (!PhoneNumberUtils.isValidPhoneNumber(phoneNumber)) {
                android.util.Log.w("ContactsViewModel", "Invalid phone number for Telegram: $phoneNumber")
                return
            }
            
            if (Mocks.ENABLE_MOCK_MODE) {
                // Show toast in mock mode instead of opening Telegram
                android.widget.Toast.makeText(context, "Mock: Opening Telegram chat for $phoneNumber", android.widget.Toast.LENGTH_SHORT).show()
                android.util.Log.d("ContactsViewModel", "Mock: Would open Telegram chat for $phoneNumber")
                return
            }
            
            // Append country code if needed
            val phoneNumberWithCountryCode = phoneNumber
            messagingService.openTelegramChat(context, phoneNumberWithCountryCode)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error opening Telegram chat for: $phoneNumber", e)
        }
    }

    fun openWhatsAppVoiceCall(context: Context, phoneNumber: String) {
        try {
            if (!PhoneNumberUtils.isValidPhoneNumber(phoneNumber)) return
            if (Mocks.ENABLE_MOCK_MODE) {
                android.widget.Toast.makeText(context, "Mock: Opening WhatsApp voice call for $phoneNumber", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            val normalizedPhoneNumber = phoneNumber
            messagingService.openWhatsAppVoiceCall(context, normalizedPhoneNumber)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error opening WhatsApp voice call for: $phoneNumber", e)
        }
    }

    fun openWhatsAppVideoCall(context: Context, phoneNumber: String) {
        try {
            if (!PhoneNumberUtils.isValidPhoneNumber(phoneNumber)) return
            if (Mocks.ENABLE_MOCK_MODE) {
                android.widget.Toast.makeText(context, "Mock: Opening WhatsApp video call for $phoneNumber", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            val normalizedPhoneNumber = phoneNumber
            messagingService.openWhatsAppVideoCall(context, normalizedPhoneNumber)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error opening WhatsApp video call for: $phoneNumber", e)
        }
    }

    fun openTelegramVoiceCall(context: Context, phoneNumber: String) {
        try {
            if (!PhoneNumberUtils.isValidPhoneNumber(phoneNumber)) return
            if (Mocks.ENABLE_MOCK_MODE) {
                android.widget.Toast.makeText(context, "Mock: Opening Telegram voice call for $phoneNumber", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            val normalizedPhoneNumber = phoneNumber
            messagingService.openTelegramVoiceCall(context, normalizedPhoneNumber)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error opening Telegram voice call for: $phoneNumber", e)
        }
    }

    fun openTelegramVideoCall(context: Context, phoneNumber: String) {
        try {
            if (!PhoneNumberUtils.isValidPhoneNumber(phoneNumber)) return
            if (Mocks.ENABLE_MOCK_MODE) {
                android.widget.Toast.makeText(context, "Mock: Opening Telegram video call for $phoneNumber", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            val normalizedPhoneNumber = phoneNumber
            messagingService.openTelegramVideoCall(context, normalizedPhoneNumber)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error opening Telegram video call for: $phoneNumber", e)
        }
    }

    fun openSignalChat(context: Context, phoneNumber: String) {
        try {
            if (!PhoneNumberUtils.isValidPhoneNumber(phoneNumber)) return
            if (Mocks.ENABLE_MOCK_MODE) {
                android.widget.Toast.makeText(context, "Mock: Opening Signal chat for $phoneNumber", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            val normalizedPhoneNumber = phoneNumber
            messagingService.openSignalChat(context, normalizedPhoneNumber)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error opening Signal chat for: $phoneNumber", e)
        }
    }

    fun openSignalVoiceCall(context: Context, phoneNumber: String) {
        try {
            if (!PhoneNumberUtils.isValidPhoneNumber(phoneNumber)) return
            if (Mocks.ENABLE_MOCK_MODE) {
                android.widget.Toast.makeText(context, "Mock: Opening Signal voice call for $phoneNumber", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            val normalizedPhoneNumber = phoneNumber
            messagingService.openSignalVoiceCall(context, normalizedPhoneNumber)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error opening Signal voice call for: $phoneNumber", e)
        }
    }

    fun openSignalVideoCall(context: Context, phoneNumber: String) {
        try {
            if (!PhoneNumberUtils.isValidPhoneNumber(phoneNumber)) return
            if (Mocks.ENABLE_MOCK_MODE) {
                android.widget.Toast.makeText(context, "Mock: Opening Signal video call for $phoneNumber", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            val normalizedPhoneNumber = phoneNumber
            messagingService.openSignalVideoCall(context, normalizedPhoneNumber)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error opening Signal video call for: $phoneNumber", e)
        }
    }

    fun openGoogleMeet(context: Context, phoneNumber: String) {
        try {
            if (Mocks.ENABLE_MOCK_MODE) {
                android.widget.Toast.makeText(context, "Mock: Opening Google Meet for $phoneNumber", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            if (!PhoneNumberUtils.isValidPhoneNumber(phoneNumber)) {
                android.util.Log.w("ContactsViewModel", "Invalid phone number for Google Meet: $phoneNumber")
                return
            }
            messagingService.openGoogleMeet(context, phoneNumber)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error opening Google Meet", e)
        }
    }

    fun openMessagingApp(context: Context, phoneNumber: String) {
        if (Mocks.ENABLE_MOCK_MODE) {
            // Show toast in mock mode instead of opening messaging app
            val appName = when (_defaultMessagingApp.value) {
                com.tk.quickcontacts.models.MessagingApp.WHATSAPP -> "WhatsApp"
                com.tk.quickcontacts.models.MessagingApp.SMS -> "SMS"
                com.tk.quickcontacts.models.MessagingApp.TELEGRAM -> "Telegram"
                com.tk.quickcontacts.models.MessagingApp.SIGNAL -> "Signal"
            }
            android.widget.Toast.makeText(context, "Mock: Opening $appName for $phoneNumber", android.widget.Toast.LENGTH_SHORT).show()
            android.util.Log.d("ContactsViewModel", "Mock: Would open $appName for $phoneNumber")
            return
        }
        
        val phoneNumberWithCountryCode = phoneNumber
        messagingService.openMessagingApp(context, phoneNumberWithCountryCode, _defaultMessagingApp.value)
    }

    fun executeAction(context: Context, action: String, phoneNumber: String) {
        ContactActionAvailability.getEmailFromAction(action)?.let { email ->
            openEmail(context, email)
            return
        }
        if (ContactActionAvailability.isThirdPartyAppAction(action)) {
            ContactActionAvailability.openThirdPartyAppAction(context, action)
            return
        }
        when (action) {
            "None" -> {
                // Do nothing when "None" is selected
            }
            "All Options" -> {
                // Screen-level action; handled by UI.
            }
            "Call" -> makePhoneCall(context, phoneNumber)
            "Message", "SMS", "Messages" -> openSmsApp(context, phoneNumber)
            "Google Meet" -> openGoogleMeet(context, phoneNumber)
            "WhatsApp", "WhatsApp Chat" -> openWhatsAppChat(context, phoneNumber)
            "WhatsApp Voice Call" -> openWhatsAppVoiceCall(context, phoneNumber)
            "WhatsApp Video Call" -> openWhatsAppVideoCall(context, phoneNumber)
            "Telegram", "Telegram Chat" -> openTelegramChat(context, phoneNumber)
            "Telegram Voice Call" -> openTelegramVoiceCall(context, phoneNumber)
            "Telegram Video Call" -> openTelegramVideoCall(context, phoneNumber)
            "Signal", "Signal Chat" -> openSignalChat(context, phoneNumber)
            "Signal Voice Call" -> openSignalVoiceCall(context, phoneNumber)
            "Signal Video Call" -> openSignalVideoCall(context, phoneNumber)
            else -> {
                android.util.Log.w("ContactsViewModel", "Unknown action: $action")
            }
        }
    }

    private fun openEmail(context: Context, emailAddress: String) {
        if (emailAddress.isBlank()) {
            return
        }
        try {
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:${Uri.encode(emailAddress)}")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error opening email app for: $emailAddress", e)
        }
    }

    fun openContactInContactsApp(context: Context, contact: Contact) {
        try {
            if (!ContactUtils.isValidContact(contact)) {
                android.util.Log.w("ContactsViewModel", "Invalid contact for opening in contacts app: ${contact.id}")
                return
            }
            
            if (Mocks.ENABLE_MOCK_MODE) {
                // Show toast in mock mode instead of opening contacts app
                android.widget.Toast.makeText(context, "Mock: Opening contact ${contact.name} in contacts app", android.widget.Toast.LENGTH_SHORT).show()
                android.util.Log.d("ContactsViewModel", "Mock: Would open contact ${contact.name} in contacts app")
                return
            }
            
            phoneService.openContactInContactsApp(context, contact)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error opening contact in contacts app: ${contact.id}", e)
        }
    }

    fun addNewContactToPhone(context: Context, phoneNumber: String) {
        try {
            // Allow any phone number format when adding to contacts
            // The contacts app will handle validation
            if (phoneNumber.isBlank()) {
                android.util.Log.w("ContactsViewModel", "Phone number is blank, cannot add to contacts")
                return
            }
            
            if (Mocks.ENABLE_MOCK_MODE) {
                // Show toast in mock mode instead of opening contacts app
                android.widget.Toast.makeText(context, "Mock: Adding new contact with number $phoneNumber", android.widget.Toast.LENGTH_SHORT).show()
                android.util.Log.d("ContactsViewModel", "Mock: Would add new contact with number $phoneNumber")
                return
            }
            
            phoneService.addNewContact(context, phoneNumber)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error adding new contact with number: $phoneNumber", e)
        }
    }

    fun loadRecentCalls(context: Context) {
        if (Mocks.ENABLE_MOCK_MODE) {
            // Skip loading real recent calls in mock mode
            android.util.Log.d("ContactsViewModel", "Skipping loadRecentCalls in mock mode")
            return
        }

        if (loadRecentCallsJob?.isActive == true) {
            return
        }

        loadRecentCallsJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                _isLoadingRecentCalls.value = true
                android.util.Log.d("ContactsViewModel", "Starting loadRecentCalls - cached calls: ${_cachedRecentCalls.value.size}")
                
                // First, show cached recent calls immediately if available
                if (_cachedRecentCalls.value.isNotEmpty()) {
                    _recentCalls.value = _cachedRecentCalls.value
                    filterContacts()
                    android.util.Log.d("ContactsViewModel", "Showed cached recent calls: ${_recentCalls.value.size}")
                }
                
                // Load fresh recent calls from call log
                val recentCalls = contactService.loadRecentCalls(context, _selectedContacts.value)
                
                // Validate recent calls, but allow short service numbers (3-6 digits)
                val validRecentCalls = recentCalls.filter { contact ->
                    ContactUtils.isValidContact(contact) ||
                    (contact.phoneNumber.replace(Regex("[^\\d]"), "").length in 3..6)
                }
                
                if (validRecentCalls.size != recentCalls.size) {
                    android.util.Log.w("ContactsViewModel", "Removing ${recentCalls.size - validRecentCalls.size} invalid recent calls (except short service numbers)")
                }
                
                // Update both recent calls and cached calls
                _recentCalls.value = validRecentCalls
                _cachedRecentCalls.value = validRecentCalls
                
                // Save the first few recent calls to local storage
                saveFirstRecentCalls(validRecentCalls)
                
                filterContacts()
                
                android.util.Log.d("ContactsViewModel", "Successfully loaded ${validRecentCalls.size} recent calls")
            } catch (e: Exception) {
                android.util.Log.e("ContactsViewModel", "Error loading recent calls", e)
                // Keep cached calls if available, otherwise set empty list
                if (_cachedRecentCalls.value.isEmpty()) {
                    _recentCalls.value = emptyList()
                }
            } finally {
                _isLoadingRecentCalls.value = false
                loadRecentCallsJob = null
            }
        }
    }
    
    fun loadAllRecentCalls(context: Context) {
        if (Mocks.ENABLE_MOCK_MODE) {
            // Skip loading real all recent calls in mock mode
            android.util.Log.d("ContactsViewModel", "Skipping loadAllRecentCalls in mock mode")
            return
        }

        if (loadAllRecentCallsJob?.isActive == true) {
            return
        }

        loadAllRecentCallsJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                _isLoadingRecentCalls.value = true
                android.util.Log.d("ContactsViewModel", "Starting loadAllRecentCalls - cached all calls: ${_cachedAllRecentCalls.value.size}")
                
                // Show cached all recent calls immediately if available
                if (_cachedAllRecentCalls.value.isNotEmpty()) {
                    _allRecentCalls.value = _cachedAllRecentCalls.value
                    filterContacts()
                    android.util.Log.d("ContactsViewModel", "Showed cached all recent calls: ${_allRecentCalls.value.size}")
                }
                
                val allRecentCalls = contactService.loadAllRecentCalls(context)
                
                // Validate recent calls, but allow short service numbers (3-6 digits)
                val validRecentCalls = allRecentCalls.filter { contact ->
                    ContactUtils.isValidContact(contact) ||
                    (contact.phoneNumber.replace(Regex("[^\\d]"), "").length in 3..6)
                }
                
                if (validRecentCalls.size != allRecentCalls.size) {
                    android.util.Log.w("ContactsViewModel", "Removing ${allRecentCalls.size - validRecentCalls.size} invalid all recent calls (except short service numbers)")
                }
                
                _allRecentCalls.value = validRecentCalls
                _cachedAllRecentCalls.value = validRecentCalls
            } catch (e: Exception) {
                android.util.Log.e("ContactsViewModel", "Error loading all recent calls", e)
                _allRecentCalls.value = emptyList()
            } finally {
                _isLoadingRecentCalls.value = false
                loadAllRecentCallsJob = null
            }
        }
    }
    
    fun refreshRecentCallsOnAppResume(context: Context) {
        if (Mocks.ENABLE_MOCK_MODE) {
            // Skip refreshing in mock mode
            android.util.Log.d("ContactsViewModel", "Skipping refreshRecentCallsOnAppResume in mock mode")
            return
        }

        val now = System.currentTimeMillis()
        if (now - lastResumeRefreshTimeMs < resumeRefreshThrottleMs) {
            return
        }
        lastResumeRefreshTimeMs = now

        if (refreshRecentCallsJob?.isActive == true) {
            return
        }

        refreshRecentCallsJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                // Only refresh if recent calls are visible
                if (!_isRecentCallsVisible.value) {
                    return@launch
                }
                
                // Show cached data immediately if available
                if (_cachedRecentCalls.value.isNotEmpty()) {
                    _recentCalls.value = _cachedRecentCalls.value
                }
                
                if (_cachedAllRecentCalls.value.isNotEmpty()) {
                    _allRecentCalls.value = _cachedAllRecentCalls.value
                }
                
                // Load fresh data in background
                loadRecentCalls(context)
                if (_allRecentCalls.value.isNotEmpty()) {
                    loadAllRecentCalls(context)
                }
                
                // Also refresh call activity data for quick list contacts
                loadCallActivityForQuickList(context)
                
            } catch (e: Exception) {
                android.util.Log.e("ContactsViewModel", "Error refreshing recent calls on app resume", e)
            } finally {
                refreshRecentCallsJob = null
            }
        }
    }
    
    fun shouldRefreshRecentCalls(): Boolean {
        return _isRecentCallsVisible.value
    }
    
    private fun loadSavedRecentCalls() {
        try {
            val savedRecentCalls = preferencesRepository.loadRecentCalls()
            android.util.Log.d("ContactsViewModel", "Loaded ${savedRecentCalls.size} saved recent calls")
            
            // Set the saved recent calls as initial value for both recent calls and cached calls
            _recentCalls.value = savedRecentCalls
            _cachedRecentCalls.value = savedRecentCalls
            _allRecentCalls.value = savedRecentCalls
            _cachedAllRecentCalls.value = savedRecentCalls
            filterContacts()
            
            android.util.Log.d("ContactsViewModel", "Cached data set - recentCalls: ${_recentCalls.value.size}, allRecentCalls: ${_allRecentCalls.value.size}")
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error loading saved recent calls", e)
            _recentCalls.value = emptyList()
            _cachedRecentCalls.value = emptyList()
            _allRecentCalls.value = emptyList()
            _cachedAllRecentCalls.value = emptyList()
        }
    }
    
    private fun saveFirstRecentCalls(recentCalls: List<Contact>) {
        try {
            // Save the most the home screen can show, so raising the count works on the next launch
            val firstCalls = recentCalls.take(RecentCallsCount.MAX)
            android.util.Log.d("ContactsViewModel", "Saving first ${firstCalls.size} recent calls to local storage")
            preferencesRepository.saveRecentCalls(firstCalls)
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error saving first recent calls", e)
        }
    }
    
    fun clearSavedRecentCalls() {
        try {
            preferencesRepository.clearRecentCalls()
            _recentCalls.value = emptyList()
            _cachedRecentCalls.value = emptyList()
            _allRecentCalls.value = emptyList()
            _cachedAllRecentCalls.value = emptyList()
            filterContacts()
            android.util.Log.d("ContactsViewModel", "Cleared saved recent calls")
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error clearing saved recent calls", e)
        }
    }
    
    fun refreshAvailableMessagingApps() {
        checkAvailableMessagingApps()
    }
    
    fun formatPhoneNumber(phoneNumber: String): String {
        return phoneService.formatPhoneNumber(phoneNumber)
    }

    fun refreshAllContactsFromPhone(context: Context) {
        if (Mocks.ENABLE_MOCK_MODE) {
            // Skip refreshing real contacts in mock mode
            android.util.Log.d("ContactsViewModel", "Skipping refreshAllContactsFromPhone in mock mode")
            return
        }
        
        viewModelScope.launch(Dispatchers.IO) {
            try {
                contactService.prewarmSearchIndex(context)
                val contacts = contactService.getAllContacts(context)
                val validContacts = contacts.filter { ContactUtils.isValidContact(it) }
                _allContacts.value = validContacts
                android.util.Log.d("ContactsViewModel", "Refreshed all contacts from phone: ${validContacts.size}")
            } catch (e: Exception) {
                android.util.Log.e("ContactsViewModel", "Error refreshing all contacts from phone", e)
                _allContacts.value = emptyList()
            }
        }
    }

    fun refreshContacts(context: Context) {
        if (Mocks.ENABLE_MOCK_MODE) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                contactService.clearCache()
                preferencesRepository.clearCache()
                val contacts = contactService.getAllContacts(context)
                val validContacts = contacts.filter { ContactUtils.isValidContact(it) }
                _allContacts.value = validContacts
                loadContacts()
                filterContacts()
                android.util.Log.d("ContactsViewModel", "Refreshed contacts: cleared cache and loaded ${validContacts.size}")
            } catch (e: Exception) {
                android.util.Log.e("ContactsViewModel", "Error refreshing contacts", e)
            }
        }
    }

    // State consistency validation
    private fun validateStateConsistency() {
        try {
            val selectedContacts = _selectedContacts.value
            val filteredContacts = _filteredSelectedContacts.value
            
            // Check if filtered contacts are a subset of selected contacts
            val selectedIds = selectedContacts.map { it.id }.toSet()
            val filteredIds = filteredContacts.map { it.id }.toSet()
            
            if (!filteredIds.all { it in selectedIds }) {
                android.util.Log.w("ContactsViewModel", "State inconsistency detected: filtered contacts not in selected contacts")
                // Fix the inconsistency
                filterContacts()
            }
            
            // Validate all contacts in the lists
            val invalidSelected = selectedContacts.filter { !ContactUtils.isValidContact(it) }
            if (invalidSelected.isNotEmpty()) {
                android.util.Log.w("ContactsViewModel", "Found ${invalidSelected.size} invalid contacts in selected list")
                // Remove invalid contacts
                val validContacts = selectedContacts.filter { ContactUtils.isValidContact(it) }
                _selectedContacts.value = validContacts
                saveContacts()
                filterContacts()
            }
            
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error validating state consistency", e)
        }
    }

    /**
     * Load call activity data for quick list contacts
     * This function efficiently loads the latest call activity for each contact in the quick list
     * Loads call activity for ALL quick list contacts to show in long press dialog
     */
    fun loadCallActivityForQuickList(context: Context) {
        if (Mocks.ENABLE_MOCK_MODE) {
            // Load mock call activity data for quick list contacts
            android.util.Log.d("ContactsViewModel", "Loading mock call activity for quick list contacts")
            loadMockCallActivityForQuickList()
            return
        }
        
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val selectedContacts = _selectedContacts.value
                if (selectedContacts.isEmpty()) {
                    _callActivityMap.value = emptyMap()
                    return@launch
                }

                _callActivityMap.value = contactService.getLatestCallActivityForContacts(
                    context = context,
                    contacts = selectedContacts
                )
                
            } catch (e: Exception) {
                android.util.Log.e("ContactsViewModel", "Error loading call activity for quick list", e)
                _callActivityMap.value = emptyMap()
            }
        }
    }
    
    /**
     * Load mock call activity data for quick list contacts in mock mode
     */
    private fun loadMockCallActivityForQuickList() {
        try {
            val selectedContacts = _selectedContacts.value
            if (selectedContacts.isEmpty()) {
                _callActivityMap.value = emptyMap()
                return
            }
            
            val callActivityMap = mutableMapOf<String, Contact>()
            val currentTime = System.currentTimeMillis()
            
            // Create mock call activity for each quick list contact
            selectedContacts.forEachIndexed { index, contact ->
                val callType = when (index) {
                    0 -> "outgoing"  // First contact - outgoing call
                    1 -> "incoming"  // Second contact - incoming call
                    else -> "missed"  // Third contact - missed call
                }
                val timestamp = currentTime - (index + 1) * 300000 // 5, 10, 15 minutes ago
                
                val callActivityContact = contact.copy(
                    id = "mock_call_activity_${contact.id}",
                    callType = callType,
                    callTimestamp = timestamp
                )
                callActivityMap[contact.id] = callActivityContact
            }
            
            _callActivityMap.value = callActivityMap
            android.util.Log.d("ContactsViewModel", "Loaded mock call activity for ${callActivityMap.size} quick list contacts")
            
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error loading mock call activity for quick list", e)
            _callActivityMap.value = emptyMap()
        }
    }

    // Cleanup resources
    override fun onCleared() {
        super.onCleared()
        try {
            contactService.cleanup()
        } catch (e: Exception) {
            android.util.Log.e("ContactsViewModel", "Error during cleanup", e)
        }
    }
} 
