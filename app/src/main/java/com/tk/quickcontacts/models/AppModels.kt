package com.tk.quickcontacts.models

import com.google.gson.annotations.Expose

enum class MessagingApp {
    WHATSAPP,
    SMS,
    TELEGRAM,
    SIGNAL
}

data class CustomActions(
    @Expose
    val primaryAction: String,
    @Expose
    val secondaryAction: String,
    @Expose
    val cardLongPressAction: String? = null,
    @Expose
    val firstButtonLongPressAction: String? = null,
    @Expose
    val secondButtonTapAction: String? = null,
    @Expose
    val secondButtonLongPressAction: String? = null
)

/** How many recent calls the home screen shows before the list is expanded. */
object RecentCallsCount {
    const val MIN = 1
    const val MAX = 5
    const val DEFAULT = 2
}
