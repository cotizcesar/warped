package com.warped.data.local.imagegen

import com.google.common.truth.Truth.assertThat
import com.warped.ui.chat.imagegen.ImageWizard
import org.junit.jupiter.api.Test
import java.util.Locale

class ImageTemplatesTest {
    @Test
    fun `every recipe slot has a question and ids are unique`() {
        assertThat(ImageTemplates.ALL.map { it.id }).containsNoDuplicates()
        ImageTemplates.ALL.forEach { t ->
            val slots = Regex("\\{(\\w+)\\}").findAll(t.recipe).map { it.groupValues[1] }.toSet()
            assertThat(slots).isEqualTo(t.questions.map { it.id }.toSet())
            assertThat(t.buildPrompt(emptyMap())).doesNotContain("{")
        }
    }

    @Test
    fun `wizard collects chips and typed answers, skips use defaults`() {
        var result: Triple<String, String, String>? = null
        val wizard = ImageWizard { t, prompt, summary -> result = Triple(t.id, prompt, summary) }
        val t = ImageTemplates.byId("illustration")!!
        wizard.start(t)
        wizard.setDraft("agua")
        wizard.next() // typed
        wizard.choose("Una escena o paisaje", "a scenic landscape")
        wizard.next() // skip style → default
        assertThat(wizard.state.value).isNull()
        val (id, prompt, summary) = result!!
        assertThat(id).isEqualTo("illustration")
        assertThat(prompt).isEqualTo(
            "illustration of a scenic landscape expressing agua, soft watercolor painting, clear composition, harmonious colors, high quality"
        )
        assertThat(summary).contains("agua")
        assertThat(summary).contains("Una escena o paisaje")
        assertThat(t.summary(mapOf("idea" to "agua"), Locale("es"))).startsWith("Ilustración")
    }

    @Test
    fun `back restores the previous answer for editing`() {
        val wizard = ImageWizard { _, _, _ -> }
        wizard.start(ImageTemplates.byId("poster")!!)
        wizard.setDraft("a red poppy"); wizard.next()
        wizard.back()
        assertThat(wizard.state.value!!.step).isEqualTo(0)
        assertThat(wizard.state.value!!.draft).isEqualTo("a red poppy")
    }
}
