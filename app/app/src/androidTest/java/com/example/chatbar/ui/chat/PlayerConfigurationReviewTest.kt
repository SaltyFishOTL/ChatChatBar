package com.example.chatbar.ui.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.content.ContextWrapper
import android.system.Os
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.domain.chat.PlayerAvatarDraftResources
import com.example.chatbar.domain.chat.SaveSlotPackageStorage
import com.example.chatbar.domain.chat.SaveSlotRestoreJournal
import com.example.chatbar.domain.backup.LocalDataMaintenance
import com.example.chatbar.domain.card.CharacterMediaCleanup
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.repository.ChatRepository
import com.example.chatbar.data.repository.SettingsRepository
import com.example.chatbar.data.repository.SaveSlotRepository
import com.example.chatbar.ui.components.*
import com.example.chatbar.ui.kit.ChatBarTheme
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PlayerConfigurationReviewTest {
    @get:Rule val rule=createAndroidComposeRule<ComponentActivity>()

    @Test fun staleCardBindingCanBeReplacedDirectlyForAvatarAndAppearance() {
        val old=PlayerCharacterReference("old-card","old-person")
        val card=CharacterCard("current-card","当前卡",characters=listOf(CharacterInfo("new-person","新卡人物",imagePrompt="green_eyes")),createdAt=1,updatedAt=1)
        var avatar by mutableStateOf(PlayerAvatar(PlayerAvatarSource.CHARACTER,character=old))
        var profile by mutableStateOf(PlayerImageProfile(character=old,positivePrompt="silver_hair",negativePrompt="red_eyes"))
        var changes=0
        val resources=PlayerAvatarDraftResources(File(rule.activity.cacheDir,"picker-${UUID.randomUUID()}"))
        try {
            rule.setContent { ChatBarTheme { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                PlayerConfigurationFields(avatar,{avatar=it!!;changes++},profile,{profile=it!!;changes++},listOf(card),true,"synthetic",resources)
            } } }
            rule.waitForIdle(); assertEquals(0,changes); assertEquals(old,avatar.character);assertEquals(old,profile.character)
            rule.onAllNodesWithText("原绑定已不可用；请选择人物或取消绑定。").assertCountEquals(2)
            rule.onAllNodesWithText("请选择").onFirst().performScrollTo().performClick()
            rule.onNode(hasText("新卡人物") and hasAnyAncestor(isDialog())).assertIsDisplayed().performClick()
            rule.runOnIdle { assertEquals(PlayerCharacterReference(card.id,"new-person"),avatar.character);assertEquals(old,profile.character) }
            rule.onAllNodesWithText("请选择").onFirst().performScrollTo().performClick()
            rule.onNode(hasText("新卡人物") and hasAnyAncestor(isDialog())).assertIsDisplayed().performClick()
            rule.runOnIdle {
                assertEquals(PlayerCharacterReference(card.id,"new-person"),profile.character)
                assertEquals("silver_hair",profile.positivePrompt);assertEquals("red_eyes",profile.negativePrompt);assertEquals(2,changes)
            }
        } finally { resources.close() }
    }

    @Test fun screenshotMeasurementAndPngRetainTheSamePlayerAvatarAsTheChatBubble(): Unit = runBlocking {
        val file=File(rule.activity.cacheDir,"avatar-${UUID.randomUUID()}.png")
        val color=Color.rgb(230,29,15)
        Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888).also { bitmap ->
            bitmap.eraseColor(color);file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
        }
        val message=ChatMessage(id="user",sessionId="synthetic",role=MessageRole.USER,content="synthetic short text",createdAt=1,updatedAt=1)
        var normalAvatarPath by mutableStateOf<String?>(file.absolutePath)
        try {
            rule.setContent { ChatBarTheme {
                val width=with(LocalDensity.current) { 720.toDp() }
                Column(Modifier.width(width).testTag("normal-bubble").padding(horizontal=12.dp)) {
                    ChatBubble(message=message,playerAvatarPath=normalAvatarPath,renderPlayerName="synthetic",showActions=false)
                }
            } }
            rule.waitForIdle()
            rule.waitUntil(10_000) {
                runCatching {
                    val probe=rule.onNodeWithTag("normal-bubble").captureToImage().asAndroidBitmap()
                    val ready=countColor(probe,color)>50
                    probe.recycle()
                    ready
                }.getOrDefault(false)
            }
            val normal=rule.onNodeWithTag("normal-bubble").captureToImage().asAndroidBitmap()
            assertEquals("normal and export must use the same complete outer width",720,normal.width)
            assertTrue("normal chat avatar visible",countColor(normal,color)>50)
            // Reflection permits the very same test to exercise the pre-field request as a negative control.
            // It never fabricates the exported pixels or changes production rendering.
            val constructor=ChatLongScreenshotRequest::class.java.constructors.single { !it.isSynthetic }
            val args=mutableListOf<Any?>("synthetic",listOf(message),null,720,1f,"player-review-${UUID.randomUUID()}.png",
                "synthetic","",null,emptyList<ChatBubbleCharacterAvatar>(),true,emptyMap<String,Any>(),emptySet<String>(),emptyMap<String,Boolean>())
            if(constructor.parameterCount==args.size+1)args.add(file.absolutePath)
            val request=constructor.newInstance(*args.toTypedArray()) as ChatLongScreenshotRequest
            val measured=measureChatLongScreenshotHeight(rule.activity,request)
            val png=renderChatLongScreenshot(rule.activity,request)
            val exported=BitmapFactory.decodeFile(png.absolutePath)
            assertTrue("long screenshot must preserve player avatar pixels",countColor(exported,color)>50)
            assertEquals(720,exported.width);assertEquals(measured,exported.height)
            assertEquals(colorBounds(normal,color).first,colorBounds(exported,color).first)
            assertEquals(colorBounds(normal,color).second,colorBounds(exported,color).second)
            val noAvatarArgs=args.toMutableList()
            if(noAvatarArgs.size==15)noAvatarArgs[14]=null
            val noAvatar=constructor.newInstance(*noAvatarArgs.toTypedArray()) as ChatLongScreenshotRequest
            val withoutAvatarHeight=measureChatLongScreenshotHeight(rule.activity,noAvatar)
            rule.runOnIdle { normalAvatarPath=null }
            val normalWithout=rule.onNodeWithTag("normal-bubble").captureToImage().asAndroidBitmap()
            assertTrue("avatar and its spacing must be included in measured height",measured>withoutAvatarHeight)
            assertEquals("same avatar and vertical gap in chat and export",normal.height-normalWithout.height,measured-withoutAvatarHeight)
            normalWithout.recycle()
            exported.recycle();normal.recycle()
        } finally { file.delete() }
    }

    @Test fun anArchiveRetainsSharedAvatarUntilItsLastReferenceIsDeleted(): Unit = runBlocking {
        withSyntheticStore { root,storage,ctx ->
            val image=File(root,"images/player_avatar_shared.img").apply { parentFile!!.mkdirs();writeText("synthetic-shared") }
            val avatar=PlayerAvatar(PlayerAvatarSource.IMAGE,image.absolutePath)
            val settings=SettingsRepository(storage);val chats=ChatRepository(storage)
            val slots=SaveSlotRepository(storage,SaveSlotPackageStorage(ctx))
            settings.savePlayerSetting(PlayerSetting(playerAvatar=avatar))
            chats.createSession(ChatSession(id="session",characterCardId="card",title="synthetic",playerAvatar=avatar,createdAt=1,updatedAt=1))
            slots.save(SaveSlot(id="archive",sessionId="session",name="synthetic",playerAvatar=avatar,createdAt=1))
            settings.savePlayerSetting(settings.getPlayerSetting().copy(playerAvatar=null));assertTrue(image.exists())
            chats.deleteSessionRecord("session");assertTrue("archive still owns its image",image.exists())
            slots.delete("archive");assertFalse("last archive reference released",image.exists())
        }
    }

    @Test fun aRealWriteFailureKeepsTheOldImageAndTheRetryableDraft(): Unit = runBlocking {
        withSyntheticStore { root,storage,_ ->
            val old=File(root,"images/player_avatar_old.img").apply { parentFile!!.mkdirs();writeText("old") }
            val next=File(root,"images/player_avatar_next.img").apply { writeText("next") }
            val chats=ChatRepository(storage)
            val before=ChatSession(id="session",characterCardId="card",title="synthetic",playerAvatar=PlayerAvatar(PlayerAvatarSource.IMAGE,old.absolutePath),createdAt=1,updatedAt=1)
            val draft=before.copy(playerAvatar=PlayerAvatar(PlayerAvatarSource.IMAGE,next.absolutePath))
            chats.createSession(before)
            val editor=PlayerAvatarDraftResources(File(root,"images"));editor.retainSelection(draft.playerAvatar)
            val directory=File(root,"entities/chat_sessions")
            try {
                Os.chmod(directory.absolutePath,365) // 0555, only this synthetic record directory.
                assertTrue("real JSON replacement must fail",runCatching { chats.saveSessionSettingsDraft(before,draft) }.isFailure)
                assertEquals("old",old.readText());assertEquals("next",next.readText())
                assertEquals(old.absolutePath,ChatRepository(JsonFileStorage(ctxFor(root))).getSession("session")!!.playerAvatar!!.imagePath)
                Os.chmod(directory.absolutePath,493)
                chats.saveSessionSettingsDraft(before,draft)
                kotlinx.coroutines.withTimeout(10_000) { while(old.exists()) kotlinx.coroutines.delay(10) }
                assertFalse(old.exists());assertEquals("next",next.readText())
            } finally { Os.chmod(directory.absolutePath,493);editor.close() }
        }
    }

    private fun ctxFor(root:File)=object:ContextWrapper(rule.activity) {
        override fun getFilesDir()=root
        override fun getCacheDir()=File(root,"cache").apply { mkdirs() }
        override fun getNoBackupFilesDir()=File(root,"no_backup").apply { mkdirs() }
        override fun getApplicationContext()=this
    }

    @Test fun aRolledBackRestoreNeverLosesThePreviouslyCommittedAvatar(): Unit = runBlocking {
        withSyntheticStore { root,storage,ctx ->
            val old=File(root,"images/player_avatar_before.img").apply { parentFile!!.mkdirs();writeText("before") }
            val next=File(root,"images/player_avatar_restored.img").apply { writeText("restored") }
            val chats=ChatRepository(storage)
            val before=ChatSession(id="session",characterCardId="card",title="synthetic",playerAvatar=PlayerAvatar(PlayerAvatarSource.IMAGE,old.absolutePath),createdAt=1,updatedAt=1)
            chats.createSession(before)
            val error=runCatching {
                LocalDataMaintenance.restoreSessionExclusively {
                    SaveSlotRestoreJournal.run(ctx, { storage.invalidateRecoveredEntities(it) }) {
                        chats.updateSession(before.copy(playerAvatar=PlayerAvatar(PlayerAvatarSource.IMAGE,next.absolutePath)),restoreNarrativeMode=true)
                        assertEquals(next.absolutePath,chats.getSession("session")!!.playerAvatar!!.imagePath)
                        assertEquals("old image must remain rollbackable inside restore","before",old.readText())
                        throw java.io.IOException("synthetic restore abort")
                    }
                }
            }.exceptionOrNull()
            assertTrue("original controlled restore failure",error is java.io.IOException)
            assertEquals(old.absolutePath,ChatRepository(JsonFileStorage(ctx)).getSession("session")!!.playerAvatar!!.imagePath)
            assertEquals("before",old.readText())
        }
    }
    private suspend fun withSyntheticStore(block:suspend (File,JsonFileStorage,android.content.Context)->Unit) {
        val root=File(rule.activity.cacheDir,"player-retention-${UUID.randomUUID()}").apply { mkdirs() }
        // Keep these small, synthetic states for host readback; no delayed collector can race teardown.
        try {val ctx=ctxFor(root);block(root,JsonFileStorage(ctx),ctx)} finally {
            File(rule.activity.cacheDir,"player-review-fixture-index.txt").appendText(root.absolutePath+"\n")
        }
    }

    @Test fun replyCleanupKeepsAnImageStillSelectedByTheGlobalPlayer(): Unit = runBlocking {
        withSyntheticStore {root,storage,_ ->
            val image=File(root,"images/player_avatar_reply.img").apply {parentFile!!.mkdirs();writeText("shared")}
            SettingsRepository(storage).savePlayerSetting(PlayerSetting(playerAvatar=PlayerAvatar(PlayerAvatarSource.IMAGE,image.absolutePath)))
            ChatRepository(storage).deleteUnreferencedChatImages(listOf(image.absolutePath)) {File(it).delete()}
            assertEquals("global player is a surviving media owner","shared",image.readText())
        }
    }

    @Test fun characterCleanupKeepsAnImageStillSelectedByTheGlobalPlayer(): Unit = runBlocking {
        withSyntheticStore {root,storage,_ ->
            val image=File(root,"images/player_avatar_character.img").apply {parentFile!!.mkdirs();writeText("shared")}
            SettingsRepository(storage).savePlayerSetting(PlayerSetting(playerAvatar=PlayerAvatar(PlayerAvatarSource.IMAGE,image.absolutePath)))
            CharacterMediaCleanup.deleteUnreferenced(storage,listOf(image.absolutePath))
            assertEquals("global player is a surviving media owner","shared",image.readText())
        }
    }

    @Test fun packagedArchiveKeepsExactAvatarBytesAfterTheUnreferencedSourceIsReclaimed(): Unit = runBlocking {
        withSyntheticStore {root,storage,ctx ->
            val image=File(root,"images/player_avatar_packaged.png").apply {parentFile!!.mkdirs()}
            Bitmap.createBitmap(2,2,Bitmap.Config.ARGB_8888).also { bitmap ->
                bitmap.eraseColor(Color.CYAN);image.outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()
            }
            val bytes=image.readBytes();val avatar=PlayerAvatar(PlayerAvatarSource.IMAGE,image.absolutePath)
            val chats=ChatRepository(storage);val packages=SaveSlotPackageStorage(ctx);val slots=SaveSlotRepository(storage,packages)
            chats.createSession(ChatSession(id="session",characterCardId="card",title="synthetic",playerAvatar=avatar,createdAt=1,updatedAt=1))
            val packaged=packages.createPackage(SaveSlot(id="archive",sessionId="session",name="synthetic",playerAvatar=avatar,createdAt=1),
                SaveSlotImagePolicy.ORIGINAL,includeAudio=false,messageSource={},ragSource={},voices=emptyList())
            slots.save(packaged);chats.deleteSessionRecord("session")
            kotlinx.coroutines.withTimeout(10_000) { while(image.exists()) kotlinx.coroutines.delay(10) }
            assertFalse("package owns its copy; unused source may be reclaimed",image.exists())
            packages.openReader(packaged).use { reader ->
                reader.validate();val restored=reader.materializePlayerAvatar()!!
                assertArrayEquals(bytes,File(restored.imagePath!!).readBytes())
                assertNotEquals(image.absolutePath,restored.imagePath)
            }
        }
    }

    private fun countColor(bitmap:Bitmap,color:Int):Int {
        var n=0;for(y in 0 until bitmap.height)for(x in 0 until bitmap.width)if(bitmap.getPixel(x,y)==color)n++
        return n
    }
    private fun colorBounds(bitmap:Bitmap,color:Int):Pair<Int,Int> {
        var left=bitmap.width;var right=-1
        for(y in 0 until bitmap.height)for(x in 0 until bitmap.width)if(bitmap.getPixel(x,y)==color){left=minOf(left,x);right=maxOf(right,x)}
        return left to right
    }
}
