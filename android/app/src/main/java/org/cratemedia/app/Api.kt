package org.cratemedia.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object Vault {
    private lateinit var context:Context
    fun initialize(context:Context){this.context=context.applicationContext}
    private val prefs get()=context.getSharedPreferences("connection",Context.MODE_PRIVATE)
    var server:String
        get()=prefs.getString("server","")?:""
        set(value){prefs.edit().putString("server",value).apply()}
    private fun key():SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey("crate-device",null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{init(KeyGenParameterSpec.Builder("crate-device",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())}.generateKey()
    }
    var token:String
        get()=try{val data=Base64.decode(prefs.getString("credential","")?:"",Base64.NO_WRAP);if(data.size<13)"" else Cipher.getInstance("AES/GCM/NoPadding").run{init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,data.copyOfRange(0,12)));String(doFinal(data.copyOfRange(12,data.size)),Charsets.UTF_8)}}catch(_:Exception){""}
        set(value){val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());val data=c.iv+c.doFinal(value.toByteArray(Charsets.UTF_8));prefs.edit().putString("credential",Base64.encodeToString(data,Base64.NO_WRAP)).apply()}
    var ownerToken:String
        get()=try{val data=Base64.decode(prefs.getString("sessions","")?:"",Base64.NO_WRAP);if(data.size<13)"" else Cipher.getInstance("AES/GCM/NoPadding").run{init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,data.copyOfRange(0,12)));String(doFinal(data.copyOfRange(12,data.size)),Charsets.UTF_8)}}catch(_:Exception){""}
        set(value){val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());val data=c.iv+c.doFinal(value.toByteArray(Charsets.UTF_8));prefs.edit().putString("sessions",Base64.encodeToString(data,Base64.NO_WRAP)).apply()}
}
object Api {
    fun normalized(value:String):String {val uri=URI(value.trim());require(uri.scheme=="https"&&!uri.host.isNullOrBlank()&&uri.userInfo==null&&(uri.path.isNullOrEmpty()||uri.path=="/")&&uri.query==null&&uri.fragment==null){"Enter your home server's https:// address."};return value.trim().trimEnd('/')}
    fun client(direct:String?=null):okhttp3.OkHttpClient = okhttp3.OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false).connectTimeout(10,java.util.concurrent.TimeUnit.SECONDS).readTimeout(30,java.util.concurrent.TimeUnit.SECONDS)
        .dns(object:okhttp3.Dns { override fun lookup(hostname:String):List<java.net.InetAddress> = if(!direct.isNullOrBlank()&&hostname==URI(Vault.server).host) listOf(java.net.InetAddress.getByName(direct)) else okhttp3.Dns.SYSTEM.lookup(hostname) }).build()
    fun call(path:String,method:String="GET",body:okhttp3.RequestBody?=null,direct:String?=null,extra:Map<String,String> = emptyMap(),server:String=Vault.server):okhttp3.Response {
        require(path.startsWith("/api/v1/")&&!path.contains(".."))
        require(server == Vault.server || path.startsWith("/api/v1/pairing/"))
        val r=okhttp3.Request.Builder().url(server+path).method(method,body)
        if(!path.startsWith("/api/v1/pairing/"))r.header("Authorization","Bearer "+Vault.token)
        extra.forEach{(k,v)->r.header(k,v)}
        val response=client(direct).newCall(r.build()).execute()
        if(!response.isSuccessful){val text=response.body?.string();response.close();throw IllegalStateException(runCatching{JSONObject(text?:"{}").optString("error").ifBlank{"Home connection returned ${response.code}."}}.getOrDefault("Your home computer is unavailable."))}
        return response
    }
    fun encode(data:ByteArray,type:String="application/octet-stream")=data.toRequestBody(type.toMediaType())
    suspend fun request(path:String,method:String="GET",body:JSONObject?=null):Any=withContext(Dispatchers.IO){
        call("/api/v1/"+path,method,body?.toString()?.toByteArray()?.let{encode(it,"application/json")}?:if(method=="POST"||method=="PUT")encode(byteArrayOf())else null).use{r->val text=r.body?.string()?:"{}";if(text.trimStart().startsWith("["))JSONArray(text)else JSONObject(text)}
    }
    suspend fun json(path:String,method:String="GET",body:JSONObject?=null)=request(path,method,body) as JSONObject
    suspend fun array(path:String)=request(path) as JSONArray
    suspend fun bytes(path:String):ByteArray=withContext(Dispatchers.IO){require(path.startsWith("/api/v1/items/"));call(path).use{it.body!!.bytes()}}
    suspend fun upload(id:String,bytes:ByteArray)=withContext(Dispatchers.IO){require(bytes.size<=8*1024*1024){"Choose an image smaller than 8 MB."};call("/api/v1/items/$id/artwork","PUT",encode(bytes)).close()}
}

data class Item(val raw:JSONObject){
    val id get()=raw.optString("id");val kind get()=raw.optString("kind");val title get()=raw.optString("title");val artist get()=raw.optString("artist");val album get()=raw.optString("album");val series get()=raw.optString("series");val season get()=raw.optInt("season");val episode get()=raw.optInt("episode");val track get()=raw.optInt("track");val duration get()=raw.optDouble("duration",0.0);val position get()=raw.optDouble("position",0.0);val artworkVersion get()=raw.optString("artwork_version");val artwork get()=raw.optBoolean("artwork");val available get()=raw.optBoolean("available")||raw.optString("local_uri").isNotEmpty();val description get()=raw.optString("description");val added get()=raw.optLong("added");val updated get()=raw.optLong("updated");val resumable get()=position>8&&position<duration-20
}
fun JSONArray.objects():List<JSONObject> = (0 until length()).mapNotNull{optJSONObject(it)}
fun JSONArray.strings():List<String> = (0 until length()).map{getString(it)}
fun seconds(value:Double):String {val s=value.toLong().coerceAtLeast(0);return if(s>=3600)"%d:%02d:%02d".format(s/3600,(s/60)%60,s%60)else"%d:%02d".format(s/60,s%60)}
