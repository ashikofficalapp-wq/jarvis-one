package com.jarvis.assistant.tools

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Translucent proxy activity for two app-side gates that the model cannot
 * forge:
 *  1. runtime permission requests from background tool calls, and
 *  2. user confirmation dialogs for risky actions (risky tap, call, SMS,
 *     no-label field). A model-supplied user_confirmed flag is never trusted;
 *     only a real tap on "Allow" here confirms.
 *
 * Every wait is bounded: a permission or confirmation that is not answered
 * within [TIMEOUT_MS] resolves false (fail closed), the activity is finished,
 * and the pending entry is dropped, so the tool queue can never hang forever
 * on an unanswered prompt. [cancelAllPending] (user stop) resolves every
 * pending wait false at once.
 */
class PermissionProxyActivity : Activity() {

    private var requestId: Int = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestId = intent.getIntExtra(EXTRA_REQUEST_ID, -1)
        if (requestId == -1) {
            finish()
            return
        }
        liveActivities[requestId] = this
        when (intent.getStringExtra(EXTRA_MODE)) {
            MODE_CONFIRM -> {
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                    .ifBlank { "Jarvis confirmation" }
                val message = intent.getStringExtra(EXTRA_MESSAGE).orEmpty()
                AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(message)
                    .setCancelable(false)
                    .setPositiveButton("Allow") { _, _ -> complete(true) }
                    .setNegativeButton("Cancel") { _, _ -> complete(false) }
                    .setOnDismissListener { /* completion handled by buttons/timeout */ }
                    .show()
            }
            else -> {
                val permissions = intent.getStringArrayExtra(EXTRA_PERMISSIONS)
                if (permissions.isNullOrEmpty()) {
                    complete(false)
                    return
                }
                ActivityCompat.requestPermissions(this, permissions, REQUEST_CODE)
            }
        }
    }

    private fun complete(granted: Boolean) {
        pendingRequests.remove(requestId)?.complete(granted)
        if (!isFinishing) finish()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults.all {
            it == PackageManager.PERMISSION_GRANTED
        }
        complete(granted)
    }

    override fun onDestroy() {
        liveActivities.remove(requestId)
        if (requestId != -1) {
            // Destroyed without an answer (system kill, timeout finish, user
            // stop): fail closed, never leave a waiter hanging.
            pendingRequests.remove(requestId)?.complete(false)
        }
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_REQUEST_ID = "request_id"
        private const val EXTRA_PERMISSIONS = "permissions"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_MESSAGE = "message"
        private const val MODE_CONFIRM = "confirm"
        private const val REQUEST_CODE = 4201
        private const val TIMEOUT_MS = 30_000L

        private val nextId = AtomicInteger(1)
        private val pendingRequests = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
        private val liveActivities = ConcurrentHashMap<Int, Activity>()
        private val mutex = Mutex()

        /** Resolve every pending permission/confirmation false and close its
         *  activity. Called when the user stops the task. */
        fun cancelAllPending() {
            val ids = pendingRequests.keys.toList()
            for (id in ids) {
                pendingRequests.remove(id)?.complete(false)
                runCatching { liveActivities.remove(id)?.finish() }
            }
        }

        private suspend fun awaitAnswer(
            context: Context,
            buildIntent: (Int) -> Intent
        ): Boolean {
            return mutex.withLock {
                val id = nextId.getAndIncrement()
                val deferred = CompletableDeferred<Boolean>()
                pendingRequests[id] = deferred
                val started = runCatching {
                    context.startActivity(buildIntent(id))
                    true
                }.getOrDefault(false)
                if (!started) {
                    pendingRequests.remove(id)
                    return@withLock false
                }
                val answer = withTimeoutOrNull(TIMEOUT_MS) { deferred.await() }
                if (answer == null) {
                    // Timed out: drop the waiter and close the prompt so a
                    // late tap can never confirm a later, different action.
                    pendingRequests.remove(id)?.complete(false)
                    runCatching { liveActivities.remove(id)?.finish() }
                    false
                } else {
                    answer
                }
            }
        }

        suspend fun ensurePermissions(context: Context, permissions: Array<String>): Boolean {
            val missing = permissions.filter {
                ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isEmpty()) return true
            return awaitAnswer(context) { id ->
                Intent(context, PermissionProxyActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(EXTRA_REQUEST_ID, id)
                    putExtra(EXTRA_PERMISSIONS, missing.toTypedArray())
                }
            }
        }

        /**
         * App-side confirmation for a risky action. Returns true only if the
         * user taps Allow on the on-screen dialog within the timeout. The
         * description is shown to the user only; it is never logged.
         */
        suspend fun ensureConfirmation(
            context: Context,
            title: String,
            message: String
        ): Boolean {
            return awaitAnswer(context) { id ->
                Intent(context, PermissionProxyActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(EXTRA_REQUEST_ID, id)
                    putExtra(EXTRA_MODE, MODE_CONFIRM)
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_MESSAGE, message)
                }
            }
        }
    }
}
