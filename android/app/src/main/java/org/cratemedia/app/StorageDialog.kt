package org.cratemedia.app

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
fun StorageDialog(onDismiss:()->Unit,onAdded:(String)->Unit,onOpen:(String)->Unit,initialKind:String="music"){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    val changed by PhoneLibrary.changes.collectAsState();val status by PhoneLibrary.activity.collectAsState()
    var kind by remember{mutableStateOf(initialKind)};var address by remember{mutableStateOf(PhoneLibrary.directAddress)}
    var addresses by remember{mutableStateOf<List<JSONObject>>(emptyList())};var busy by remember{mutableStateOf(false)}
    var connection by remember{mutableStateOf(false)};var error by remember{mutableStateOf("")}
    val files=remember(changed){PhoneLibrary.phoneFiles()}
    fun grant(uri:android.net.Uri){runCatching{context.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}}
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){uris->if(uris.isNotEmpty())scope.launch{
        busy=true;error=""
        try{uris.forEach{grant(it)};if(kind=="games")GameFiles.add(context,uris)else PhoneLibrary.add(uris,kind);onAdded(kind)}
        catch(e:Exception){error=e.message?:"Could not add these files."}finally{busy=false}
    }}
    val folder=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()){uri->if(uri!=null){grant(uri);PhoneLibrary.watch(uri,kind)}}
    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxWidth().padding(12.dp),shape=androidx.compose.foundation.shape.RoundedCornerShape(18.dp)){
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text("On phone",style=MaterialTheme.typography.headlineSmall);TextButton(onClick=onDismiss){Text("Close")}}
                Row(Modifier.horizontalScroll(rememberScrollState())){listOf("music" to "Music","movies" to "Movies","tv" to "TV","games" to "Games").forEach{(k,label)->FilterChip(selected=kind==k,onClick={kind=k},label={Text(label)},modifier=Modifier.padding(end=5.dp))}}
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Button(enabled=!busy,onClick={pick.launch(if(kind=="games")arrayOf("*/*")else if(kind=="music")arrayOf("audio/*")else arrayOf("video/*","application/octet-stream"))}){Text(if(busy)"Adding…"else"Add files from phone")}
                    TextButton(onClick={PhoneLibrary.schedule(true)}){Text("Sync now")}
                }
                if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
                Text(status,color=MaterialTheme.colorScheme.primary)
                Text("Files · ${files.size}",style=MaterialTheme.typography.titleMedium)
                if(files.isEmpty())Text("No phone files")else LazyColumn(Modifier.fillMaxWidth().heightIn(max=224.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    items(files,key={it.id}){file->Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                        Column(Modifier.weight(1f).clickable{onOpen(file.id)}.padding(vertical=5.dp)){
                            Text(file.title,maxLines=2,overflow=TextOverflow.Ellipsis)
                            Text(file.status,style=MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick={PhoneLibrary.removePhoneFile(file)}){Text(if(file.privateCopy)"Remove copy"else"Remove entry")}
                    }}
                }
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Switch(checked=PhoneLibrary.allKept(),onCheckedChange={PhoneLibrary.keepAll(it)});Text("Keep full library",Modifier.padding(start=8.dp))}
                TextButton(onClick={folder.launch(null)}){Text("Watch folder")}
                key(changed){PhoneLibrary.folders().forEach{f->Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                    Text(android.net.Uri.decode(f.optString("uri").substringAfterLast('/')),Modifier.weight(1f),maxLines=2,overflow=TextOverflow.Ellipsis)
                    TextButton(onClick={PhoneLibrary.unwatch(f.getString("uri"))}){Text("Stop watching")}
                }}}
                HorizontalDivider()
                TextButton(onClick={connection=!connection}){Text("Wi-Fi / USB "+if(connection)"−"else"+")}
                if(connection){
                    OutlinedTextField(value=address,onValueChange={address=it},label={Text("Computer address (optional)")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    Text("USB: enable USB tethering.",style=MaterialTheme.typography.bodySmall)
                    TextButton(onClick={scope.launch{try{addresses=withContext(Dispatchers.IO){Api.json("connection").getJSONArray("addresses").objects()}}catch(e:Exception){error=e.message?:"Computer unavailable."}}}){Text("Find computer addresses")}
                    addresses.forEach{a->TextButton(onClick={address=a.getString("address")}){Text(a.getString("name")+" · "+a.getString("address"))}}
                    TextButton(onClick={try{PhoneLibrary.directAddress=address;PhoneLibrary.schedule(true);connection=false;error=""}catch(e:Exception){error=e.message?:"Check the address."}}){Text("Save and sync")}
                }
            }
        }
    }
}
