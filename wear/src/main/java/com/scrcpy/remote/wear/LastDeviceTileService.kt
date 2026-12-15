package com.scrcpy.remote.wear

import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material.Chip
import androidx.wear.protolayout.material.ChipColors
import androidx.wear.protolayout.material.Text
import androidx.wear.protolayout.material.Typography
import androidx.wear.protolayout.material.layouts.PrimaryLayout
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * Wear OS Tile that shows the last connected phone and launches [WearMainActivity] with
 * [WearMainActivity.EXTRA_AUTO_CONNECT_LAST] on tap.
 */
class LastDeviceTileService : TileService() {

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val task = object : java.util.concurrent.FutureTask<TileBuilders.Tile>({
            buildTile(requestParams)
        }) {
            private val listeners = mutableListOf<Pair<Runnable, Executor>>()
            override fun done() {
                synchronized(listeners) {
                    listeners.forEach { (r, e) -> e.execute(r) }
                    listeners.clear()
                }
            }
            fun addFutureListener(listener: Runnable, executor: Executor) {
                synchronized(listeners) {
                    if (isDone) executor.execute(listener) else listeners.add(listener to executor)
                }
            }
        }
        val future = object : ListenableFuture<TileBuilders.Tile>, java.util.concurrent.Future<TileBuilders.Tile> by task {
            override fun addListener(listener: Runnable, executor: Executor) = task.addFutureListener(listener, executor)
        }
        ioExecutor.execute(task)
        return future
    }

    private fun buildTile(requestParams: RequestBuilders.TileRequest): TileBuilders.Tile {
        val prefs = getSharedPreferences(WearMainViewModel.PREFS_NAME, Context.MODE_PRIVATE)
        val lastDeviceName = prefs.getString(WearMainViewModel.KEY_LAST_DEVICE_NAME, null)
            ?.takeIf { it.isNotBlank() }
        val deviceLabel = lastDeviceName ?: "Open Scrcpy"

        val clickable = ModifiersBuilders.Clickable.Builder()
            .setId("connect_last")
            .setOnClick(
                ActionBuilders.LaunchAction.Builder()
                    .setAndroidActivity(
                        ActionBuilders.AndroidActivity.Builder()
                            .setPackageName(packageName)
                            .setClassName(WearMainActivity::class.java.name)
                            .addKeyToExtraMapping(
                                WearMainActivity.EXTRA_AUTO_CONNECT_LAST,
                                ActionBuilders.booleanExtra(lastDeviceName != null),
                            )
                            .build(),
                    )
                    .build(),
            )
            .build()

        val deviceParams = requestParams.deviceConfiguration
        val chip = Chip.Builder(this, clickable, deviceParams)
            .setPrimaryLabelContent(deviceLabel)
            .setSecondaryLabelContent(if (lastDeviceName != null) "Tap to connect" else "Choose a device")
            .setChipColors(ChipColors(argb(0xFF00695C.toInt()), argb(0xFFFFFFFF.toInt())))
            .build()

        val layout = PrimaryLayout.Builder(deviceParams)
            .setPrimaryLabelTextContent(
                Text.Builder(this, "Scrcpy Remote")
                    .setTypography(Typography.TYPOGRAPHY_CAPTION1)
                    .setColor(argb(0xFFB2DFDB.toInt()))
                    .build(),
            )
            .setContent(chip)
            .build()

        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setTileTimeline(
                TimelineBuilders.Timeline.Builder()
                    .addTimelineEntry(
                        TimelineBuilders.TimelineEntry.Builder()
                            .setLayout(
                                LayoutElementBuilders.Layout.Builder()
                                    .setRoot(layout)
                                    .build(),
                            )
                            .build(),
                    )
                    .build(),
            )
            .build()

        return tile
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> =
        immediateFuture(
            ResourceBuilders.Resources.Builder()
                .setVersion(RESOURCES_VERSION)
                .build(),
        )

    private fun <T> immediateFuture(value: T): ListenableFuture<T> = object : ListenableFuture<T> {
        override fun cancel(mayInterruptIfRunning: Boolean) = false
        override fun isCancelled() = false
        override fun isDone() = true
        override fun get(): T = value
        override fun get(timeout: Long, unit: TimeUnit): T = value
        override fun addListener(listener: Runnable, executor: Executor) = executor.execute(listener)
    }

    private companion object {
        const val RESOURCES_VERSION = "1"
        val ioExecutor: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor()
    }
}
