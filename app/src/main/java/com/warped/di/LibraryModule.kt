package com.warped.di

import com.warped.data.library.LibraryRepositoryImpl
import com.warped.domain.rag.ChunkReranker
import com.warped.domain.repository.LibraryRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Library RAG bindings (feature module, per AGENTS.md "Hilt modules per feature"). */
@Module
@InstallIn(SingletonComponent::class)
abstract class LibraryModule {

    @Binds
    @Singleton
    abstract fun bindLibraryRepository(impl: LibraryRepositoryImpl): LibraryRepository

    companion object {
        /** Lexical-only by default; swap in an embedding reranker here later. */
        @Provides
        fun provideChunkReranker(): ChunkReranker = ChunkReranker.NONE
    }
}
