package org.cratemedia.app

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.*
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class NowPlaying(val item:Item,val position:Double=0.0,val playing:Boolean=false,val buffering:Boolean=true,val message:String="",val mode:String="direct")
@UnstableApi
class PlaybackService:MediaSessionService(){
    companion object{
        val now=MutableStateFlow<NowPlaying?>(null)
        var instance:PlaybackService?=null
        var library:List<Item> = emptyList()
        var queue:MutableList<Item> = mutableListOf()
        var shuffle=false
        var repeat="off"
        var quality="auto"
        var audioIndex:Int?=null
        var subtitleIndex:Int?=null
    }
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    lateinit var player:ExoPlayer
    private var session:MediaSession?=null
    private var playback:JSONObject?=null
    private var queueIndex=0
    private var changing=false
    private var startJob:Job?=null
    private var retries=0
    private var timelineStart:Long?=null
    private val position:Double get(){
        var shift=0.0
        if(playback?.optString("mode")!="direct"&&!player.currentTimeline.isEmpty){
            val window=player.currentTimeline.getWindow(player.currentMediaItemIndex,Timeline.Window())
            if(window.windowStartTimeMs!=C.TIME_UNSET){
                if(timelineStart==null)timelineStart=window.windowStartTimeMs
                shift=(window.windowStartTimeMs-(timelineStart?:window.windowStartTimeMs)).coerceAtLeast(0L)/1000.0
            }
        }
        return (playback?.optDouble("offset",0.0)?:0.0)+shift+player.currentPosition/1000.0
    }
    override fun onCreate(){
        super.onCreate();instance=this;Vault.initialize(this);PhoneLibrary.initialize(this)
        val http=OkHttpDataSource.Factory(Api.client()).setDefaultRequestProperties(mapOf("Authorization" to "Bearer "+Vault.token))
        val data=DefaultDataSource.Factory(this,http)
        player=ExoPlayer.Builder(this).setMediaSourceFactory(DefaultMediaSourceFactory(data)).setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(15000,60000,2000,3000).build()).build()
        val forwarded=object:ForwardingPlayer(player){
            override fun getDuration():Long=(now.value?.item?.duration?.times(1000))?.toLong()?:super.getDuration()
            override fun getCurrentPosition():Long=(this@PlaybackService.position*1000).toLong()
            override fun getContentPosition():Long=currentPosition
            override fun seekTo(positionMs:Long){seek(positionMs/1000.0)}
            override fun seekTo(mediaItemIndex:Int,positionMs:Long){seek(positionMs/1000.0)}
            override fun seekToNext(){skip(1)}
            override fun seekToNextMediaItem(){skip(1)}
            override fun seekToPrevious(){skip(-1)}
            override fun seekToPreviousMediaItem(){skip(-1)}
            override fun hasNextMediaItem()=queueIndex<queue.size-1||repeat=="all"
            override fun hasPreviousMediaItem()=queueIndex>0||repeat=="all"
            override fun getAvailableCommands():Player.Commands=super.getAvailableCommands().buildUpon().add(Player.COMMAND_SEEK_TO_NEXT).add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM).add(Player.COMMAND_SEEK_TO_PREVIOUS).add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM).build()
        }
        val intent=Intent(this,MainActivity::class.java)
        session=MediaSession.Builder(this,forwarded).setSessionActivity(PendingIntent.getActivity(this,0,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()
        player.addListener(object:Player.Listener{
            override fun onIsPlayingChanged(isPlaying:Boolean){update();if(!isPlaying&&!changing)scope.launch{save()}}
            override fun onPlaybackStateChanged(state:Int){update();if(state==Player.STATE_ENDED&&!changing){scope.launch{save();skip(1)}}}
            override fun onPlayerError(error:PlaybackException){val current=now.value?:return;if(changing)return;if(PhoneLibrary.localUri(current.item.id)!=null){now.value=current.copy(buffering=false,playing=false,message="This phone cannot play that local file. Remove Crate's download and stream a compatible version from the computer.")}else if(retries++<3){scope.launch{delay((retries*1500).toLong());if(playback?.optString("mode")!="convert")quality="1080p";start(current.item,position)}}else now.value=current.copy(buffering=false,playing=false,message="Playback stopped. Check your home connection or try another quality.")}
        })
        scope.launch{var tick=0;while(isActive){delay(1000);update();if(++tick%10==0)save()}}
    }
    override fun onGetSession(controllerInfo:MediaSession.ControllerInfo):MediaSession?=session
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        if(intent?.action=="PLAY"){
            val item=Item(JSONObject(intent.getStringExtra("item")?:"{}"));val ids=JSONArray(intent.getStringExtra("queue")?:"[]").strings()
            queue=ids.mapNotNull{id->library.find{it.id==id}}.toMutableList();if(queue.isEmpty())queue.add(item);queueIndex=queue.indexOfFirst{it.id==item.id}.coerceAtLeast(0)
            retries=0;audioIndex=null;subtitleIndex=null;start(item,intent.getDoubleExtra("position",if(item.resumable)item.position else 0.0))
        }
        return super.onStartCommand(intent,flags,startId)
    }
    fun start(item:Item,at:Double){
        startJob?.cancel();startJob=scope.launch{
            changing=true
            try{
                save();player.pause();playback?.let{runCatching{if(it.has("id"))Api.json("playback/"+it.getString("id"),"DELETE")}};playback=null
                now.value=NowPlaying(item,at,buffering=true)
                val local=PhoneLibrary.localUri(item.id)
                if(local!=null){
                    playback=JSONObject().put("mode","direct").put("offset",0)
                    val metadata=MediaMetadata.Builder().setTitle(item.title).setArtist(item.artist).setAlbumTitle(item.album).build()
                    player.setMediaItem(MediaItem.Builder().setMediaId(item.id).setUri(local).setMediaMetadata(metadata).build(),(at*1000).toLong());player.prepare();player.playWhenReady=true
                    now.value=NowPlaying(item,at,buffering=true,mode="phone");return@launch
                }
                val body=JSONObject().put("item_id",item.id).put("position",at.coerceAtLeast(0.0)).put("native",true).put("quality",quality).put("codecs",JSONArray(listOf("h264","hevc","vp9","av1","mpeg4","aac","mp3","flac","opus","vorbis","pcm_s16le","pcm_s24le")))
                audioIndex?.let{body.put("audio_index",it)};subtitleIndex?.let{body.put("subtitle_index",it)}
                val result=Api.json("playback","POST",body);playback=result;timelineStart=null
                val metadata=MediaMetadata.Builder().setTitle(item.title).setArtist(if(item.kind=="tv")item.series else item.artist).setAlbumTitle(item.album).build()
                val media=MediaItem.Builder().setMediaId(item.id).setUri(Vault.server+result.getString("url")).setMediaMetadata(metadata)
                if(result.getString("mode")!="direct")media.setMimeType(MimeTypes.APPLICATION_M3U8)
                if(!result.isNull("subtitle_url"))media.setSubtitleConfigurations(listOf(MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(Vault.server+result.getString("subtitle_url"))).setMimeType(MimeTypes.TEXT_VTT).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).setLabel("Subtitles").build()))
                player.setMediaItem(media.build(),if(result.getString("mode")=="direct")(at*1000).toLong()else 0L);player.prepare();player.playWhenReady=true
                now.value=NowPlaying(item,at,buffering=true,mode=result.getString("mode"))
            }catch(e:CancellationException){throw e}catch(e:Exception){now.value=NowPlaying(item,at,buffering=false,message=e.message?:"The home computer is unavailable.")}
            finally{changing=false}
        }
    }
    fun seek(to:Double){val item=now.value?.item?:return;val target=to.coerceIn(0.0,item.duration);if(playback?.optString("mode")=="direct")player.seekTo((target*1000).toLong())else start(item,target)}
    fun toggle(){if(player.playWhenReady)player.pause()else{if(player.playbackState==Player.STATE_IDLE)now.value?.let{start(it.item,it.position)}else player.play()}}
    fun skip(direction:Int){if(queue.isEmpty())return;val next=if(repeat=="one"&&direction==1)queueIndex else if(shuffle)queue.indices.random()else queueIndex+direction;if(next !in queue.indices&&repeat!="all"){player.pause();return};queueIndex=(next+queue.size)%queue.size;retries=0;audioIndex=null;subtitleIndex=null;start(queue[queueIndex],0.0)}
    fun reorder(from:Int,to:Int){if(from !in queue.indices||to !in queue.indices)return;val current=now.value?.item?.id;val item=queue.removeAt(from);queue.add(to,item);queueIndex=queue.indexOfFirst{it.id==current}.coerceAtLeast(0)}
    fun remove(index:Int){if(index !in queue.indices)return;val current=now.value?.item?.id;queue.removeAt(index);queueIndex=queue.indexOfFirst{it.id==current}.coerceAtLeast(0)}
    fun stopPlayback(){scope.launch{save();playback?.let{runCatching{if(it.has("id"))Api.json("playback/"+it.getString("id"),"DELETE")}};playback=null;player.stop();now.value=null;stopSelf()}}
    private fun update(){if(changing)return;val old=now.value?:return;now.value=old.copy(position=position.coerceIn(0.0,old.item.duration),playing=player.isPlaying,buffering=player.playbackState==Player.STATE_BUFFERING)}
    private suspend fun save(){val item=now.value?.item?:return;val at=position.coerceIn(0.0,item.duration);PhoneLibrary.progress(item,at);val s=playback?:return;if(s.has("id"))runCatching{Api.json("progress","PUT",JSONObject().put("item_id",item.id).put("position",at).put("session_id",s.getString("id")))}}
    override fun onDestroy(){session?.release();player.release();instance=null;scope.cancel();super.onDestroy()}
}
