package com.yarosz.chess

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.textentry.LightTextEditResult
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.yarosz.chess.board.StripButton
import com.yarosz.chess.board.Wheel
import com.yarosz.chess.relay.ErrorCode
import com.yarosz.chess.relay.Feedback
import com.yarosz.chess.relay.RelayReply
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What sending one Beta feedback message came to (PV76). */
sealed interface FeedbackResult {
    data object Sent : FeedbackResult

    /** `429 rate_limited`: the Relay's usual limits. */
    data object RateLimited : FeedbackResult

    /** Any other refusal, `bad_request` included. */
    data object Refused : FeedbackResult

    /** No answer: offline, a timeout, a 5xx. [reach] chooses the words (PV41). */
    data class Unreachable(val reach: Reach) : FeedbackResult

    companion object {
        fun of(reply: RelayReply<Unit>, reach: Reach): FeedbackResult = when (reply) {
            is RelayReply.Ok -> Sent
            is RelayReply.Refused -> if (reply.error.code == ErrorCode.RATE_LIMITED) RateLimited else Refused
            is RelayReply.Unreachable -> Unreachable(reach)
        }
    }
}

/** Where Beta feedback is (PV76): typing in LightOS's editor, the review page, sending, or sent. */
sealed interface FeedbackStep {
    data object Typing : FeedbackStep

    /** The review page: exactly what SEND sends, and why the last SEND didn't ([failed]). */
    data class Review(val feedback: Feedback, val failed: FeedbackResult? = null) : FeedbackStep {
        val tooLong: Boolean get() = feedback.message.length > Feedback.MAX_CHARS
    }

    data class Sending(val feedback: Feedback) : FeedbackStep

    data object Sent : FeedbackStep
}

/**
 * Beta feedback's steps (PV76), apart from the screens so `BetaFeedbackTest` drives them. The player's
 * words, trimmed, become a [Feedback] with [version] and the [features] on; only [send], the review
 * page's SEND, hands it to the Relay, once per press, with no retry of its own.
 */
class FeedbackFlow(private val features: () -> List<BetaFeature>, private val version: String = UiCopy.VERSION) {
    private val steps = MutableStateFlow<FeedbackStep>(FeedbackStep.Typing)
    val step: StateFlow<FeedbackStep> = steps

    /** The editor's text, kept so back from the review page edits it. */
    var draft = ""
        private set

    /** The editor's text submitted: the review page, or the editor again for an empty message. */
    fun typed(text: String) {
        draft = text
        val message = text.trim()
        steps.value = if (message.isEmpty()) FeedbackStep.Typing else FeedbackStep.Review(Feedback(message, version, features().map { it.wire }))
    }

    /** The review page left by Back: the editor, on the same words. Nothing is sent. */
    fun edit() {
        if (steps.value is FeedbackStep.Review) steps.value = FeedbackStep.Typing
    }

    suspend fun send(send: suspend (Feedback) -> FeedbackResult) {
        val review = steps.value as? FeedbackStep.Review ?: return
        if (review.tooLong) return
        steps.value = FeedbackStep.Sending(review.feedback)
        val result = send(review.feedback)
        steps.value = if (result == FeedbackResult.Sent) FeedbackStep.Sent else FeedbackStep.Review(review.feedback, result)
    }
}

/** The review page's lines (PV76): the request body's three fields, each beta feature by its display name. */
object FeedbackReview {
    fun lines(feedback: Feedback): List<String> =
        listOf(feedback.message, UiCopy.feedbackVersion(feedback.version)) +
            feedback.features.map { wire -> UiCopy.feedbackFeature(checkNotNull(BetaFeature.ofWire(wire))) }
}

class BetaFeedbackViewModel(private val friends: FriendOwner, beta: BetaOwner) : WheelViewModel<Unit>() {
    val flow = FeedbackFlow(beta::features)

    /** LightOS's editor is open: this page coming back into view meanwhile (its own return) opens no second one. */
    var editing = false

    override fun onWheel(key: Wheel): Boolean = false

    /** SEND, in this page's scope, so leaving the review page mid-send still shows how it ended. */
    fun send() {
        viewModelScope.launch { flow.send(friends::sendFeedback) }
    }
}

/**
 * Beta feedback (PV76), a place under Home while beta is on: LightOS's editor for the message, then
 * the review page ([FeedbackReviewScreen]) with exactly what SEND sends, then "Sent" here. Each time
 * this page is in view, the step decides: typing opens the editor, a review opens the review page.
 * The review page is a screen of its own, so Back from it, the arrow or the system's, comes here on
 * the same words and the editor opens again. Cancelling the editor leaves Beta feedback. Nothing is
 * sent before SEND.
 */
class BetaFeedbackScreen(sealedActivity: SealedLightActivity) : LightScreen<Unit, BetaFeedbackViewModel>(sealedActivity) {

    override val viewModelClass: Class<BetaFeedbackViewModel>
        get() = BetaFeedbackViewModel::class.java

    private val friends: FriendOwner by lazy { checkNotNull(FriendOwner.of(lightContext)) { "Play online is off" } }

    override fun createViewModel() = BetaFeedbackViewModel(friends, BetaOwner.of(lightContext.filesDir))

    private fun type() {
        val vm = viewModel
        val flow = vm.flow
        vm.editing = true
        editText(title = UiCopy.BETA_FEEDBACK, text = flow.draft, submitLabel = ActionBarLayout.label(UiCopy.NEXT)) { result ->
            vm.editing = false
            if (result !is LightTextEditResult.Submitted) return@editText goBack()
            flow.typed(result.text)
            if (flow.step.value == FeedbackStep.Typing) type()
        }
    }

    @Composable
    override fun Content() {
        val vm = viewModel
        val step by vm.flow.step.collectAsState()
        LaunchedEffect(step) {
            when (step) {
                FeedbackStep.Typing -> if (!vm.editing) type()
                is FeedbackStep.Review -> navigateTo({ FeedbackReviewScreen(it, vm.flow, vm::send) })
                is FeedbackStep.Sending, FeedbackStep.Sent -> {}
            }
        }
        FeedbackPage(step, ::goBack, vm::send)
    }
}

/** The review page's view model: the page popped by Back, the arrow or the system's, edits the message. */
class FeedbackReviewViewModel(private val flow: FeedbackFlow) : WheelViewModel<Unit>() {
    override fun onWheel(key: Wheel): Boolean = false

    override fun onCleared() = flow.edit()
}

/** Beta feedback's review page (PV76): what SEND sends; once sent, back to [BetaFeedbackScreen], which says so. */
class FeedbackReviewScreen(
    sealedActivity: SealedLightActivity,
    private val flow: FeedbackFlow,
    private val send: () -> Unit,
) : LightScreen<Unit, FeedbackReviewViewModel>(sealedActivity) {

    override val viewModelClass: Class<FeedbackReviewViewModel>
        get() = FeedbackReviewViewModel::class.java

    override fun createViewModel() = FeedbackReviewViewModel(flow)

    @Composable
    override fun Content() {
        val step by flow.step.collectAsState()
        LaunchedEffect(step) { if (step == FeedbackStep.Sent) goBack() }
        FeedbackPage(step, ::goBack, send)
    }
}

/** Beta feedback's page for [step]: the review, Sending, or Sent; nothing while the editor is up. */
@Composable
private fun FeedbackPage(step: FeedbackStep, back: () -> Unit, send: () -> Unit) {
    val themeColors by LightThemeController.colors.collectAsState()
    LightTheme(colors = themeColors) {
        Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
            LightTopBar(
                leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = back, contentDescription = UiCopy.BACK_DESCRIPTION),
                center = LightTopBarCenter.Text(UiCopy.BETA_FEEDBACK),
            )
            LightScrollView(Modifier.weight(1f).fillMaxWidth()) {
                when (step) {
                    FeedbackStep.Typing -> {}
                    is FeedbackStep.Review -> FeedbackLines(step.feedback, step.failed, step.tooLong)
                    is FeedbackStep.Sending -> FeedbackLines(step.feedback, null, tooLong = false)
                    FeedbackStep.Sent -> MenuLine(UiCopy.FEEDBACK_SENT)
                }
            }
            when (step) {
                is FeedbackStep.Review -> ActionBar(listOf(StripButton(UiCopy.SEND, enabled = !step.tooLong, onClick = send)))
                is FeedbackStep.Sending -> ActionBar(listOf(StripButton(UiCopy.SENDING, enabled = false) {}))
                else -> {}
            }
        }
    }
}

@Composable
private fun FeedbackLines(feedback: Feedback, failed: FeedbackResult?, tooLong: Boolean) {
    MenuLine(UiCopy.FEEDBACK_REVIEW, lighten = true)
    for ((i, line) in FeedbackReview.lines(feedback).withIndex()) MenuLine(line, lighten = i > 0)
    if (tooLong) MenuLine(UiCopy.feedbackTooLong(feedback.message.length), lighten = true)
    failed?.let { MenuLine(UiCopy.feedbackFailed(it), lighten = true) }
}
