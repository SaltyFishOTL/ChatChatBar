package com.example.chatbar.data.repository

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.local.entity.PresetManifest
import java.io.File
import java.util.Collections
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.robolectric.RuntimeEnvironment

/** Synthetic model assets for real editor/management constructors, never app startup or API. */
internal class RepositoryRefreshHostFixture:AutoCloseable {
    val app=ChatBarApp()
    private val previousHandler=Thread.getDefaultUncaughtExceptionHandler()
    private val uncaught=Collections.synchronizedList(mutableListOf<Throwable>())
    private lateinit var fixtureAssets:AssetManager
    private lateinit var archive:File
    private val capture=Thread.UncaughtExceptionHandler { _,failure ->
        uncaught.add(failure)
        val output=File("build/origin-safety-evidence/REFRESH_HOST_UNCAUGHT.txt")
        runCatching {output.parentFile!!.mkdirs();output.appendText(failure.stackTraceToString()+"\n")}
    }
    init {
        try {
            Thread.setDefaultUncaughtExceptionHandler(capture)
            val runtime:Application=RuntimeEnvironment.getApplication()
            archive=File.createTempFile("refresh-synthetic-manifest-", ".zip", runtime.cacheDir)
            ZipOutputStream(archive.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("assets/presets/manifest.json"))
                zip.write(Json.encodeToString(PresetManifest.serializer(),PresetManifest(entries=emptyList())).toByteArray())
                zip.closeEntry()
            }
            fixtureAssets=AssetManager::class.java.getDeclaredConstructor().newInstance()
            val cookie=AssetManager::class.java.getDeclaredMethod("addAssetPath",String::class.java)
                .apply{isAccessible=true}.invoke(fixtureAssets,archive.absolutePath) as Int
            check(cookie>0)
            val context=object:ContextWrapper(runtime){override fun getAssets()=fixtureAssets}
            ContextWrapper::class.java.getDeclaredMethod("attachBaseContext",Context::class.java)
                .apply{isAccessible=true}.invoke(app,context)
            ChatBarApp::class.java.getDeclaredField("instance").apply{isAccessible=true}.set(null,app)
            app.applicationScope.cancel()
            ChatBarApp::class.java.getDeclaredMethod("initializeDependencies").apply{isAccessible=true}.invoke(app)
            app.presetCatalogService.javaClass.getDeclaredField("initialized").apply{isAccessible=true}.setBoolean(app.presetCatalogService,true)
            Thread.setDefaultUncaughtExceptionHandler(capture)
        } catch(failure:Throwable) {release();throw failure}
    }
    override fun close() {
        try {
            app.applicationScope.cancel()
            runCatching{app.voicePlaybackController.stop()}
            assertTrue("Unexpected uncaught failure: "+synchronized(uncaught){uncaught.joinToString("\n"){it.stackTraceToString()}},uncaught.isEmpty())
        } finally {release()}
    }
    private fun release() {
        Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        if(::fixtureAssets.isInitialized)fixtureAssets.close()
        if(::archive.isInitialized)archive.delete()
    }
}
