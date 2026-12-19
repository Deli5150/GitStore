package com.deltaapps.gitstore

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import coil3.svg.SvgDecoder
import com.deltaapps.gitstore.data.GitHubClient
import com.deltaapps.gitstore.data.Prefs
import com.deltaapps.gitstore.data.UpdateNotifier

class GitStoreApp : Application(), SingletonImageLoader.Factory {
    val prefs: Prefs by lazy { Prefs(this) }
    val github: GitHubClient by lazy { GitHubClient(cacheDir) { prefs.token } }

    override fun onCreate() {
        super.onCreate()
        UpdateNotifier.createChannel(this)
        UpdateNotifier.schedule(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(SvgDecoder.Factory()) }
            .crossfade(true)
            .build()
}
