package com.warped.data.local.download

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class PartialFileDetectionTest {

    @Test
    fun `registered models are never partial`() {
        val partial = detectPartialFiles(
            fileNames = listOf("gemma.litertlm", "smol.task"),
            registeredFileNames = setOf("gemma.litertlm", "smol.task"),
            activeFileNames = emptySet(),
        )
        assertThat(partial).isEmpty()
    }

    @Test
    fun `unregistered files with no active download are partial`() {
        val partial = detectPartialFiles(
            fileNames = listOf("gemma.litertlm", "paused.litertlm", "interrupted.task"),
            registeredFileNames = setOf("gemma.litertlm"),
            activeFileNames = emptySet(),
        )
        assertThat(partial).containsExactly("paused.litertlm", "interrupted.task")
    }

    @Test
    fun `files being written by an active download are kept`() {
        val partial = detectPartialFiles(
            fileNames = listOf("running.litertlm", "paused.litertlm"),
            registeredFileNames = emptySet(),
            activeFileNames = setOf("running.litertlm"),
        )
        assertThat(partial).containsExactly("paused.litertlm")
    }

    @Test
    fun `leftover import temp files are partial`() {
        val partial = detectPartialFiles(
            fileNames = listOf("gemma.litertlm.importing"),
            registeredFileNames = setOf("gemma.litertlm"),
            activeFileNames = emptySet(),
        )
        assertThat(partial).containsExactly("gemma.litertlm.importing")
    }

    @Test
    fun `hidden and blank names are ignored`() {
        val partial = detectPartialFiles(
            fileNames = listOf(".nomedia", ""),
            registeredFileNames = emptySet(),
            activeFileNames = emptySet(),
        )
        assertThat(partial).isEmpty()
    }

    @Test
    fun `checkpoints are orphaned unless active or registered`() {
        assertThat(isOrphanCheckpoint("repo/x/paused.litertlm", emptySet(), emptySet())).isTrue()
        assertThat(isOrphanCheckpoint("repo/x/run.litertlm", emptySet(), setOf("run.litertlm"))).isFalse()
        assertThat(isOrphanCheckpoint("done.litertlm", setOf("done.litertlm"), emptySet())).isFalse()
    }
}
