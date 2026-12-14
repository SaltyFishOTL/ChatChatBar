package com.example.chatbar.domain.card
import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.repository.CharacterRepository
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.CharacterInfo
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.io.File
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE)
class SpeakerMigrationPreservationTest {
 @get:Rule val temp=TemporaryFolder()
 private fun setup(raw:String):Triple<JsonFileStorage,CharacterRepository,File>{
  val root=temp.newFolder();val f=File(root,"entities/character_cards/card.json");f.parentFile!!.mkdirs();f.writeText(raw)
  val storage=JsonFileStorage(object:ContextWrapper(null){override fun getFilesDir()=root})
  return Triple(storage,CharacterRepository(storage),f)
 }
 private fun raw(duplicate:Boolean)="""{ "id":"card", "name":"Synthetic", "createdAt":1, "updatedAt":9,
 "mergeCharacterInfo":true, "futureRoot": { "keep" : 1e+05, "label":"synthetic-only" },
 "characters":[{"id":"a","name":"Alice","unifiedInfo":"known person text","futurePerson":{"raw":"keep A"}},
 {"id":"b","name":"${if(duplicate) "Alice" else "Bob"}","futurePerson":{"raw":"keep B"}}] }"""
 @Test fun duplicateSpeakerMigrationPreservesUnownedFieldsAndOriginalLexemes():Unit=runBlocking{
  val (s,r,f)=setup(raw(true));val before=Json.parseToJsonElement(f.readText()).jsonObject
  CharacterSpeakerMigration(s,r).run()
  val after=Json.parseToJsonElement(f.readText()).jsonObject
  System.getProperty("speakerEvidence")?.let { dir -> File(dir).mkdirs(); File(dir,"before.json").writeText(raw(true)); File(dir,"after.json").writeText(f.readText()) }
  assertEquals("unknown root must survive automatic migration",before["futureRoot"],after["futureRoot"])
  for(i in 0..1)assertEquals(before["characters"]!!.jsonArray[i].jsonObject["futurePerson"],after["characters"]!!.jsonArray[i].jsonObject["futurePerson"])
  assertTrue(f.readText().contains("1e+05"));assertEquals(listOf("Alice","Alice (2)"),r.getById("card")!!.characters.map{it.name});assertEquals(9L,r.getById("card")!!.updatedAt)
 }
 @Test fun alreadyUniqueCardRemainsByteIdentical():Unit=runBlocking{
  val (s,r,f)=setup(raw(false));val bytes=f.readBytes();CharacterSpeakerMigration(s,r).run();assertArrayEquals(bytes,f.readBytes());assertEquals(listOf("Alice","Bob"),r.getById("card")!!.characters.map{it.name})
 }
 @Test fun currentUnifiedFieldsSurviveNormalNameMigration():Unit=runBlocking{
  val (s,r,f)=setup(raw(true));CharacterSpeakerMigration(s,r).run();val card=r.getById("card")!!;assertTrue(card.mergeCharacterInfo);assertEquals("known person text",card.characters[0].unifiedInfo)
 }
 @Test fun knownDuplicateNamesNormalizeOnceAndKeepTimestamp():Unit=runBlocking{
  val (s,r,f)=setup(raw(true));CharacterSpeakerMigration(s,r).run();val once=r.getById("card")!!;CharacterSpeakerMigration(s,r).run();assertEquals(once,r.getById("card"));assertEquals(listOf("Alice","Alice (2)"),once.characters.map{it.name});assertEquals(9L,once.updatedAt)
 }
}
