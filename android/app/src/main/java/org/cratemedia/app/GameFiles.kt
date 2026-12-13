package org.cratemedia.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
import java.util.zip.CRC32

object GameFiles {
    suspend fun add(context:Context,uris:List<Uri>)=withContext(Dispatchers.IO){
        for(uri in uris){
            var name="";context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())name=it.getString(0)?:""}
            if(!name.endsWith(".zip",true)){PhoneLibrary.add(listOf(uri),"games");continue}
            val archive=context.contentResolver.openInputStream(uri)!!.use{input->val out=java.io.ByteArrayOutputStream();val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;require(out.size()+n<=32*1024*1024){"Choose a ZIP under 32 MB."};out.write(b,0,n)};out.toByteArray()}
            var total=0;var count=0;var entries=0
            val temporary=File.createTempFile("crate-games-",".zip",context.cacheDir)
            try{temporary.writeBytes(archive);ZipFile(temporary).use{zip->for(entry in zip.entries().asSequence()){
                require(++entries<=5000){"Choose a smaller ZIP collection."}
                if(entry.isDirectory||!entry.name.matches(Regex("(?i).*\\.(gb|gbc)$"))||entry.name.startsWith("__MACOSX/"))continue
                require(++count<=50&&entry.size in 0x150..16_000_000){"Add up to 50 cartridges, each under 16 MB."}
                val filename=entry.name.replace('\\','/').substringAfterLast('/').replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"),"_")
                require(filename.length in 1..180&&!filename.startsWith('.')){"Choose a regular cartridge filename."}
                val dir=File(context.filesDir,"game-imports/"+UUID.randomUUID()).apply{mkdirs()};val file=File(dir,filename)
                try{val crc=CRC32();zip.getInputStream(entry).use{input->file.outputStream().use{out->val b=ByteArray(65536);var size=0;while(true){val n=input.read(b);if(n<0)break;size+=n;total+=n;require(size<=entry.size&&size<=16_000_000&&total<=128*1024*1024){"Each cartridge must be under 16 MB, with up to 128 MB combined."};crc.update(b,0,n);out.write(b,0,n)};require(size.toLong()==entry.size&&crc.value==entry.crc){"A cartridge failed the ZIP integrity check."}}};PhoneLibrary.add(listOf(Uri.fromFile(file)),"games")}
                catch(e:Exception){file.delete();dir.delete();throw e}
            }}}finally{temporary.delete()}
            require(count>0){"This ZIP contains no Game Boy or Game Boy Color cartridges."}
        }
    }
}
