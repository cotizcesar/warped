package com.warped.ui.chat.imagegen

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ImageIntentDetectorTest {

    @Test
    fun `detects explicit Spanish image commands including voice lead-ins`() {
        assertThat(ImageIntentDetector.extractPrompt("Genera una imagen de un zorro en la nieve"))
            .isEqualTo("un zorro en la nieve")
        assertThat(ImageIntentDetector.extractPrompt("Oye Warped, por favor crea una imagen de una ciudad cyberpunk"))
            .isEqualTo("una ciudad cyberpunk")
        assertThat(ImageIntentDetector.extractPrompt("Dibújame un gato astronauta"))
            .isEqualTo("gato astronauta")
        assertThat(ImageIntentDetector.extractPrompt("hazme una foto de una taza de café en madera"))
            .isEqualTo("una taza de café en madera")
        assertThat(ImageIntentDetector.extractPrompt("píntame un bosque mágico al atardecer."))
            .isEqualTo("bosque mágico al atardecer")
    }

    @Test
    fun `detects explicit English image commands and slash commands`() {
        assertThat(ImageIntentDetector.extractPrompt("Generate an image of a cozy cabin in snow"))
            .isEqualTo("a cozy cabin in snow")
        assertThat(ImageIntentDetector.extractPrompt("Hey, can you create a picture of a tiny dragon?"))
            .isEqualTo("a tiny dragon")
        assertThat(ImageIntentDetector.extractPrompt("Draw me a red panda eating ramen"))
            .isEqualTo("red panda eating ramen")
        assertThat(ImageIntentDetector.extractPrompt("/imagine neon Tokyo alley in rain"))
            .isEqualTo("neon Tokyo alley in rain")
        assertThat(ImageIntentDetector.extractPrompt("/imagen paisaje alpino al amanecer"))
            .isEqualTo("paisaje alpino al amanecer")
    }

    @Test
    fun `never misfires on normal chat questions or coding requests`() {
        assertThat(ImageIntentDetector.extractPrompt("How do I generate an image in Python?")).isNull()
        assertThat(ImageIntentDetector.extractPrompt("Cómo se genera una imagen con Stable Diffusion?")).isNull()
        assertThat(ImageIntentDetector.extractPrompt("Explain how image generation models work")).isNull()
        assertThat(ImageIntentDetector.extractPrompt("Draw a diagram in mermaid for my architecture")).isNull()
        assertThat(ImageIntentDetector.extractPrompt("Crea una imagen en SVG con código HTML")).isNull()
        assertThat(ImageIntentDetector.extractPrompt("Hola, ¿qué tal estás hoy?")).isNull()
        assertThat(ImageIntentDetector.extractPrompt("What is the weather in Madrid?")).isNull()
        assertThat(ImageIntentDetector.extractPrompt("/imagine ")).isNull()
    }
}
