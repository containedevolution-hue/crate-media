package org.cratemedia.app

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import org.json.JSONObject

@UnstableApi
@Composable
internal fun Dictionary(lookup:String,work:Work){
    var entries by remember{mutableStateOf(listOf<JSONObject>())}
    var query by remember{mutableStateOf(lookup)}
    var subject by remember{mutableStateOf("All")}
    var draft by remember{mutableStateOf<JSONObject?>(null)}
    LaunchedEffect(Unit){work{
        entries=Sessions.call("dictionary").getJSONArray("entries").objects()
        if(lookup.isNotBlank()){
            val entry=entries.firstOrNull{it.getString("term").equals(lookup,true)||it.getString("full").equals(lookup,true)}
            Sessions.command("read",entry?.let{it.getString("full")+". "+it.getString("meaning")}?:"Term not found")
        }
    }}
    Column(Modifier.verticalScroll(rememberScrollState())){
        OutlinedTextField(query,{query=it},label={Text("Term, full name or keyword")},modifier=Modifier.fillMaxWidth())
        Choice("Subject",listOf("All")+entries.map{it.getString("subject")}.distinct().sorted(),subject){subject=it}
        TextButton(onClick={draft=JSONObject()}){Text("Add term")}
        draft?.let{entry->
            key(entry){
                val labels=mapOf("term" to "Term","full" to "Full name","subject" to "Subject","meaning" to "What it means","source" to "Where we discussed it")
                val values=remember{mutableStateMapOf<String,String>().apply{labels.keys.forEach{put(it,entry.optString(it))}}}
                labels.forEach{(k,v)->OutlinedTextField(values[k]!!,{values[k]=it},label={Text(v)},singleLine=true,
                    readOnly=entry.has("term") && k in listOf("term","full"),modifier=Modifier.fillMaxWidth())}
                Strip{
                    Button(enabled=values.values.none{it.isBlank()},onClick={work{
                        entries=Sessions.call("define",JSONObject(values.toMap())).getJSONArray("entries").objects()
                        draft=null;query="";subject="All"
                    }}){Text("Save")}
                    TextButton(onClick={draft=null}){Text("Cancel")}
                }
            }
        }
        entries.filter{(subject=="All" || subject==it.getString("subject")) &&
            it.toString().contains(query,true)}.forEach{entry->
            val title=entry.getString("term")+" — "+entry.getString("full")
            val meaning=entry.getString("meaning")
            Text(title,style=MaterialTheme.typography.titleLarge)
            Text(meaning)
            Text(entry.getString("source"),style=MaterialTheme.typography.bodySmall)
            Strip{
                TextButton(onClick={Sessions.command("read","$title. $meaning")}){Text("Read")}
                TextButton(onClick={draft=entry}){Text("Edit")}
            }
        }
    }
}

@UnstableApi
@Composable
internal fun Connections(work:Work){
    var state by remember{mutableStateOf(JSONObject())}
    var voices by remember{mutableStateOf(listOf<JSONObject>())}
    var proposals by remember{mutableStateOf(listOf<JSONObject>())}
    var media by remember{mutableStateOf(listOf<JSONObject>())}
    var search by remember{mutableStateOf("")}
    var lyrics by remember{mutableStateOf("")}
    var voice by remember{mutableStateOf(Sessions.prefs.getString("voiceName","Device voice")!!)}
    fun choose(id:String,name:String){
        Sessions.prefs.edit().putString("voice",id).putString("voiceName",name).apply()
        voice=name
    }
    fun configure(provider:String,value:String)=work{
        state=Sessions.call("configure",fields("name" to provider,"value" to value))
        if(provider=="ElevenLabs"){voices=emptyList();choose("","Device voice")}
    }
    suspend fun refresh(){proposals=Sessions.call("proposals").getJSONArray("rows").objects()}
    LaunchedEffect(Unit){work{state=Sessions.call("connections");refresh()}}
    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("Codex · Home computer",style=MaterialTheme.typography.titleLarge)
        Text("Uses the account signed in to Codex on your computer. Signing out of Sessions removes this phone’s private access.")
        Text("Voice · $voice",style=MaterialTheme.typography.titleLarge)
        Text("Device speech uses your Android speech engine. Selecting an ElevenLabs voice sends spoken text to that service and may incur charges.")
        TextButton(onClick={choose("","Device voice")}){Text("Use device voice")}
        listOf("ElevenLabs","OpenRouter","Model").forEach{name->
            var value by remember{mutableStateOf("")}
            if(name=="OpenRouter")Text("OpenRouter receives the text or media details you choose to summarize. Model defaults to openrouter/auto.")
            if(name=="Model"){
                OutlinedTextField(value,{value=it},label={Text("Model · "+state.optString("model"))},singleLine=true)
            }else OutlinedTextField(value,{value=it},label={Text("$name API key")},singleLine=true,visualTransformation=PasswordVisualTransformation())
            Strip{
                Button(enabled=value.isNotBlank(),onClick={configure(name,value);value=""}){Text("Save on computer")}
                if(state.optBoolean(name))TextButton(onClick={configure(name,"")}){Text("Disconnect $name")}
            }
            if(name=="ElevenLabs" && state.optBoolean(name)){
                TextButton(onClick={work{voices=Sessions.call("voices").getJSONArray("rows").objects()}}){Text("Choose voice")}
                voices.forEach{row->TextButton(onClick={choose(row.getString("id"),row.getString("name"))}){Text(row.getString("name"))}}
            }
        }
        Text("MCP · Model Context Protocol",style=MaterialTheme.typography.titleLarge)
        Text("Allow local assistants connected to Crate to search your media and propose edits. Review changes here before applying them.")
        val enabled=state.optBoolean("MCP")
        Button(onClick={configure("MCP",if(enabled)"" else "enabled")}){Text(if(enabled)"Disconnect MCP" else "Enable MCP")}
        TextButton(onClick={work{refresh()}}){Text("Review suggestions")}
        proposals.forEach{row->
            Text(row.getString("title")+" · "+row.getString("field"))
            if(row.getString("field")=="artwork"){
                val image=remember(row){
                    val bytes=Base64.decode(row.getString("value"),Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inSampleSize=4})
                }
                image?.let{Image(it.asImageBitmap(),"Artwork",Modifier.height(150.dp))}
            }else Text(row.getString("value"))
            Strip{listOf("Apply","Reject").forEach{label->
                Button(onClick={work{
                    Sessions.call("decide",fields("id" to row.getInt("id"),"approve" to (label=="Apply")))
                    refresh()
                }}){Text(label)}
            }}
        }
        OutlinedTextField(search,{search=it},label={Text("Media title or artist")})
        Button(onClick={work{media=Sessions.call("media",fields("search" to search)).getJSONArray("rows").objects()}}){Text("Find media")}
        if(lyrics.isNotEmpty())Text(lyrics)
        media.forEach{item->
            Text(item.getString("title")+(if(!item.optBoolean("artwork"))" · Missing artwork" else ""))
            TextButton(onClick={work{lyrics=Sessions.call("lyrics",fields("id" to item.getString("id"))).getString("text")}}){Text("Lyrics")}
            if(state.optBoolean("OpenRouter"))TextButton(onClick={work{
                Sessions.call("suggest",fields("id" to item.getString("id"),"text" to item.toString()))
                refresh()
            }}){Text("Suggest description with OpenRouter")}
        }
    }
}
