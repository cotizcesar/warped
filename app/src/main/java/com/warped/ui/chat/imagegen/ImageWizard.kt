package com.warped.ui.chat.imagegen

import com.warped.data.local.imagegen.ImageTemplate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Guided "1 of N" questions for an image template (ChatGPT-style). Pure
 * state holder: the chat owns one and receives the finished prompt.
 */
class ImageWizard(private val onFinish: (template: ImageTemplate, prompt: String, summary: String) -> Unit) {
    data class State(
        val template: ImageTemplate,
        val step: Int = 0,
        /** English values that go into the prompt. */
        val values: Map<String, String> = emptyMap(),
        /** What the user picked/typed, for their chat bubble. */
        val labels: Map<String, String> = emptyMap(),
        val draft: String = "",
    ) {
        val question get() = template.questions[step]
        val total get() = template.questions.size
        val isLast get() = step == total - 1
    }

    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state.asStateFlow()

    fun start(template: ImageTemplate) {
        _state.value = State(template)
    }

    fun close() {
        _state.value = null
    }

    fun setDraft(text: String) {
        _state.value = _state.value?.copy(draft = text)
    }

    /** One-tap option: records it and moves on. */
    fun choose(label: String, value: String) {
        val s = _state.value ?: return
        advance(s.copy(values = s.values + (s.question.id to value), labels = s.labels + (s.question.id to label), draft = ""))
    }

    /** Next with the typed answer (Skip when empty). */
    fun next() {
        val s = _state.value ?: return
        val typed = s.draft.trim()
        val updated = if (typed.isEmpty()) s.copy(values = s.values - s.question.id, labels = s.labels - s.question.id)
        else s.copy(values = s.values + (s.question.id to typed), labels = s.labels + (s.question.id to typed))
        advance(updated.copy(draft = ""))
    }

    fun back() {
        val s = _state.value ?: return
        if (s.step > 0) {
            val prev = s.step - 1
            _state.value = s.copy(step = prev, draft = s.labels[s.template.questions[prev].id].orEmpty())
        }
    }

    private fun advance(s: State) {
        if (s.isLast) {
            _state.value = null
            onFinish(s.template, s.template.buildPrompt(s.values), s.template.summary(s.labels))
        } else {
            val nextStep = s.step + 1
            _state.value = s.copy(step = nextStep, draft = s.labels[s.template.questions[nextStep].id].orEmpty())
        }
    }
}
