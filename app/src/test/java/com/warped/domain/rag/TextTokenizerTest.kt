package com.warped.domain.rag

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TextTokenizerTest {

    @Test
    fun `folds accents and case so Spanish queries meet accented text`() {
        assertThat(TextTokenizer.tokenize("Canción ÁRBOL pingüino Niño"))
            .containsExactly("cancion", "arbol", "pinguino", "nino").inOrder()
        assertThat(TextTokenizer.tokenize("cancion")).isEqualTo(TextTokenizer.tokenize("CANCIÓN"))
    }

    @Test
    fun `drops English and Spanish stopwords and 1-char tokens`() {
        assertThat(TextTokenizer.tokenize("What is the capital of France?")).containsExactly("capital", "france")
        assertThat(TextTokenizer.tokenize("¿Cuál es la capital de Francia?")).containsExactly("capital", "francia")
        assertThat(TextTokenizer.tokenize("a b c x")).isEmpty()
    }

    @Test
    fun `stopwords can be kept`() {
        assertThat(TextTokenizer.tokenize("the cat", dropStopwords = false)).containsExactly("the", "cat")
    }

    @Test
    fun `light plural strip joins singular and plural`() {
        assertThat(TextTokenizer.tokenize("documentos")).isEqualTo(TextTokenizer.tokenize("documento"))
        assertThat(TextTokenizer.tokenize("invoices")).containsExactly("invoice")
        // Short words and double-s endings are left alone.
        assertThat(TextTokenizer.tokenize("bus class")).containsExactly("bus", "class")
    }

    @Test
    fun `splits on punctuation and keeps digits`() {
        assertThat(TextTokenizer.tokenize("error-404, v2.1; e-mail_address"))
            .containsExactly("error", "404", "v2", "mail", "address")
    }

    @Test
    fun `blank text yields no tokens`() {
        assertThat(TextTokenizer.tokenize("   \n\t ")).isEmpty()
    }
}
