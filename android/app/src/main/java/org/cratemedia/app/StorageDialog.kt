package org.cratemedia.app

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
fun StorageDialog(onDismiss:()->Unit,onError:(String)->Unit,initialKind:String="music"){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    val changed by PhoneLibrary.changes.collectAsState();val status by PhoneLibrary.activity.collectAsState()
    var kind by remember{mutableStateOf(initialKind)};var address by remember{mutableStateOf(PhoneLibrary.directAddress)};var addresses by remember{mutableStateOf<List<JSONObject>>(emptyList())};var busy by remember{mutableStateOf(false)}
    fun grant(uri:android.net.Uri){runCatching{context.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}}
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){uris->if(uris.isNotEmpty())scope.launch{busy=true;try{uris.forEach{grant(it)};if(kind=="games")GameFiles.add(context,uris)else PhoneLibrary.add(uris,kind)}catch(e:Exception){onError(e.message?:"Could not add those files.")}finally{busy=false}}}
    val folder=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()){uri->if(uri!=null){grant(uri);PhoneLibrary.watch(uri,kind)}}
    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxWidth().padding(12.dp),shape=androidx.compose.foundation.shape.RoundedCornerShape(18.dp)){
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text("On this phone",style=MaterialTheme.typography.headlineSmall);TextButton(onClick=onDismiss){Text("Close")}}
                Text("Choose titles → Keep on phone for offline playback. Files added here stay on the phone and are copied to the computer over Wi-Fi. Originals are never removed automatically.")
                Text(status,color=MaterialTheme.colorScheme.primary)
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Switch(checked=PhoneLibrary.allKept(),onCheckedChange={PhoneLibrary.keepAll(it)});Text("Keep the full home library",Modifier.padding(start=8.dp))}
                Text("Turning this off keeps existing downloads. Remove individual copies from their title details. Allow enough free phone storage.",style=MaterialTheme.typography.bodySmall)
                Row{listOf("music" to "Music","movies" to "Movies","tv" to "TV","games" to "Games").forEach{(k,label)->FilterChip(selected=kind==k,onClick={kind=k},label={Text(label)},modifier=Modifier.padding(end=5.dp))}}
                Button(enabled=!busy,onClick={pick.launch(if(kind=="games")arrayOf("*/*")else if(kind=="music")arrayOf("audio/*")else arrayOf("video/*","application/octet-stream"))}){Text(if(busy)"Adding files…"else"Add files from phone")}
                TextButton(onClick={folder.launch(null)}){Text("Watch a phone folder")}
                Text("Watched folders copy new files when Android allows background work. Choose Music, Movies, TV or Games before adding a folder. Changes and deletions never overwrite or delete the computer's originals.",style=MaterialTheme.typography.bodySmall)
                key(changed){PhoneLibrary.folders().forEach{f->Column{Text(f.optString("kind").uppercase()+" · "+android.net.Uri.decode(f.optString("uri").substringAfterLast('/')),style=MaterialTheme.typography.bodySmall);TextButton(onClick={PhoneLibrary.unwatch(f.getString("uri"))}){Text("Stop watching")}}}}
                Button(onClick={PhoneLibrary.schedule(true)}){Text("Sync now")}
                HorizontalDivider()
                Text("Direct Wi-Fi or USB",style=MaterialTheme.typography.titleMedium)
                Text("For a direct local connection, use this computer's private address. For a cable, connect the phone, turn on USB tethering in Android, then use the computer's USB network address. The same HTTPS certificate and device approval still apply.",style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(value=address,onValueChange={address=it},label={Text("Computer's private IPv4 address (optional)")},singleLine=true,modifier=Modifier.fillMaxWidth())
                TextButton(onClick={scope.launch{try{addresses=withContext(Dispatchers.IO){Api.json("connection").getJSONArray("addresses").objects()}}catch(e:Exception){onError(e.message?:"Open Server on the computer to see its addresses.")}}}){Text("Find computer addresses")}
                addresses.forEach{a->TextButton(onClick={address=a.getString("address")}){Text(a.getString("name")+" · "+a.getString("address"))}}
                TextButton(onClick={try{PhoneLibrary.directAddress=address;PhoneLibrary.schedule(true)}catch(e:Exception){onError(e.message?:"Enter a private address.")}}){Text("Save connection and sync")}
                Text("Leave the address empty to use the home HTTPS address on Wi-Fi. A saved private address never falls back to mobile data. Clear it when you change networks. USB tethering depends on the phone and computer allowing a network connection.",style=MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                key(changed){PhoneLibrary.summary().forEach{Text(it,style=MaterialTheme.typography.bodySmall)};PhoneLibrary.items().filter{PhoneLibrary.hasImport(it.id)}.forEach{i->TextButton(onClick={PhoneLibrary.forgetImport(i.id)}){Text("Remove phone entry: "+i.title)}}}
                Text("Removing a phone entry leaves the original file in Android Files and any completed computer copy in place. For ZIP imports it removes Crate's extracted phone copy; the original ZIP stays in place. A watched folder can add it again; stop watching that folder first.",style=MaterialTheme.typography.bodySmall)
            }
        }
    }
}
