package com.abufaisal.nutday.di

import android.content.Context
import androidx.room.Room
import com.abufaisal.nutday.data.db.ExportDao
import com.abufaisal.nutday.data.db.NutDayDatabase
import com.abufaisal.nutday.data.db.ProjectDao
import com.abufaisal.nutday.data.project.OverlaySaver
import com.abufaisal.nutday.data.project.ProjectRepository
import com.abufaisal.nutday.media.VideoExporter
import com.abufaisal.nutday.stickers.ImportedStickerRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): NutDayDatabase =
        Room.databaseBuilder(context, NutDayDatabase::class.java, "nutday.db")
            .addMigrations(NutDayDatabase.MIGRATION_1_2)
            .build()

    @Provides
    fun provideProjectDao(database: NutDayDatabase): ProjectDao = database.projectDao()

    @Provides
    fun provideExportDao(database: NutDayDatabase): ExportDao = database.exportDao()

    @Provides
    fun provideOverlaySaver(repository: ProjectRepository): OverlaySaver = repository

    @Provides
    @Singleton
    fun provideVideoExporter(
        @ApplicationContext context: Context,
        importedStickers: ImportedStickerRepository,
    ): VideoExporter = VideoExporter(context.applicationContext, importedStickers)
}
