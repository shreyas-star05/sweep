package com.sweep.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.sweep.app.ui.ThumbFetcher
import com.sweep.app.ui.ThumbKeyer

class SweepApp : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components {
                add(ThumbKeyer())
                add(ThumbFetcher.Factory())
            }
            .crossfade(true)
            .build()
}
