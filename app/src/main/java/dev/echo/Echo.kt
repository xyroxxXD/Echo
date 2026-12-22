package dev.echo

import android.app.Application
import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.echo.data.local.*
import javax.inject.Singleton

@HiltAndroidApp
class Echo : Application(), coil.ImageLoaderFactory {
    @javax.inject.Inject lateinit var downloads: dev.echo.data.remote.Downloads
    @javax.inject.Inject lateinit var server: dev.echo.data.remote.Navidrome

    override fun newImageLoader() =
        coil.ImageLoader.Builder(this).components { add(ArtworkFetcher()) }.build()
}

@Module
@InstallIn(SingletonComponent::class)
object Storage {
    @Provides
    fun engine(value: dev.echo.playback.Playback): dev.echo.data.repository.PlaybackRepository =
        value

    @Provides
    @Singleton
    fun dao(@ApplicationContext context: Context): LibraryDao =
        Room.databaseBuilder(context, EchoDb::class.java, "echo.db").build().library()
}
