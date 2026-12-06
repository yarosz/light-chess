package com.yarosz.chess

import com.thelightphone.sdk.EntryPoint
import com.thelightphone.sdk.LightEntryPoint
import com.thelightphone.sdk.shared.LightServerData
import com.thelightphone.toolmanager.ClientToolManifest
import kotlinx.coroutines.flow.StateFlow

/**
 * The Tool's one @EntryPoint (the SDK allows exactly one): it tells LightOS which of Chess's files it
 * may back up (PV51).
 *
 * [start] is for the benchmark build type only. Its `BenchInit` provider sets it before the process's
 * Application starts, so the benchmark suite (`BenchEntryPoint`, src/benchmark) runs where it did
 * when it was the entry point. In debug and release builds nothing sets it.
 */
@EntryPoint
object ChessEntryPoint : LightEntryPoint {
    @Volatile
    var start: (suspend () -> Unit)? = null

    override fun getToolManagerManifest(): ClientToolManifest = BackupCopy.manifest()

    override suspend fun onToolCreate(serverData: StateFlow<LightServerData?>) {
        start?.invoke()
    }
}
