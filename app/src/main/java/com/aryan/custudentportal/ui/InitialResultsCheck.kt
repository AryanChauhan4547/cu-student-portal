package com.aryan.custudentportal.ui

import com.aryan.custudentportal.domain.CuimsOrigin
import com.aryan.custudentportal.domain.LoginDetect

/** Foreground presentation only: never creates a session, changes a saved record, or submits a form. */
internal data class InitialResultsCheck(
    val attempt: Long = 0L,
    val stage: Stage = Stage.CHECKING
) {
    enum class Stage { CHECKING, HUMAN_STEP, VERIFIED, RETRY_AVAILABLE }
    val humanStepActive get() = stage == Stage.HUMAN_STEP
    val retryAvailable get() = stage == Stage.RETRY_AVAILABLE
    fun accepts(token: Long) = token == attempt && !retryAvailable

    /** Only an explicit tap starts another clock. Navigation and polling never extend it. */
    fun retry() = InitialResultsCheck(attempt + 1,
        if (stage == Stage.HUMAN_STEP) Stage.HUMAN_STEP else Stage.CHECKING)

    fun showHumanStep(token: Long) =
        if (accepts(token)) copy(stage = Stage.HUMAN_STEP) else this

    fun observe(token: Long, currentUrl: String?, signal: LoginDetect.Signals): InitialResultsCheck {
        if (!accepts(token) || signal.url != currentUrl || CuimsOrigin.host(currentUrl) == null) return this
        return when {
            LoginDetect.requiresSignIn(signal) -> showHumanStep(token)
            LoginDetect.isLoggedIn(signal) -> copy(stage = Stage.VERIFIED)
            else -> this
        }
    }

    fun timedOut(token: Long) =
        if (token == attempt && stage == Stage.CHECKING) copy(stage = Stage.RETRY_AVAILABLE) else this

    // A WebResourceRequest carries a URL, but no navigation generation. After an explicit
    // retry a late failure for the very same URL is ambiguous: leave the current attempt
    // alone and let its own document signals or deadline decide.
    fun acceptsEarlyLoadFailure() = attempt == 0L && stage == Stage.CHECKING

    companion object {
        const val DEADLINE_MS = 15_000L
        // A 401/403/429 can itself carry the university's interactive challenge. Don't
        // replace that response on status alone; visible signals and the deadline still apply.
        fun isHardHttpFailure(code: Int) = code == 404 || code == 410 || code in 500..599

        private val unavailableText = Regex(
            """(?i)\b(service (temporarily )?unavailable|temporarily unavailable|internal server error|bad gateway|gateway time[ -]?out|page not found|404 not found|page has been removed)\b"""
        )
        /** A status alone cannot tell us whether the response actually contains a human step. */
        fun confirmsUnavailableResponse(code: Int, signal: LoginDetect.Signals): Boolean =
            isHardHttpFailure(code) && !LoginDetect.requiresSignIn(signal) && !LoginDetect.isLoggedIn(signal) &&
                unavailableText.containsMatchIn(signal.text)
    }
}
