package com.tk.quickcontacts.actions

import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * WhatsApp can accept a call request and then close without calling (for example for your own
 * number), and it reports nothing back. That shows up as this app returning to the foreground
 * moments after the launch with no new call running.
 */
internal object WhatsAppCallFallback {
    /** Returning later than this is treated as the user ending or leaving a real call. */
    private const val RETURN_WINDOW_MS = 3_000L

    /** WhatsApp closes its landing screen shortly before showing the call screen, so wait out that gap. */
    private const val SETTLE_MS = 1_000L

    /** Call right before launching the WhatsApp call. Returns a function that stops watching. */
    fun watch(context: Context, onCallNotStarted: () -> Unit): () -> Unit {
        val owner = context.findLifecycleOwner() ?: return {}
        val launchedAt = SystemClock.elapsedRealtime()
        // An unrelated call may already be running, so only a newly started one counts as success
        val wasCallActive = isCallActive(context)
        var hasLeftApp = false
        var settleJob: Job? = null

        val observer = object : LifecycleEventObserver {
            override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
                val self = this
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> {
                        hasLeftApp = true
                        settleJob?.cancel()
                    }
                    Lifecycle.Event.ON_RESUME -> {
                        // Adding the observer replays ON_RESUME before WhatsApp has opened
                        if (!hasLeftApp) return
                        if (SystemClock.elapsedRealtime() - launchedAt > RETURN_WINDOW_MS) {
                            source.lifecycle.removeObserver(self)
                            return
                        }
                        settleJob = source.lifecycleScope.launch {
                            delay(SETTLE_MS)
                            source.lifecycle.removeObserver(self)
                            if (wasCallActive || !isCallActive(context)) {
                                Log.w("WhatsAppActions", "WhatsApp closed without calling, opening chat")
                                onCallNotStarted()
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }
        owner.lifecycle.addObserver(observer)
        return { owner.lifecycle.removeObserver(observer) }
    }

    private fun isCallActive(context: Context): Boolean {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        return audioManager != null && audioManager.mode != AudioManager.MODE_NORMAL
    }

    private tailrec fun Context.findLifecycleOwner(): LifecycleOwner? = when (this) {
        is LifecycleOwner -> this
        is ContextWrapper -> baseContext.findLifecycleOwner()
        else -> null
    }
}
