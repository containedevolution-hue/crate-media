package org.cratemedia.app

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID

@UnstableApi
@Composable
fun OwnerPairing(done:(Boolean)->Unit){
    var code by remember{mutableStateOf("")}
    var error by remember{mutableStateOf("")}
    val scope=rememberCoroutineScope()
    AlertDialog(onDismissRequest={done(false)},title={Text("Owner access")},text={
        Column{
            Text("On Windows, open Crate media → Sessions → Owner access → Create code. Enter the 16 characters here.")
            PairingCode(code, true) { code=it; error="" }
            Text(error)
        }
    },confirmButton={Button(onClick={scope.launch{
        if(code.length!=16){
            error=if(code.length==10) "That looks like a media pairing code. Create an owner code under Sessions." else "Enter all 16 characters of the owner code."
            return@launch
        }
        runCatching{Sessions.pair(code)}.onSuccess{done(true)}.onFailure{error="Check your code and home connection."}
    }}){Text("Pair")}},dismissButton={TextButton(onClick={done(false)}){Text("Cancel")}})
}

@Composable
internal fun Strip(content:@Composable RowScope.()->Unit){
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp),content=content)
}

@Composable
internal fun Choice(label:String,options:List<String>,value:String,select:(String)->Unit){
    Text(label,style=MaterialTheme.typography.titleMedium)
    Strip{options.forEach{v->FilterChip(selected=v==value,onClick={select(v)},label={Text(v)})}}
}

private val modes=listOf("Interrupt","Background","Announce","Notification only","Silent")

@UnstableApi
@Composable
private fun Mode(key:String,title:String,options:List<String>){
    var value by remember(key){mutableStateOf(Sessions.prefs.getString(key,options.first())!!)}
    Choice(title,options,value){
        value=it
        if(it=="Default")Sessions.prefs.edit().remove(key).apply()
        else Sessions.prefs.edit().putString(key,it).apply()
    }
}

@Composable
private fun Dictate(label:String,result:(String)->Unit){
    var error by remember{mutableStateOf(false)}
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){
        if(it.resultCode==Activity.RESULT_OK)
            it.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(result)
    }
    TextButton(onClick={
        runCatching{launcher.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))}
            .onFailure{error=true}
    }){Text(if(error)"Speech unavailable" else label)}
}

@UnstableApi
@Composable
fun SessionsPanel(exit:()->Unit){
    val context=LocalContext.current
    val active by Sessions.active.collectAsState()
    val status by Sessions.status.collectAsState()
    val scope=rememberCoroutineScope()
    var page by remember{mutableStateOf("Sessions")}
    var selected by remember{mutableStateOf<JSONObject?>(null)}
    var error by remember{mutableStateOf("")}
    var lookup by remember{mutableStateOf("")}
    var command by remember{mutableStateOf("")}
    LaunchedEffect(Unit){
        while(isActive){
            runCatching{Sessions.call("access")}
            delay(30000)
        }
    }
    val notify=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){}
    fun listen(){
        if(Build.VERSION.SDK_INT>=33)notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        Sessions.command("start")
    }
    fun work(action:suspend ()->Unit){
        error=""
        scope.launch{try{action()}catch(e:Exception){error="Check your connection and review the session before trying again."}}
    }
    Column(Modifier.fillMaxSize().padding(horizontal=14.dp)){
        Strip{
            listOf("Sessions","Dictionary","Connections","Settings").forEach{tab->
                FilterChip(selected=page==tab,onClick={page=tab;lookup="";command=""},label={Text(tab)})
            }
        }
        Text(status,maxLines=1)
        Strip{
            Button(onClick={if(active)Sessions.command("stop") else listen()}){Text(if(active)"Stop" else "Start listening")}
            Dictate("Voice command"){speech->
                val words=speech.trim()
                val lower=words.lowercase()
                when{
                    lower=="start listening"->listen()
                    lower in listOf("play","pause","next","previous","repeat","stop")->Sessions.command(lower)
                    lower=="continue reading"->Sessions.command("play")
                    lower=="new session"->{page="Sessions";selected=fields("id" to "","name" to "New session")}
                    lower.startsWith("define ")->{page="Dictionary";lookup=words.drop(7)}
                    lower.startsWith("open ")->{page="Sessions";selected=null;command=words.drop(5)}
                    else->error="Say Open and a session name, Define and a term, Play, Pause, Repeat, Previous, Next or Stop."
                }
            }
            listOf("Play","Pause","Repeat","Previous","Next").forEach{label->
                TextButton(onClick={Sessions.command(label.lowercase())}){Text(label)}
            }
        }
        if(error.isNotEmpty())Text(error,color=MaterialTheme.colorScheme.primary)
        Box(Modifier.weight(1f)){
            when(page){
                "Sessions"->if(selected==null)ConversationList(command,{command="";selected=it},::work)
                    else key(selected){Conversation(selected!!,{selected=null},::work)}
                "Dictionary"->key(lookup){Dictionary(lookup,::work)}
                "Connections"->Connections(::work)
                else->Column(Modifier.verticalScroll(rememberScrollState())){
                    Mode("music","Music and general playback",modes)
                    Mode("video","Movies and TV",modes)
                    Mode("button","Headset Next button",listOf("Next","Repeat","Previous"))
                    var speed by remember{mutableFloatStateOf(Sessions.prefs.getFloat("speed",1f))}
                    Text("Speech speed %.1f×".format(speed))
                    Slider(speed,{speed=it;Sessions.prefs.edit().putFloat("speed",it).apply()},valueRange=0.6f..2f)
                    Text("Interrupt pauses playback. Background lowers its volume. Announce waits for Play. Silent keeps replies in your queue.")
                    Button(onClick={Sessions.logout(context);exit()}){Text("Sign out of Sessions")}
                }
            }
        }
    }
}

internal typealias Work = (suspend ()->Unit)->Unit

@UnstableApi
@Composable
private fun ConversationList(command:String,open:(JSONObject)->Unit,work:Work){
    var rows by remember{mutableStateOf(listOf<JSONObject>())}
    var review by remember{mutableStateOf(listOf<JSONObject>())}
    var cursor by remember{mutableStateOf("")}
    var query by remember(command){mutableStateOf(command)}
    var recent by remember{mutableStateOf(false)}
    var warning by remember{mutableStateOf("")}
    suspend fun load(more:Boolean=false){
        val args=JSONObject()
        if(more)args.put("cursor",cursor)
        val data=Sessions.call(if(recent)"recent" else "list",args)
        rows=(if(more)rows else emptyList())+data.getJSONArray("rows").objects()
        review=data.getJSONArray("requests").objects()
        cursor=if(data.isNull("cursor"))"" else data.getString("cursor")
        warning=""
        if(command.isNotBlank())rows.singleOrNull{it.optString("name").equals(command,true)}?.let(open)
    }
    LaunchedEffect(recent,command){
        rows=emptyList()
        runCatching{load()}.onFailure{warning="Could not load sessions. Check Codex on your computer."}
    }
    Column{
        Strip{
            Button(onClick={open(fields("name" to "New session","id" to ""))}){Text("New session")}
            TextButton(onClick={recent=!recent}){Text(if(recent)"Conversations" else "Replies")}
            TextButton(onClick={work{load()}}){Text("Refresh")}
        }
        OutlinedTextField(query,{query=it},label={Text("Find a session")},modifier=Modifier.fillMaxWidth())
        if(warning.isNotEmpty())Text(warning)
        LazyColumn{
            items(review){req->Review(req,work){load()}}
            items(rows.filter{it.getString("name").contains(query,true)}){row->
                val name=row.getString("name")
                ListItem(headlineContent={Text(name,maxLines=2)},supportingContent={
                    Text(if(recent)row.getJSONArray("parts").strings().joinToString(" ") else
                        (if(row.optBoolean("followed"))"Following · " else "")+row.getString("id").takeLast(6),maxLines=2)
                },modifier=Modifier.clickable{
                    if(recent)Sessions.command("read",row.getJSONArray("parts").strings().joinToString(" "))
                    else open(row)
                })
            }
            if(cursor.isNotEmpty())item{TextButton(onClick={work{load(true)}}){Text("More")}}
        }
    }
}

@UnstableApi
@Composable
private fun Review(req:JSONObject,work:Work,refresh:suspend ()->Unit){
    Text("Approval request · "+req.optString("thread").takeLast(6))
    Text(req.getString("detail")+"\n"+req.getString("cwd")+"\n"+req.getString("text"))
    if(req.getBoolean("supported"))Strip{
        listOf("Approve once","Decline").forEach{label->
            Button(onClick={work{
                Sessions.call("approval",fields("id" to req.getString("id"),"fingerprint" to req.getString("fingerprint"),"approve" to (label=="Approve once")))
                refresh()
            }}){Text(label)}
        }
    }
}

@UnstableApi
@Composable
private fun Conversation(row:JSONObject,back:()->Unit,work:Work){
    var id by remember{mutableStateOf(row.getString("id"))}
    var name by remember{mutableStateOf(row.getString("name"))}
    var followed by remember{mutableStateOf(row.optBoolean("followed"))}
    var text by remember{mutableStateOf("")}
    var nonce by remember{mutableStateOf(UUID.randomUUID().toString())}
    var sending by remember{mutableStateOf(false)}
    var messages by remember{mutableStateOf(listOf<JSONObject>())}
    var requests by remember{mutableStateOf(listOf<JSONObject>())}
    var cursor by remember{mutableStateOf("")}
    var archive by remember{mutableStateOf(false)}
    var rename by remember{mutableStateOf(false)}
    var summary by remember{mutableStateOf("")}
    var editing by remember{mutableStateOf(name)}
    var older by remember{mutableStateOf(false)}
    var issue by remember{mutableStateOf("")}
    suspend fun load(more:Boolean=false){
        if(id.isBlank())return
        val args=fields("thread" to id)
        if(more)args.put("cursor",cursor)
        val history=Sessions.call("history",args)
        messages=history.getJSONArray("rows").objects()+(if(more)messages else emptyList())
        requests=history.getJSONArray("requests").objects().filter{it.optString("thread")==id}
        cursor=if(history.isNull("cursor"))"" else history.getString("cursor")
        issue=""
    }
    LaunchedEffect(id,older){
        while(id.isNotEmpty() && !older){
            runCatching{load()}.onFailure{issue="History unavailable"}
            delay(12000)
        }
    }
    if(archive)AlertDialog(onDismissRequest={archive=false},title={Text("Archive $name?")},confirmButton={
        Button(onClick={work{Sessions.call("archive",fields("thread" to id));back()}}){Text("Archive")}
    },dismissButton={TextButton(onClick={archive=false}){Text("Cancel")}})
    Column{
        Text(name,maxLines=2,style=MaterialTheme.typography.titleLarge)
        Strip{
            TextButton(onClick=back,enabled=!sending){Text("Back")}
            if(id.isNotEmpty()){
                TextButton(onClick={work{
                    Sessions.call(if(followed)"unfollow" else "follow",fields("thread" to id,"name" to name))
                    followed=!followed
                }}){Text(if(followed)"Unfollow" else "Follow")}
                TextButton(onClick={rename=!rename}){Text("Rename")}
                TextButton(onClick={archive=true}){Text("Archive")}
                TextButton(onClick={older=false;work{load()}}){Text("Latest")}
            }
        }
        if(rename){
            OutlinedTextField(editing,{editing=it},label={Text("Session name")})
            Button(enabled=editing.isNotBlank(),onClick={work{
                Sessions.call("rename",fields("thread" to id,"name" to editing))
                name=editing;rename=false
            }}){Text("Save name")}
        }
        if(id.isNotEmpty())Mode("mode:"+id,"Notifications",listOf("Default")+modes)
        if(issue.isNotBlank())Text(issue)
        LazyColumn(Modifier.weight(1f),reverseLayout=true){
            items(requests){Review(it,work){load()}}
            if(summary.isNotEmpty())item{Text(summary)}
            items(messages.reversed()){msg->
                val body=msg.getString("text")
                Text(msg.getString("role"),color=MaterialTheme.colorScheme.primary)
                Text(body)
                Strip{
                    TextButton(onClick={Sessions.command("read",body)}){Text("Read")}
                    TextButton(onClick={work{
                        summary=Sessions.call("summary",fields("text" to body)).getString("text")
                        Sessions.command("read",summary)
                    }}){Text("Summarize with OpenRouter")}
                }
            }
            if(cursor.isNotEmpty())item{TextButton(onClick={older=true;work{load(true)}}){Text("Older")}}
        }
        OutlinedTextField(text,{text=it;nonce=UUID.randomUUID().toString()},enabled=!sending,
            label={Text(if(id.isEmpty())"First message" else "Reply to "+name.take(30))},maxLines=4,modifier=Modifier.fillMaxWidth())
        Strip{
            Dictate("Dictate"){if(!sending){text=(text+" "+it).trim();nonce=UUID.randomUUID().toString()}}
            TextButton(onClick={Sessions.command("read","To $name. $text")}){Text("Review")}
            Button(enabled=!sending && text.isNotBlank(),onClick={
                sending=true
                work{
                    try{
                        val args=fields("thread" to id,"name" to if(id.isEmpty())text.take(55) else name,"text" to text,"nonce" to nonce)
                        val result=Sessions.call(if(id.isEmpty())"create" else "send",args)
                        if(id.isEmpty())name=text.take(55)
                        id=result.getString("thread");followed=true;text="";summary="";older=false
                        nonce=UUID.randomUUID().toString()
                        load()
                    }finally{sending=false}
                }
            }){Text("Send")}
        }
    }
}
