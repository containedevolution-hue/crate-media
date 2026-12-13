package org.cratemedia.app

import android.app.*
import android.content.*
import android.media.*
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import android.speech.tts.*
import android.util.Base64
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File

@UnstableApi
class SessionSpeech:Service(){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private lateinit var engine:TextToSpeech
    private lateinit var controls:MediaSession
    private var ready=false
    private var listening=false
    private var busy=false
    private var after=0
    private var paused=false
    private var current:JSONObject?=null
    private var position=0
    private var generation=0
    private var speechPaused=false
    private var progress:Job?=null
    private var audio:MediaPlayer?=null
    private var remote:Job?=null
    private var interrupted:PlaybackService?=null
    private var mediaId:String?=null
    private var resume=false
    private var lower=false
    private var volume=1f
    private val notices=mutableSetOf<Int>()
    private val previous=ArrayDeque<JSONObject>()
    private var definition:String?=null
    private var announcement=false
    private var waitAfter=false
    private var lastAction="start"
    private var finishing=false
    private val unplug=object:BroadcastReceiver(){
        override fun onReceive(context:Context,intent:Intent){ shutdown("Earpiece disconnected") }
    }
    private fun headphones()=getSystemService(AudioManager::class.java)
        .getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in listOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,AudioDeviceInfo.TYPE_WIRED_HEADPHONES,AudioDeviceInfo.TYPE_USB_HEADSET) }

    override fun onBind(intent:Intent?):IBinder?=null
    override fun onCreate(){
        super.onCreate()
        Vault.initialize(this)
        Sessions.initialize(this)
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("sessions","Sessions",NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel("replies","Session alerts",NotificationManager.IMPORTANCE_DEFAULT))
        startForeground(920,notification("Listening controls",false))
        Sessions.active.value=true
        registerReceiver(unplug,IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        controls=MediaSession(this,"Crate Sessions")
        controls.setCallback(object:MediaSession.Callback(){
            override fun onPause()=act("pause")
            override fun onPlay()=act("play")
            override fun onSkipToNext()=act(Sessions.prefs.getString("button","Next")!!.lowercase())
            override fun onSkipToPrevious()=act("previous")
            override fun onStop()=act("stop")
        })
        engine=TextToSpeech(this){ result->scope.launch {
            if(result!=TextToSpeech.SUCCESS){shutdown("Check your speech engine");return@launch}
            engine.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            engine.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
                override fun onStart(id:String){}
                override fun onDone(id:String){scope.launch{if(id==generation.toString()) completed()}}
                override fun onError(id:String){scope.launch{if(id==generation.toString()) shutdown("Speech unavailable")}}
            })
            ready=true
            act(lastAction)
            while(isActive && !finishing){
                if(listening && current==null && !busy && !paused) {
                    try { poll() } catch(e:Exception){Sessions.status.value="Waiting for the home computer"}
                }
                delay(5000)
            }
        }}
    }
    private fun notification(text:String,alert:Boolean):Notification {
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        val builder=Notification.Builder(this,if(alert)"replies" else "sessions")
            .setContentTitle("Crate media").setContentText(text).setContentIntent(open)
            .setSmallIcon(android.R.drawable.ic_media_play).setVisibility(Notification.VISIBILITY_SECRET)
        if(!alert) listOf("play","pause","stop").forEachIndexed { i,action->
            val event=PendingIntent.getService(this,i,Intent(this,SessionSpeech::class.java).setAction(action),PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(Notification.Action.Builder(null,action.replaceFirstChar{it.uppercase()},event).build())
        }
        return builder.build()
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        lastAction=intent?.action?:"stop"
        if(lastAction=="read")definition=intent?.getStringExtra("text")
        if(ready)act(lastAction)
        return START_NOT_STICKY
    }
    private fun updateControls(){
        controls.isActive=current!=null || definition!=null
        controls.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS)
            .setState(if(paused)PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING,0,1f).build())
    }
    private fun act(action:String){
        if(finishing || !Sessions.enabled.value)return
        if(current?.optBoolean("saving")==true && action!="stop")return
        when(action){
            "stop"->shutdown("Stopped")
            "start"->{ listening=true;paused=false;Sessions.status.value="Waiting for replies";if(current!=null)read() }
            "read"->{
                speechPaused=paused
                cancelSpeech()
                paused=false
                interrupt(false)
                speak(definition.orEmpty())
            }
            "pause"->{ cancelSpeech();paused=true;Sessions.status.value="Paused";updateControls() }
            "play","repeat"->{
                cancelSpeech()
                paused=false
                announcement=false
                if(action=="repeat")position=0
                if(current==null && definition==null)scope.launch {runCatching{poll(true)}.onFailure{shutdown("No reply available")}}
                else read()
            }
            "next"->{if(current!=null){cancelSpeech();definition=null;finishReply()}}
            "previous"->if(previous.isNotEmpty()){
                cancelSpeech()
                definition=null
                current=previous.removeLast()
                position=0
                paused=false
                announcement=false
                read()
            }
        }
    }

    private suspend fun poll(force:Boolean=false){
        if(busy)return
        busy=true
        try{
            val response=Sessions.call("queue",fields("after" to if(force)0 else after))
            if(current!=null || definition!=null || paused || finishing)return
            val manager=getSystemService(NotificationManager::class.java)
            if(response.getJSONArray("requests").length()>0)manager.notify(923,notification("Owner review requested",true))
            else manager.cancel(923)
            val rows=response.getJSONArray("rows").objects()
            after=if(rows.size==20 && !force)rows.last().getInt("seq") else 0
            for(row in rows){
                val video=PlaybackService.now.value?.item?.kind?.let{it!="music"}?:false
                val mode=if(force)"Interrupt" else Sessions.mode(row.getString("thread"),video)
                if(mode=="Silent")continue
                if(mode=="Notification only"){
                    if(notices.add(row.getInt("seq")))manager.notify(921,notification("New session reply",true))
                    continue
                }
                after=0
                current=row
                position=row.getInt("position")
                announcement=!force
                waitAfter=mode=="Announce"
                interrupt(mode=="Background")
                read()
                return
            }
            Sessions.status.value=if(rows.isEmpty())"Waiting for replies" else "Replies waiting"
            if(!listening)shutdown("No waiting reply")
        } finally {busy=false}
    }
    private fun interrupt(background:Boolean){
        if(interrupted!=null)return
        val service=PlaybackService.instance?:return
        if(!service.player.isPlaying)return
        interrupted=service
        mediaId=service.player.currentMediaItem?.mediaId
        volume=service.player.volume
        lower=background
        resume=!lower
        if(lower)service.player.volume=volume*0.2f else service.player.pause()
    }
    private fun restore(){
        val service=interrupted
        interrupted=null
        if(service!=null && service===PlaybackService.instance){
            if(lower)service.player.volume=volume
            if(resume && service.player.currentMediaItem?.mediaId==mediaId && !service.player.playWhenReady && headphones())
                service.player.play()
        }
        resume=false
    }
    private fun read(){
        if(paused || finishing)return
        definition?.let { speak(it);return }
        val row=current?:return
        interrupt(false)
        Sessions.status.value=row.getString("name")
        val parts=row.getJSONArray("parts")
        if(announcement)speak(row.getString("name")+". New reply.")
        else if(position>=parts.length())finishReply()
        else speak(parts.getString(position))
    }
    private fun speak(text:String){
        if(text.isBlank()){scope.launch{yield();completed()};return}
        if(!headphones()){shutdown("Connect your earpiece first");return}
        updateControls()
        val version=++generation
        val prefs=Sessions.prefs
        val voice=prefs.getString("voice","").orEmpty()
        val speed=prefs.getFloat("speed",1f)
        if(voice.isBlank()){
            engine.setSpeechRate(speed)
            val blocks=text.chunked(3000)
            blocks.forEachIndexed { i,part->
                val tag=if(i==blocks.lastIndex)version.toString() else "part"
                if(engine.speak(part,TextToSpeech.QUEUE_ADD,null,tag)==TextToSpeech.ERROR)shutdown("Speech unavailable")
            }
        }else{
            remote=scope.launch{
                try{
                    val data=Sessions.call("speech",fields("voice" to voice,"text" to text)).getString("audio")
                    if(version!=generation || !headphones()){shutdown("Speech interrupted");return@launch}
                    val file=File.createTempFile("speech",".mp3",cacheDir)
                    try{
                        file.writeBytes(Base64.decode(data,Base64.DEFAULT))
                        audio=MediaPlayer().apply{
                            setDataSource(file.path)
                            setOnCompletionListener{if(version==generation)completed()}
                            prepare()
                            playbackParams=playbackParams.setSpeed(speed)
                            start()
                        }
                    }finally{file.delete()}
                }catch(e:CancellationException){throw e}
                catch(e:Exception){shutdown("Check ElevenLabs or choose device speech")}
            }
        }
    }
    private fun completed(){
        audio?.release()
        audio=null
        if(definition!=null){
            definition=null
            if(speechPaused){
                paused=true
                restore()
                updateControls()
                Sessions.status.value="Press Play to continue"
                return
            }
            if(current==null){restore();updateControls();if(!listening)shutdown("Stopped");return}
        }else if(announcement){
            announcement=false
            if(waitAfter){paused=true;restore();updateControls();Sessions.status.value="Press Play for the reply";return}
        }else{
            position++
            val row=current?:return
            if(position<row.getJSONArray("parts").length())save(row,position,false)
        }
        read()
    }
    private fun save(row:JSONObject,at:Int,heard:Boolean){
        if(row.optBoolean("replay"))return
        val previousSave=progress
        progress=scope.launch{
            previousSave?.join()
            runCatching{Sessions.call("progress",fields("seq" to row.getInt("seq"),"position" to at,"heard" to heard))}
        }
    }
    private fun finishReply(){
        val row=current?:return
        if(busy && row.optBoolean("saving"))return
        row.put("saving",true)
        busy=true
        scope.launch{
            try{
                progress?.join()
                if(!row.optBoolean("replay")) Sessions.call("progress",fields("seq" to row.getInt("seq"),"position" to 0,"heard" to true))
                row.remove("saving")
                previous.addLast(row.put("replay",true))
                if(previous.size>10)previous.removeFirst()
                current=null
                paused=false
                restore()
                updateControls()
                if(!listening)shutdown("Stopped") else Sessions.status.value="Waiting for replies"
            }catch(e:Exception){shutdown("Could not save progress. Reconnect to resume.")}
            finally{busy=false}
        }
    }
    private fun cancelSpeech(){
        generation++
        remote?.cancel()
        audio?.release()
        audio=null
        engine.stop()
    }
    private fun shutdown(reason:String){
        finishing=true
        Sessions.status.value=reason
        stopSelf()
    }
    override fun onDestroy(){
        finishing=true
        scope.cancel()
        cancelSpeech()
        engine.shutdown()
        unregisterReceiver(unplug)
        controls.release()
        restore()
        Sessions.active.value=false
        getSystemService(NotificationManager::class.java).apply{cancel(921);cancel(923)}
        super.onDestroy()
    }
}
