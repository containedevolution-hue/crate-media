package org.cratemedia.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import androidx.documentfile.provider.DocumentFile
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Originals selected through Android's file picker remain read-only. Only Crate's
 * own downloads and small local records are written or removed here. */
object PhoneLibrary {
    private lateinit var context:Context
    val changes=MutableStateFlow(0L)
    val activity=MutableStateFlow("Ready")
    private val transferLock=Mutex()
    private val lock=Any()
    fun initialize(c:Context){context=c.applicationContext}
    private fun digest(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString(""){"%02x".format(it)}
    private fun directory():File=File(context.filesDir,"phone-library/"+digest(Vault.server)).apply{mkdirs()}
    private fun load():JSONObject {
        val file=AtomicFile(File(directory(),"library.json"))
        return try{JSONObject(file.openRead().bufferedReader().use{it.readText()})}catch(e:java.io.FileNotFoundException){
            if(file.baseFile.exists())throw e
            JSONObject().put("catalog",JSONArray()).put("imports",JSONArray()).put("downloads",JSONObject()).put("folders",JSONArray()).put("progress",JSONObject())
        }
    }
    private fun save(data:JSONObject){val a=AtomicFile(File(directory(),"library.json"));val stream=a.startWrite();try{stream.write(data.toString().toByteArray());a.finishWrite(stream)}catch(e:Exception){a.failWrite(stream);throw e};changes.value++}
    private fun <T> read(block:(JSONObject)->T):T=synchronized(lock){block(load())}
    private fun edit(block:(JSONObject)->Unit)=synchronized(lock){val d=load();block(d);save(d)}
    var directAddress:String
        get()=read{it.optString("direct")}
        set(value){val v=value.trim();require(v.isEmpty()||privateAddress(v)){"Enter a private IPv4 address from the computer's Server page."};edit{it.put("direct",v)}}
    private fun privateAddress(value:String):Boolean {val p=value.split('.').map{it.toIntOrNull()?:return false};return p.size==4&&p.all{it in 0..255}&&(p[0]==10||p[0]==192&&p[1]==168||p[0]==172&&p[1] in 16..31)}
    fun cache(items:JSONArray,playlists:JSONArray){edit{it.put("catalog",items).put("playlists",playlists)}}
    fun playlists():List<JSONObject> = read{it.optJSONArray("playlists")?.objects()?:emptyList()}
    fun items():List<Item> = read{d->
        val imports=d.getJSONArray("imports").objects()
        val rows=d.getJSONArray("catalog").objects().map{JSONObject(it.toString())}.toMutableList()
        for(i in imports){val remote=i.optString("remote_id");val id=remote.ifEmpty{i.getString("id")};if(rows.none{it.optString("id")==id})rows.add(JSONObject(i.getJSONObject("item").toString()).put("id",id));rows.find{it.optString("id")==id}?.put("local_uri",i.optString("uri"))}
        val downloads=d.getJSONObject("downloads");val progress=d.getJSONObject("progress")
        rows.map{r->val id=r.getString("id");val download=downloads.optJSONObject(id);if(download?.optBoolean("ready")==true){val f=File(directory(),digest(id)+".media");if(f.exists())r.put("local_uri",Uri.fromFile(f).toString())};progress.optJSONObject(id)?.let{p->if(p.optLong("updated")>=r.optLong("updated"))r.put("position",p.optDouble("position")).put("updated",p.optLong("updated"))};Item(r)}
    }
    fun localUri(id:String):String?=items().find{it.id==id}?.raw?.optString("local_uri")?.takeIf{it.isNotEmpty()}
    fun kept(id:String):Boolean=read{it.getJSONObject("downloads").has(id)}
    fun forgetImport(id:String){
        val removed=read{d->d.getJSONArray("imports").objects().filter{it.optString("id")==id||it.optString("remote_id")==id}}
        edit{d->d.put("imports",JSONArray(d.getJSONArray("imports").objects().filter{it.optString("id")!=id&&it.optString("remote_id")!=id}))}
        // These are Crate's extracted ZIP copies, never the selected source ZIP
        // or an original file belonging to Android Files.
        val owned=File(context.filesDir,"game-imports").canonicalFile
        for(row in removed)runCatching{val uri=Uri.parse(row.optString("uri"));if(uri.scheme=="file"){val file=File(uri.path!!).canonicalFile;if(file.path.startsWith(owned.path+File.separator)&&file.isFile){file.delete();file.parentFile?.delete()}}}
    }
    fun state(id:String):String=read{d->d.getJSONObject("downloads").optJSONObject(id)?.let{if(it.optBoolean("ready"))"On phone"else it.optString("status","Waiting for Wi-Fi")}?:""}
    fun keep(item:Item,value:Boolean){edit{d->if(!value)d.put("keep_all",false);if(value)d.getJSONObject("downloads").put(item.id,JSONObject().put("ready",false).put("status","Waiting for Wi-Fi"))else d.getJSONObject("downloads").remove(item.id)};if(!value){File(directory(),digest(item.id)+".media").delete();File(directory(),digest(item.id)+".part").delete()};schedule(true)}
    fun keepAll(value:Boolean){edit{d->d.put("keep_all",value);if(value)d.getJSONArray("catalog").objects().forEach{i->if(!d.getJSONObject("downloads").has(i.getString("id"))&&d.getJSONArray("imports").objects().none{it.optString("remote_id")==i.getString("id")})d.getJSONObject("downloads").put(i.getString("id"),JSONObject().put("ready",false))}};schedule(true)}
    fun allKept():Boolean=read{it.optBoolean("keep_all")}
    fun localOnly(id:String)=id.startsWith("phone-")
    fun hasImport(id:String):Boolean=read{it.getJSONArray("imports").objects().any{r->r.optString("id")==id||r.optString("remote_id")==id}}
    fun progress(item:Item,position:Double){edit{it.getJSONObject("progress").put(item.id,JSONObject().put("position",position).put("updated",System.currentTimeMillis()/1000).put("pending",true))}}
    data class PhoneFile(val id:String,val title:String,val status:String,val imported:Boolean,val privateCopy:Boolean)
    fun phoneFiles():List<PhoneFile> = read{d->
        val catalog=d.getJSONArray("catalog").objects();val sources=d.getJSONArray("imports").objects()
        val rows=sources.map{r->val id=r.optString("remote_id").ifEmpty{r.getString("id")};val title=catalog.find{it.optString("id")==id}?.optString("title")?:r.getJSONObject("item").optString("title");val uri=Uri.parse(r.optString("uri"));PhoneFile(id,title,if(r.optBoolean("uploaded"))"Copied to computer"else r.optString("status","Waiting for Wi-Fi"),true,uri.scheme=="file"&&uri.path.orEmpty().startsWith(File(context.filesDir,"game-imports").path+File.separator))}.toMutableList()
        val downloads=d.getJSONObject("downloads");for(id in downloads.keys()){if(rows.any{it.id==id})continue;val r=downloads.getJSONObject(id);rows.add(PhoneFile(id,catalog.find{it.optString("id")==id}?.optString("title")?:"Download",if(r.optBoolean("ready"))"On phone"else r.optString("status","Waiting for Wi-Fi"),false,true))};rows
    }
    fun removePhoneFile(file:PhoneFile){if(file.imported)forgetImport(file.id)else keep(Item(JSONObject().put("id",file.id)),false)}
    suspend fun add(uris:List<Uri>,kind:String,watch:Boolean=false)=withContext(Dispatchers.IO){
        for(uri in uris){
            currentCoroutineContext().ensureActive()
            val details=info(uri);val fingerprint=digest(uri.toString()+"|"+details.second+"|"+(DocumentFile.fromSingleUri(context,uri)?.lastModified()?:0))
            if(watch&&read{d->d.getJSONArray("imports").objects().any{it.optString("fingerprint")==fingerprint}})continue
            val id="phone-"+UUID.randomUUID();val item=JSONObject().put("id",id).put("kind",kind).put("title",details.first.substringBeforeLast('.')).put("available",true).put("added",System.currentTimeMillis()/1000)
            if(kind!="games")runCatching{android.media.MediaMetadataRetriever().use{m->m.setDataSource(context,uri);item.put("duration",(m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toDoubleOrNull()?:0.0)/1000);m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE)?.let{item.put("title",it)};item.put("artist",m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST)?:"").put("album",m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM)?:"")}}
            if(kind=="games"){
                var size=0L;context.contentResolver.openInputStream(uri)!!.use{input->val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;size+=n;require(size<=16_000_000){"Choose a cartridge under 16 MB."}}};require(size>=0x150){"This cartridge is incomplete."}
                item.put("container",details.first.substringAfterLast('.').lowercase())
            }
            require(supported(details.first,kind)){"Choose a supported game, music or video file."}
            edit{it.getJSONArray("imports").put(JSONObject().put("id",id).put("uri",uri.toString()).put("kind",kind).put("name",details.first).put("size",details.second).put("fingerprint",fingerprint).put("item",item).put("request",UUID.randomUUID().toString()).put("status","Waiting for Wi-Fi"))}
        };schedule(true)
    }
    private fun info(uri:Uri):Pair<String,Long>{if(uri.scheme=="file"){val f=File(uri.path!!);return f.name to f.length()};var name="";var size=-1L;context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use{if(it.moveToFirst()){name=it.getString(0)?:"";if(!it.isNull(1))size=it.getLong(1)}};require(name.isNotBlank()){ "This file has no name." };return name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"),"_").take(180) to size}
    fun watch(uri:Uri,kind:String){edit{d->if(d.getJSONArray("folders").objects().none{it.optString("uri")==uri.toString()})d.getJSONArray("folders").put(JSONObject().put("uri",uri.toString()).put("kind",kind))};schedule(true)}
    fun folders():List<JSONObject> = read{it.getJSONArray("folders").objects()}
    fun unwatch(uri:String){edit{d->d.put("folders",JSONArray(d.getJSONArray("folders").objects().filter{it.optString("uri")!=uri}))}}
    private suspend fun scanFolders(){for(f in folders()){val tree=DocumentFile.fromTreeUri(context,Uri.parse(f.getString("uri")))?:continue;val stack=java.util.ArrayDeque<DocumentFile>();stack.add(tree);var count=0;while(stack.isNotEmpty()&&count++<10000){currentCoroutineContext().ensureActive();for(child in stack.removeLast().listFiles()){if(child.isDirectory)stack.add(child)else if(child.isFile&&supported(child.name?:"",f.getString("kind")))add(listOf(child.uri),f.getString("kind"),true)}}}}
    private fun supported(name:String,kind:String)=name.substringAfterLast('.').lowercase() in if(kind=="games")listOf("gb","gbc")else if(kind=="music")listOf("mp3","flac","m4a","aac","ogg","opus","wav","wma","aiff","alac")else listOf("mkv","mp4","m4v","avi","mov","webm","mpg","mpeg","ts","m2ts","vob","wmv")
    fun schedule(now:Boolean=false){if(Vault.token.isEmpty())return;val manager=WorkManager.getInstance(context);val constraints=Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build();manager.enqueueUniquePeriodicWork("crate-periodic",ExistingPeriodicWorkPolicy.KEEP,PeriodicWorkRequestBuilder<SyncWorker>(15,TimeUnit.MINUTES).setConstraints(constraints).build());if(now)manager.enqueueUniqueWork("crate-sync",ExistingWorkPolicy.KEEP,OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(if(directAddress.isNotEmpty())Constraints.NONE else Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30,TimeUnit.SECONDS).build())}
    private fun wifi():Boolean{val c=context.getSystemService(ConnectivityManager::class.java);return c.getNetworkCapabilities(c.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true}
    suspend fun sync()=transferLock.withLock{withContext(Dispatchers.IO){
        if(Vault.token.isEmpty())return@withContext
        val base=Vault.server;val direct=directAddress
        if(direct.isEmpty()&&!wifi()){activity.value="Waiting for Wi-Fi";return@withContext}
        val deadline=System.currentTimeMillis()+7*60*1000
        fun check(){ensureActive();check(base==Vault.server){"The paired server changed."};check(System.currentTimeMillis()<deadline){"Transfer paused; it will resume."};check(direct.isNotEmpty()||wifi()){"Waiting for Wi-Fi"}}
        fun json(path:String,method:String="GET",body:JSONObject?=null):JSONObject {check();return Api.call("/api/v1/"+path,method,body?.toString()?.toByteArray()?.let{Api.encode(it,"application/json")}?:if(method=="POST"||method=="PUT")Api.encode(byteArrayOf())else null,direct.ifEmpty{null}).use{JSONObject(it.body!!.string())}}
        activity.value="Checking phone folders…";scanFolders();check()
        var failed:String?=null
        val sources=read{it.getJSONArray("imports").objects().filter{!it.optBoolean("uploaded")}}
        for(source in sources){
            val id=source.getString("id");fun update(block:(JSONObject)->Unit){edit{d->d.getJSONArray("imports").objects().find{it.optString("id")==id}?.let(block)}}
            try{
                activity.value="Copying ${source.getString("name")} to the computer…";update{it.put("status","Copying to computer")}
                val uri=Uri.parse(source.getString("uri"));val hash=MessageDigest.getInstance("SHA-256");var size=0L
                context.contentResolver.openInputStream(uri)!!.use{input->val b=ByteArray(1024*1024);while(true){check();val n=input.read(b);if(n<0)break;hash.update(b,0,n);size+=n}}
                var transfer=json("transfers/uploads","POST",JSONObject().put("request_id",source.getString("request")).put("name",source.getString("name")).put("kind",source.getString("kind")).put("size",size).put("sha256",hash.digest().joinToString(""){"%02x".format(it)}))
                val transferId=transfer.getString("id");var offset=transfer.getLong("offset")
                if(!transfer.optBoolean("complete")){
                    context.contentResolver.openInputStream(uri)!!.use{input->var skip=offset;while(skip>0){check();val n=input.skip(skip);if(n>0)skip-=n else{if(input.read()<0)error("The selected file changed. Add it again.");skip--}}
                        val b=ByteArray(4*1024*1024);while(offset<size){check();var n=0;while(n<b.size&&offset+n<size){val got=input.read(b,n,minOf((b.size-n).toLong(),size-offset-n).toInt());if(got<0)error("The selected file changed. Add it again.");n+=got}
                            transfer=Api.call("/api/v1/transfers/uploads/$transferId?offset=$offset","PUT",Api.encode(b.copyOf(n)),direct.ifEmpty{null}).use{JSONObject(it.body!!.string())};offset=transfer.getLong("offset");activity.value="Copying ${source.getString("name")} · ${offset*100/size}%"
                        }
                    };transfer=json("transfers/uploads/$transferId/complete","POST")
                }
                val remoteId=transfer.getString("item_id");edit{d->d.getJSONObject("progress").optJSONObject(id)?.let{d.getJSONObject("progress").put(remoteId,it);d.getJSONObject("progress").remove(id)}}
                update{it.put("uploaded",true).put("remote_id",transfer.getString("item_id")).put("status","Copied to computer as "+transfer.getString("name"))}
            }catch(e:CancellationException){throw e}catch(e:Exception){update{it.put("status",e.message?:"Waiting to resume")};failed=e.message?:"Some transfers are waiting to resume"}
        }
        val catalog=json("library").getJSONArray("items");val lists=Api.call("/api/v1/playlists",direct=direct.ifEmpty{null}).use{JSONArray(it.body!!.string())};cache(catalog,lists)
        if(allKept())edit{d->catalog.objects().forEach{i->if(!d.getJSONObject("downloads").has(i.getString("id"))&&d.getJSONArray("imports").objects().none{it.optString("remote_id")==i.getString("id")})d.getJSONObject("downloads").put(i.getString("id"),JSONObject().put("ready",false))}}
        val progress=read{it.getJSONObject("progress")};for(id in progress.keys()){val p=progress.getJSONObject(id);if(p.optBoolean("pending")&&!localOnly(id)){val remote=catalog.objects().find{it.optString("id")==id};if(remote!=null){if(p.optLong("updated")>=remote.optLong("updated"))json("progress","PUT",JSONObject().put("item_id",id).put("position",p.optDouble("position")));edit{d->d.getJSONObject("progress").optJSONObject(id)?.let{if(it.optLong("updated")==p.optLong("updated"))it.put("pending",false)}}}}}
        val downloads=read{it.getJSONObject("downloads")};for(id in downloads.keys()){
            check()
            fun update(block:(JSONObject)->Unit){edit{it.getJSONObject("downloads").optJSONObject(id)?.let(block)}}
            try{
                val info=json("items/$id/download");val size=info.getLong("size");val revision=info.getString("revision");val part=File(directory(),digest(id)+".part");val target=File(directory(),digest(id)+".media")
                if(downloads.getJSONObject(id).optBoolean("ready")&&downloads.getJSONObject(id).optString("completed_revision")==revision&&target.exists())continue
                if(downloads.getJSONObject(id).optString("revision")!=revision||part.length()>size)part.delete()
                update{it.put("revision",revision).put("status","Downloading")};require(directory().usableSpace>size-part.length()+128*1024*1024){"The phone needs more free storage."}
                var offset=part.length();if(offset<size)Api.call(info.getString("url"),direct=direct.ifEmpty{null},extra=mapOf("Range" to "bytes=$offset-","If-Match" to "\"$revision\"" )).use{r->require(r.code==206){"The computer could not resume this file."};FileOutputStream(part,true).use{out->r.body!!.byteStream().use{input->val b=ByteArray(256*1024);while(true){check();check(kept(id)){"Download removed."};val n=input.read(b);if(n<0)break;out.write(b,0,n);offset+=n;activity.value="Downloading ${info.getString("name")} · ${offset*100/size}%"}};out.fd.sync()}}
                require(part.length()==size){"Download interrupted; it will resume."};check(kept(id)){"Download removed."};check(part.renameTo(target)){"Could not keep the phone copy."};update{it.put("ready",true).put("completed_revision",revision).put("status","On phone")}
            }catch(e:CancellationException){throw e}catch(e:Exception){update{it.put("status",e.message?:"Waiting to resume")};failed=e.message?:"Some transfers are waiting to resume"}
        };if(failed!=null)throw IllegalStateException(failed);activity.value="Up to date"
    }}
}

class SyncWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params){override suspend fun doWork():Result {Vault.initialize(applicationContext);PhoneLibrary.initialize(applicationContext);return try{PhoneLibrary.sync();Result.success()}catch(e:CancellationException){throw e}catch(e:Exception){PhoneLibrary.activity.value=e.message?:"Waiting to resume";Result.retry()}}}
