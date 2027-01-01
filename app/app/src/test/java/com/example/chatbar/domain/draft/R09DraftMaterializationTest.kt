package com.example.chatbar.domain.draft

import android.content.ContextWrapper
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.CharacterInfo
import com.example.chatbar.data.local.entity.DocumentInfo
import com.example.chatbar.domain.backup.BackupDataRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class R09DraftMaterializationTest {
    @get:Rule val temp=TemporaryFolder()
    private fun card()=CharacterCard(id="synthetic",name="Synthetic",greeting="Synthetic greeting",createdAt=1,updatedAt=1)

    private suspend fun checkAlias(uri:Boolean) {
        val root=temp.newFolder()
        val context=object:ContextWrapper(null){override fun getFilesDir()=root}
        val service=EditorDraftAssetService(context)
        val image=service.newDraftFile("session","avatar image.png").apply { writeBytes(byteArrayOf(1,2,3,4)) }
        val document=service.newDraftFile("session","story note.txt").apply { writeText("Original synthetic document\nsecond line") }
        fun spelling(file:File)=if(uri) file.toURI().toASCIIString() else file.relativeTo(root).invariantSeparatorsPath
        val imagePath=spelling(image);val documentPath=spelling(document)
        assertEquals(image.canonicalPath,BackupDataRegistry.canonicalLocalMediaPath(root,imagePath))
        assertEquals(document.canonicalPath,BackupDataRegistry.canonicalLocalMediaPath(root,documentPath))
        val ib=image.readBytes();val db=document.readBytes()
        val input=card().copy(avatar=imagePath,customDocuments=listOf(DocumentInfo("d","story note.txt",documentPath,"txt",1)))
        val output=service.materializeCharacterAssets(input)
        assertArrayEquals(ib,image.readBytes());assertArrayEquals(db,document.readBytes())
        assertNotEquals("Accepted draft image alias must be promoted",imagePath,output.avatar)
        assertNotEquals("Accepted draft document alias must be promoted",documentPath,output.customDocuments.single().filePath)
        val outImage=File(checkNotNull(output.avatar));val outDocument=File(output.customDocuments.single().filePath)
        assertEquals(File(root,"images").canonicalFile,outImage.canonicalFile.parentFile)
        assertEquals(File(root,"documents").canonicalFile,outDocument.canonicalFile.parentFile)
        assertArrayEquals(ib,outImage.readBytes());assertArrayEquals(db,outDocument.readBytes())
        service.deleteDraft("session")
        assertFalse(image.exists());assertFalse(document.exists())
        assertArrayEquals(ib,outImage.readBytes());assertArrayEquals(db,outDocument.readBytes())
        assertEquals(input.copy(avatar=output.avatar,customDocuments=output.customDocuments),output)
    }
    @Test fun fileUriImageAndDocumentAreCopiedBeforeDraftRemoval():Unit=runBlocking { checkAlias(true) }
    @Test fun supportedRootRelativeImageAndDocumentAreCopiedBeforeDraftRemoval():Unit=runBlocking { checkAlias(false) }

    @Test fun mixedSpellingsOfOneDraftImageKeepOneSharedPermanentImage():Unit=runBlocking {
        val root=temp.newFolder();val context=object:ContextWrapper(null){override fun getFilesDir()=root}
        val service=EditorDraftAssetService(context)
        val source=service.newDraftFile("shared","same image.png").apply { writeBytes(byteArrayOf(9,8,7,6)) }
        val bytes=source.readBytes();val uri=source.toURI().toASCIIString();val relative=source.relativeTo(root).invariantSeparatorsPath
        val input=card().copy(avatar=source.absolutePath,chatBackground=uri,chatBackgroundImages=listOf(relative,source.absolutePath),
            characters=listOf(CharacterInfo(id="p",name="Person",profile="Retain profile",appearanceImage=uri)))
        val output=service.materializeCharacterAssets(input)
        val references=listOfNotNull(output.avatar,output.chatBackground)+output.chatBackgroundImages+output.characters.mapNotNull { it.appearanceImage }
        assertEquals("Physical aliases must keep shared default/gallery/person correspondence",1,references.distinct().size)
        val permanent=File(references.singleDistinct())
        assertArrayEquals(bytes,permanent.readBytes());assertArrayEquals(bytes,source.readBytes())
        assertEquals("Retain profile",output.characters.single().profile)
        assertEquals(1,File(root,"images").listFiles()!!.size)
        service.deleteDraft("shared");assertArrayEquals(bytes,permanent.readBytes())
    }
    private fun List<String>.singleDistinct()=distinct().single()

    @Test fun missingAcceptedDraftAliasesFailWithoutCreatingAnEmptyReplacement():Unit=runBlocking {
        val root=temp.newFolder();val context=object:ContextWrapper(null){override fun getFilesDir()=root}
        val service=EditorDraftAssetService(context)
        val missing=service.newDraftFile("missing","missing.png")
        val other=service.newDraftFile("other","retain.png").apply { writeBytes(byteArrayOf(5,4,3)) };val bytes=other.readBytes()
        for(path in listOf(missing.toURI().toASCIIString(),missing.relativeTo(root).invariantSeparatorsPath)) {
            assertEquals(missing.canonicalPath,BackupDataRegistry.canonicalLocalMediaPath(root,path))
            val input=card().copy(avatar=path)
            val failure=runCatching { service.materializeCharacterAssets(input) }.exceptionOrNull()
            assertNotNull("Missing accepted draft aliases must not be reported as a successful promotion",failure)
            assertEquals(path,input.avatar);assertFalse(missing.exists());assertArrayEquals(bytes,other.readBytes())
            assertTrue(File(root,"images").listFiles().orEmpty().isEmpty())
        }
    }

    @Test fun ordinaryAbsoluteDraftAndNonDraftReferencesKeepTheirOriginalContracts():Unit=runBlocking {
        val root=temp.newFolder();val context=object:ContextWrapper(null){override fun getFilesDir()=root}
        val service=EditorDraftAssetService(context)
        val source=service.newDraftFile("normal","normal.png").apply { writeBytes(byteArrayOf(11,12,13)) };val bytes=source.readBytes()
        val external=temp.newFile("external.png").apply { writeBytes(byteArrayOf(21,22)) };val externalBytes=external.readBytes()
        val permanent=File(root,"images/keep.png").apply { parentFile!!.mkdirs();writeBytes(byteArrayOf(41,42)) };val permanentBytes=permanent.readBytes()
        val refs=listOf(permanent.relativeTo(root).invariantSeparatorsPath,permanent.toURI().toASCIIString(),external.absolutePath,external.toURI().toASCIIString(),"https://synthetic.invalid/image.png","content://synthetic.invalid/image","unrecognized-relative.png")
        val input=card().copy(avatar=source.absolutePath,chatBackgroundImages=refs)
        val output=service.materializeCharacterAssets(input)
        assertNotEquals(source.absolutePath,output.avatar);assertArrayEquals(bytes,File(output.avatar!!).readBytes())
        assertEquals(refs,output.chatBackgroundImages);assertArrayEquals(externalBytes,external.readBytes());assertArrayEquals(permanentBytes,permanent.readBytes())
        assertFalse(service.isDraftAsset(external.absolutePath));assertFalse(service.isDraftAsset(external.toURI().toASCIIString()))
        assertFalse(service.isDraftAsset(null));assertFalse(service.isDraftAsset(""))
        service.deleteDraft("normal");assertArrayEquals(bytes,File(output.avatar!!).readBytes());assertArrayEquals(externalBytes,external.readBytes());assertArrayEquals(permanentBytes,permanent.readBytes())
    }
}
