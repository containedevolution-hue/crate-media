package org.cratemedia.app

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

fun fields(vararg entries:Pair<String,Any>)=JSONObject().apply { entries.forEach { put(it.first,it.second) } }

@UnstableApi
object Sessions {
    val enabled=MutableStateFlow(false)
    val status=MutableStateFlow("Stopped")
    val active=MutableStateFlow(false)
    lateinit var prefs:SharedPreferences
    private lateinit var app:Context
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val network by lazy { Api.client().newBuilder().retryOnConnectionFailure(false).build() }

    fun initialize(context:Context){
        app=context.applicationContext
        prefs=app.getSharedPreferences("owner",Context.MODE_PRIVATE)
        enabled.value=Vault.ownerToken.isNotEmpty() && prefs.getString("server","")==Vault.server && Vault.token.isNotEmpty()
    }

    private suspend fun post(server:String,credential:String,data:JSONObject):JSONObject=withContext(Dispatchers.IO){
        val request=okhttp3.Request.Builder().url(Api.normalized(server)+"/listening/v1/replies")
            .header("Authorization",credential)
            .post(Api.encode(data.toString().toByteArray(),"application/json")).build()
        network.newCall(request).execute().use {
            if(it.code==401) throw SecurityException("Owner access expired. Pair again on the computer.")
            check(it.isSuccessful){"Check the home computer and connection before retrying."}
            JSONObject(it.body!!.string())
        }
    }

    suspend fun pair(code:String){
        val server=Vault.server
        val key=post(server,"OwnerCode "+code.trim(),JSONObject()).getString("token")
        check(server==Vault.server && Vault.token.isNotEmpty())
        prefs.edit().clear().putString("server",server).apply()
        Vault.ownerToken=key
        enabled.value=true
    }

    suspend fun call(op:String, data:JSONObject=JSONObject()):JSONObject {
        val key=Vault.ownerToken
        val server=Vault.server
        check(enabled.value && key.isNotEmpty() && prefs.getString("server","")==server)
        try {
            val result=post(server,"Owner "+key,data.put("op",op))
            check(enabled.value && key==Vault.ownerToken)
            return result
        } catch(e:SecurityException){
            if(key==Vault.ownerToken) logout(app)
            throw e
        }
    }

    fun logout(context:Context){
        val key=Vault.ownerToken
        val server=prefs.getString("server","").orEmpty()
        enabled.value=false
        context.stopService(Intent(context,SessionSpeech::class.java))
        prefs.edit().clear().apply()
        Vault.ownerToken=""
        status.value="Stopped"
        if(key.isNotEmpty() && server.isNotEmpty()) scope.launch {
            runCatching { post(server,"Owner "+key,fields("op" to "logout")) }
        }
    }

    fun command(action:String, text:String?=null){
        val intent=Intent(app,SessionSpeech::class.java).setAction(action).putExtra("text",text)
        if(action=="stop") app.stopService(intent) else app.startForegroundService(intent)
    }

    fun mode(thread:String,video:Boolean):String {
        val default=prefs.getString(if(video)"video" else "music","Interrupt")!!
        return prefs.getString("mode:"+thread,default)!!
    }
}
