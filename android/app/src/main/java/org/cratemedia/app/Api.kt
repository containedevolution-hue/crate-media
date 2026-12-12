package org.cratemedia.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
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
}
object Api {
    fun normalized(value:String):String {val uri=URI(value.trim());require(uri.scheme=="https"&&!uri.host.isNullOrBlank()&&uri.userInfo==null&&(uri.path.isNullOrEmpty()||uri.path=="/")&&uri.query==null&&uri.fragment==null){"Enter your home server's https:// address."};return value.trim().trimEnd('/')}
    suspend fun request(path:String,method:String="GET",body:JSONObject?=null):Any=withContext(Dispatchers.IO){
        val connection=URL(Vault.server+"/api/v1/"+path).openConnection() as HttpURLConnection
        connection.requestMethod=method;connection.connectTimeout=15000;connection.readTimeout=25000;connection.instanceFollowRedirects=false
        if(!path.startsWith("pairing/")&&Vault.token.isNotEmpty())connection.setRequestProperty("Authorization","Bearer "+Vault.token)
        try{
            if(body!=null){connection.doOutput=true;connection.setRequestProperty("Content-Type","application/json");connection.outputStream.use{it.write(body.toString().toByteArray())}}
            val status=connection.responseCode
            val text=(if(status in 200..299)connection.inputStream else connection.errorStream)?.bufferedReader()?.use{it.readText()}?:"{}"
            if(status !in 200..299)throw IllegalStateException(runCatching{JSONObject(text).optString("error")}.getOrDefault("The home computer is unavailable."))
            if(text.trimStart().startsWith("["))JSONArray(text)else JSONObject(text)
        }finally{connection.disconnect()}
    }
    suspend fun json(path:String,method:String="GET",body:JSONObject?=null)=request(path,method,body) as JSONObject
    suspend fun array(path:String)=request(path) as JSONArray
    suspend fun bytes(path:String):ByteArray=withContext(Dispatchers.IO){
        require(path.startsWith("/api/v1/items/"))
        val c=URL(Vault.server+path).openConnection() as HttpURLConnection;c.instanceFollowRedirects=false;c.connectTimeout=8000;c.readTimeout=10000;c.setRequestProperty("Authorization","Bearer "+Vault.token)
        try{if(c.responseCode!=200)throw IllegalStateException("Artwork unavailable");c.inputStream.use{it.readBytes()}}finally{c.disconnect()}
    }
    suspend fun upload(id:String,bytes:ByteArray)=withContext(Dispatchers.IO){
        require(bytes.size<=8*1024*1024){"Choose an image smaller than 8 MB."}
        val c=URL(Vault.server+"/api/v1/items/"+id+"/artwork").openConnection() as HttpURLConnection
        c.requestMethod="PUT";c.instanceFollowRedirects=false;c.connectTimeout=10000;c.readTimeout=15000;c.doOutput=true;c.setRequestProperty("Authorization","Bearer "+Vault.token)
        try{c.outputStream.use{it.write(bytes)};if(c.responseCode !in 200..299)throw IllegalStateException("Choose a JPEG, PNG or WebP image smaller than 8 MB.")}finally{c.disconnect()}
    }
}
data class Item(val raw:JSONObject){
    val id get()=raw.optString("id");val kind get()=raw.optString("kind");val title get()=raw.optString("title");val artist get()=raw.optString("artist");val album get()=raw.optString("album");val series get()=raw.optString("series");val season get()=raw.optInt("season");val episode get()=raw.optInt("episode");val track get()=raw.optInt("track");val duration get()=raw.optDouble("duration",0.0);val position get()=raw.optDouble("position",0.0);val artworkVersion get()=raw.optString("artwork_version");val artwork get()=raw.optBoolean("artwork");val available get()=raw.optBoolean("available");val description get()=raw.optString("description");val added get()=raw.optLong("added");val updated get()=raw.optLong("updated");val resumable get()=position>8&&position<duration-20
}
fun JSONArray.objects():List<JSONObject> = (0 until length()).mapNotNull{optJSONObject(it)}
fun JSONArray.strings():List<String> = (0 until length()).map{getString(it)}
fun seconds(value:Double):String {val s=value.toLong().coerceAtLeast(0);return if(s>=3600)"%d:%02d:%02d".format(s/3600,(s/60)%60,s%60)else"%d:%02d".format(s/60,s%60)}
