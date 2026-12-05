package com.example.chatbar.ui.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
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
            rule.onNodeWithText("新卡人物").assertIsDisplayed().performClick()
            rule.runOnIdle { assertEquals(PlayerCharacterReference(card.id,"new-person"),avatar.character);assertEquals(old,profile.character) }
            rule.onAllNodesWithText("请选择").onFirst().performScrollTo().performClick()
            rule.onNodeWithText("新卡人物").assertIsDisplayed().performClick()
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
        try {
            rule.setContent { ChatBarTheme {
                val width=with(LocalDensity.current) { 720.toDp() }
                Column(Modifier.width(width).padding(horizontal=12.dp).testTag("normal-bubble")) {
                    ChatBubble(message=message,playerAvatarPath=file.absolutePath,renderPlayerName="synthetic",showActions=false)
                }
            } }
            rule.waitForIdle()
            val normal=rule.onNodeWithTag("normal-bubble").captureToImage().asAndroidBitmap()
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
            exported.recycle();normal.recycle()
        } finally { file.delete() }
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
