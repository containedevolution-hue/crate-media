package org.cratemedia.app

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

private val Ink=Color(0xff121111)
private val Panel=Color(0xff24201e)
private val Accent=Color(0xffee534a)
private val Muted=Color(0xffbeb0a5)
@UnstableApi
class MainActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);Vault.initialize(this);PhoneLibrary.initialize(this);PhoneLibrary.schedule();setContent{MaterialTheme(colorScheme=darkColorScheme(primary=Accent,onPrimary=Color.Black,secondary=Color(0xffe6b49b),background=Ink,surface=Panel,onBackground=Color(0xfff7f2ed),onSurface=Color(0xfff7f2ed))){CrateApp()}}}
    override fun onStop(){super.onStop();if(PlaybackService.now.value?.item?.kind!="music")PlaybackService.instance?.player?.pause()}
}
@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
fun CrateApp(){
    val context=LocalContext.current;val scope=rememberCoroutineScope();val snackbar=remember{SnackbarHostState()}
    val owner by Sessions.enabled.collectAsState()
    var ownerDialog by remember { mutableStateOf(false) }
    LaunchedEffect(Unit){ Sessions.initialize(context) }
    var connected by remember{mutableStateOf(Vault.token.isNotEmpty()&&Vault.server.isNotEmpty())}
    var items by remember{mutableStateOf(PhoneLibrary.items())};var playlists by remember{mutableStateOf(PhoneLibrary.playlists())};var storageOpen by remember{mutableStateOf(false)};var storageKind by remember{mutableStateOf("music")}
    val libraryChanges by PhoneLibrary.changes.collectAsState()
    LaunchedEffect(libraryChanges){items=PhoneLibrary.items();PlaybackService.library=items;playlists=PhoneLibrary.playlists()}
    var tab by rememberSaveable{mutableStateOf("Home")};var musicTab by rememberSaveable{mutableStateOf("Albums")};var search by rememberSaveable{mutableStateOf("")}
    var group by remember{mutableStateOf<List<Item>?>(null)};var selectedSeason by remember{mutableStateOf<Int?>(null)};var groupTitle by remember{mutableStateOf("")};var detail by remember{mutableStateOf<Item?>(null)}
    var editing by remember{mutableStateOf<Item?>(null)};var addToList by remember{mutableStateOf<Item?>(null)};var playlist by remember{mutableStateOf<JSONObject?>(null)};var newList by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")};var loading by remember{mutableStateOf(false)};var showPlayer by remember{mutableStateOf(false)};var queueOpen by remember{mutableStateOf(false)};var noticesOpen by remember{mutableStateOf(false)};var connectionOpen by remember{mutableStateOf(false)}
    val now by PlaybackService.now.collectAsState()
    suspend fun refresh(){loading=true;try{val catalog=Api.json("library").getJSONArray("items");val lists=Api.array("playlists");PhoneLibrary.cache(catalog,lists);items=PhoneLibrary.items();PlaybackService.library=items;playlists=PhoneLibrary.playlists();error="";PhoneLibrary.schedule()}catch(e:Exception){items=PhoneLibrary.items();PlaybackService.library=items;error=if(items.isNotEmpty())"Home computer unavailable. Phone copies are ready to play."else e.message?:"Your home computer is unavailable."}finally{loading=false}}
    fun run(task:suspend()->Unit){scope.launch{try{task()}catch(e:Exception){snackbar.showSnackbar(e.message?:"That could not be completed.")}}}
    fun play(item:Item,rows:List<Item>?=null,fromBeginning:Boolean=false){
        if(item.kind=="games"){
            PlaybackService.instance?.player?.pause();detail=null
            context.startActivity(Intent(context,GameActivity::class.java).putExtra("item_id",item.id));return
        }
        if(!item.available){run{snackbar.showSnackbar("Reconnect the media drive on your home computer.")};return}
        val chosen=rows?:when(item.kind){"music"->items.filter{it.kind=="music"&&it.album==item.album&&it.artist==item.artist}.sortedWith(compareBy<Item>{it.track}.thenBy{it.title});"tv"->items.filter{it.kind=="tv"&&it.series==item.series}.sortedWith(compareBy<Item>{it.season}.thenBy{it.episode});else->listOf(item)}
        val intent=Intent(context,PlaybackService::class.java).setAction("PLAY").putExtra("item",item.raw.toString()).putExtra("queue",JSONArray(chosen.map{it.id}).toString()).putExtra("position",if(fromBeginning||!item.resumable)0.0 else item.position)
        context.startService(intent);detail=null;showPlayer=item.kind!="music"
    }
    val scanPairing = rememberPairScanner(onMedia={connected=true},onOwner={tab="Sessions"})
    LaunchedEffect(connected){if(connected){refresh();while(true){delay(90000);refresh()}}}
    Scaffold(containerColor=Ink,snackbarHost={SnackbarHost(snackbar)},topBar={TopAppBar(title={Column{Text("CRATE",fontWeight=FontWeight.ExtraBold,letterSpacing=4.sp);Text("media",fontSize=11.sp,color=Muted,letterSpacing=5.sp)}},actions={if(connected && owner)TextButton(onClick={tab="Sessions";group=null}){Text("Sessions")};if(connected)TextButton(onClick={storageKind="music";storageOpen=true}){Text("On phone")};TextButton(onClick={connectionOpen=true}){Text("Connection")}},colors=TopAppBarDefaults.topAppBarColors(containerColor=Ink))},bottomBar={Column{now?.let{n->Surface(color=Panel,onClick={showPlayer=true}){Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(n.item.title,maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Bold);Text(if(n.buffering)"Preparing your stream…"else n.item.artist.ifEmpty{n.item.series},fontSize=12.sp,color=Muted,maxLines=1)};TextButton(onClick={PlaybackService.instance?.toggle()}){Text(if(n.playing)"Pause"else"Play")};TextButton(onClick={PlaybackService.instance?.skip(1)}){Text("Next")}}}};if(connected)NavigationBar(containerColor=Ink){listOf("Home","Movies","TV Shows","Music","Games","Search").forEach{t->NavigationBarItem(selected=tab==t,onClick={tab=t;group=null},icon={Text(when(t){"Home"->"⌂";"Movies"->"▶";"TV Shows"->"▣";"Music"->"♫";"Games"->"✚";else->"⌕"},fontSize=23.sp)},label={Text(t,fontSize=10.sp)},colors=NavigationBarItemDefaults.colors(selectedIconColor=Accent,indicatorColor=Panel,selectedTextColor=Color.White,unselectedIconColor=Muted,unselectedTextColor=Muted))}}}}){padding->
        Box(Modifier.fillMaxSize().padding(padding)){
            if(!connected)PairScreen(scanPairing,onConnected={connected=true;scope.launch{snackbar.showSnackbar("Connected successfully · Media only")}},onError={error=it})
            else if(tab=="Sessions" && owner) SessionsPanel { tab="Home" }
            else if(group!=null){val allRows=group!!;val rows=if(allRows.firstOrNull()?.kind=="tv"&&selectedSeason!=null)allRows.filter{it.season==selectedSeason}else allRows;LazyColumn(contentPadding=PaddingValues(18.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){item{TextButton(onClick={group=null}){Text("← Back")};Text(groupTitle,fontSize=30.sp,fontWeight=FontWeight.Bold);Button(onClick={rows.firstOrNull()?.let{play(it,rows)}}){Text("Play all")};if(allRows.firstOrNull()?.kind=="tv")Row(Modifier.horizontalScroll(rememberScrollState())){FilterChip(selected=selectedSeason==null,onClick={selectedSeason=null},label={Text("All seasons")});allRows.map{it.season}.distinct().sorted().forEach{season->FilterChip(selected=selectedSeason==season,onClick={selectedSeason=season},label={Text("Season $season")})}}};items(rows,key={it.id}){i->SongRow(i,onPlay={play(i,rows)},onDetails={detail=i},onQueue={PlaybackService.queue.add(i);run{snackbar.showSnackbar("Added to queue")}})}}}
            else if(tab=="Home"){
                LazyColumn(contentPadding=PaddingValues(bottom=20.dp),verticalArrangement=Arrangement.spacedBy(22.dp)){
                    val featured=items.filter{it.kind!="music"&&it.resumable}.maxByOrNull{it.updated}?:items.maxByOrNull{it.added}
                    item{if(featured!=null)Hero(featured,onPlay={play(featured)},onDetails={detail=featured})else Welcome(loading,error)}
                    val continuing=items.filter{it.kind!="music"&&it.resumable}.sortedByDescending{it.updated}
                    if(continuing.isNotEmpty())item{Shelf("Continue watching",continuing,{detail=it})}
                    val movies=items.filter{it.kind=="movies"}.sortedByDescending{it.added};if(movies.isNotEmpty())item{Shelf("Movies",movies,{detail=it})}
                    val shows=items.filter{it.kind=="tv"}.groupBy{it.series}.toList();if(shows.isNotEmpty())item{Text("TV shows",Modifier.padding(horizontal=18.dp),fontSize=22.sp,fontWeight=FontWeight.Bold);LazyRow(contentPadding=PaddingValues(18.dp),horizontalArrangement=Arrangement.spacedBy(14.dp)){items(shows){(name,rows)->Poster(rows.firstOrNull{it.artwork}?:rows[0],name,false){selectedSeason=null;groupTitle=name;group=rows.sortedWith(compareBy<Item>{it.season}.thenBy{it.episode})}}}}
                    val games=items.filter{it.kind=="games"}.sortedByDescending{it.added};if(games.isNotEmpty())item{Shelf("Games",games,{detail=it})}
                    val albums=items.filter{it.kind=="music"}.groupBy{it.artist to it.album}.toList();if(albums.isNotEmpty())item{Text("Music",Modifier.padding(horizontal=18.dp),fontSize=22.sp,fontWeight=FontWeight.Bold);LazyRow(contentPadding=PaddingValues(18.dp),horizontalArrangement=Arrangement.spacedBy(14.dp)){items(albums){(name,rows)->Poster(rows.firstOrNull{it.artwork}?:rows[0],name.second,true){groupTitle=name.second;group=rows.sortedBy{it.track}}}}}
                }
            }else{
                Column(Modifier.fillMaxSize().padding(horizontal=18.dp)){
                    if(tab=="Games")TextButton(onClick={storageKind="games";storageOpen=true}){Text("Add games from phone")};Text(if(tab=="Search")"Find your next play."else tab,fontSize=32.sp,fontWeight=FontWeight.Bold,modifier=Modifier.padding(vertical=16.dp))
                    if(tab=="Search")OutlinedTextField(value=search,onValueChange={search=it},label={Text("Movies, shows, artists, albums…")},singleLine=true,modifier=Modifier.fillMaxWidth().padding(bottom=14.dp))
                    if(tab=="Music")LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){items(listOf("Albums","Artists","Songs","Playlists")){t->FilterChip(selected=musicTab==t,onClick={musicTab=t},label={Text(t)})}}
                    if(tab=="Music"&&musicTab=="Playlists"){Button(onClick={newList=true}){Text("Create playlist")};LazyColumn{items(playlists){p->ListItem(headlineContent={Text(p.optString("name"))},supportingContent={Text("${p.optJSONArray("items")?.length()?:0} songs")},modifier=Modifier.clickable{playlist=p},colors=ListItemDefaults.colors(containerColor=Ink))}}}
                    else if(tab=="Music"&&musicTab=="Songs"){LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)){items(items.filter{it.kind=="music"},key={it.id}){i->SongRow(i,{play(i)},{detail=i},{PlaybackService.queue.add(i)})}}}
                    else{
                        val matches=when(tab){"Games"->items.filter{it.kind=="games"};"Movies"->items.filter{it.kind=="movies"};"TV Shows"->items.filter{it.kind=="tv"}.groupBy{it.series}.map{(_,v)->v.firstOrNull{it.artwork}?:v.first()};"Music"->items.filter{it.kind=="music"}.groupBy{if(musicTab=="Artists")it.artist else it.artist+" | "+it.album}.map{(_,v)->v.firstOrNull{it.artwork}?:v.first()};else->if(search.isBlank())emptyList()else items.filter{i->listOf(i.title,i.artist,i.album,i.series).any{it.contains(search,true)}}}
                        if(matches.isEmpty())Text(if(error.isNotEmpty())error else if(tab=="Search")"Search your own collection."else"No items here yet. Add folders on the home computer.",color=Muted,modifier=Modifier.padding(vertical=25.dp))
                        LazyVerticalGrid(columns=GridCells.Adaptive(140.dp),horizontalArrangement=Arrangement.spacedBy(16.dp),verticalArrangement=Arrangement.spacedBy(20.dp),contentPadding=PaddingValues(bottom=20.dp)){
                            items(matches,key={it.id}){i->val title=if(tab=="TV Shows")i.series else if(tab=="Music")if(musicTab=="Artists")i.artist else i.album else i.title
                                Poster(i,title,i.kind=="music",fill=true){if(tab=="TV Shows"){selectedSeason=null;groupTitle=i.series;group=items.filter{it.kind=="tv"&&it.series==i.series}.sortedWith(compareBy<Item>{it.season}.thenBy{it.episode})}else if(tab=="Music"){groupTitle=title;group=items.filter{it.kind=="music"&&it.artist==i.artist&&(musicTab=="Artists"||it.album==i.album)}.sortedWith(compareBy<Item>{it.album}.thenBy{it.track})}else detail=i}
                            }
                        }
                    }
                }
            }
        }
    }
    if(storageOpen)StorageDialog(onDismiss={storageOpen=false},onError={message->run{snackbar.showSnackbar(message)}},initialKind=storageKind)
    if(ownerDialog) OwnerPairing { granted -> ownerDialog=false; if(granted){tab="Sessions";scope.launch{snackbar.showSnackbar("Connected successfully · Owner · Media and Sessions")}} }
    if(connectionOpen)AlertDialog(onDismissRequest={connectionOpen=false},title={Text("Your home connection")},text={Column{Text(Vault.server.ifEmpty{"Not paired"});if(connected && !owner)TextButton(onClick={connectionOpen=false;scanPairing()}){Text("Scan QR code")};if(connected && !owner)TextButton(onClick={connectionOpen=false;ownerDialog=true}){Text("Owner access")};TextButton(onClick={noticesOpen=true}){Text("Open-source licenses")};Spacer(Modifier.height(12.dp));Text("Folders and device approvals are managed on your home computer.");if(error.isNotEmpty())Text(error,color=Accent)}},confirmButton={TextButton(onClick={connectionOpen=false;run{refresh()}}){Text("Reconnect")}},dismissButton={TextButton(onClick={PlaybackService.instance?.stopPlayback();Sessions.logout(context);tab="Home";Vault.token="";connected=false;connectionOpen=false}){Text("Pair another server")}})
    detail?.let{i->CrateDialog(onDismiss={detail=null}){Text(if(i.kind=="tv")i.series else i.kind.uppercase(),color=Accent,fontSize=12.sp);Text(i.title,fontSize=30.sp,fontWeight=FontWeight.Bold);Text((if(i.kind=="games")if(i.raw.optString("container")=="gbc")"Game Boy Color"else"Game Boy"else seconds(i.duration))+(if(i.kind=="tv")" · Season ${i.season}, episode ${i.episode}"else""),color=Muted);if(i.description.isNotEmpty())Text(i.description);Button(onClick={play(i)}){Text(if(i.resumable)"Resume"else"Play")};if(i.resumable)TextButton(onClick={play(i,fromBeginning=true)}){Text("Play from beginning")};if(!PhoneLibrary.localOnly(i.id)){if(PhoneLibrary.hasImport(i.id))Text("Original stored in Android Files",color=Muted)else TextButton(onClick={PhoneLibrary.keep(i,!PhoneLibrary.kept(i.id));detail=null}){Text(if(PhoneLibrary.kept(i.id))"Remove phone download"else"Keep on phone")};if(PhoneLibrary.state(i.id).isNotEmpty())Text(PhoneLibrary.state(i.id),color=Muted);TextButton(onClick={editing=i;detail=null}){Text("Edit details / artwork")}}else Text("Phone original - waiting to copy to your computer",color=Muted);if(i.kind=="music"){TextButton(onClick={PlaybackService.queue.add(i);detail=null}){Text("Add to queue")};if(!PhoneLibrary.localOnly(i.id))TextButton(onClick={addToList=i;detail=null}){Text("Add to playlist")}}}}
    editing?.let{i->EditDialog(i,onDismiss={editing=null},onSaved={editing=null;run{refresh()}},onError={message->run{snackbar.showSnackbar(message)}})}
    if(newList){var name by remember{mutableStateOf("")};AlertDialog(onDismissRequest={newList=false},title={Text("Create playlist")},text={OutlinedTextField(value=name,onValueChange={name=it},label={Text("Name")})},confirmButton={TextButton(onClick={run{Api.json("playlists","POST",JSONObject().put("name",name).put("items",JSONArray()));newList=false;refresh()}}){Text("Create")}},dismissButton={TextButton(onClick={newList=false}){Text("Cancel")}})}
    addToList?.let{i->CrateDialog(onDismiss={addToList=null}){Text("Add to playlist",fontSize=24.sp);if(playlists.isEmpty())Text("Create a playlist in Music → Playlists first.");playlists.forEach{p->TextButton(onClick={run{val ids=p.getJSONArray("items");ids.put(i.id);p.put("items",ids);Api.json("playlists","POST",p);addToList=null;refresh()}}){Text(p.optString("name"))}}}}
    playlist?.let{p->CrateDialog(onDismiss={playlist=null}){Text(p.optString("name"),fontSize=28.sp);val rows=p.getJSONArray("items").strings().mapNotNull{id->items.find{it.id==id}};Button(onClick={rows.firstOrNull()?.let{play(it,rows);playlist=null}}){Text("Play all")};rows.forEachIndexed{n,i->Row(verticalAlignment=Alignment.CenterVertically){Text(i.title,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis);TextButton(onClick={run{val ids=p.getJSONArray("items").strings().toMutableList();if(n>0){val id=ids.removeAt(n);ids.add(n-1,id)};p.put("items",JSONArray(ids));Api.json("playlists","POST",p);playlist=null;refresh()}}){Text("↑")};TextButton(onClick={run{val ids=p.getJSONArray("items").strings().toMutableList();ids.remove(i.id);p.put("items",JSONArray(ids));Api.json("playlists","POST",p);playlist=null;refresh()}}){Text("✕")}}};TextButton(onClick={run{Api.json("playlists/"+p.getString("id"),"DELETE");playlist=null;refresh()}}){Text("Delete playlist")}}}
    if(noticesOpen)NoticesDialog{noticesOpen=false}
    if(showPlayer&&now!=null)PlayerDialog(now!!,onDismiss={showPlayer=false},onQueue={queueOpen=true})
    if(queueOpen){var changed by remember{mutableIntStateOf(0)};CrateDialog(onDismiss={queueOpen=false}){Text("Up next",fontSize=28.sp);Text("${PlaybackService.queue.size} songs / episodes",color=Muted);PlaybackService.queue.toList().forEachIndexed{n,i->key(i.id+":"+n+":"+changed){Row(verticalAlignment=Alignment.CenterVertically){Text(i.title,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis);TextButton(onClick={PlaybackService.instance?.reorder(n,n-1);changed++}){Text("↑")};TextButton(onClick={PlaybackService.instance?.remove(n);changed++}){Text("✕")}}}}}}
}
@Composable private fun Welcome(loading:Boolean,error:String){Column(Modifier.padding(24.dp)){Text("YOUR COLLECTION.\nYOUR PLACE.",fontSize=36.sp,fontWeight=FontWeight.ExtraBold);Spacer(Modifier.height(18.dp));Text(if(loading)"Reading your home library…"else error.ifEmpty{"Choose media folders in Crate media on your home computer."},color=Muted)}}
@Composable private fun Hero(item:Item,onPlay:()->Unit,onDetails:()->Unit){Surface(Modifier.fillMaxWidth().padding(horizontal=18.dp),shape=RoundedCornerShape(18.dp),color=Color(0xff3d2924)){Column(Modifier.padding(24.dp)){Text(if(item.resumable)"CONTINUE WATCHING"else"IN YOUR CRATE",color=Color(0xffffb4a6),fontSize=11.sp,letterSpacing=3.sp);Text(item.title,fontSize=34.sp,fontWeight=FontWeight.Bold,modifier=Modifier.padding(vertical=18.dp));Text(item.description.ifEmpty{"Your movies, shows and music. At home, wherever you are."},color=Color(0xffdfc9be),maxLines=3,overflow=TextOverflow.Ellipsis);Row(horizontalArrangement=Arrangement.spacedBy(10.dp),modifier=Modifier.padding(top=20.dp)){Button(onClick=onPlay){Text(if(item.resumable)"▶ Resume"else"▶ Play")};TextButton(onClick=onDetails){Text("Details",color=Color.White)}}}}}
@Composable private fun Shelf(title:String,rows:List<Item>,onItem:(Item)->Unit){Column{Text(title,Modifier.padding(horizontal=18.dp),fontSize=22.sp,fontWeight=FontWeight.Bold);LazyRow(contentPadding=PaddingValues(18.dp),horizontalArrangement=Arrangement.spacedBy(14.dp)){items(rows,key={it.id}){i->Poster(i,i.title,false){onItem(i)}}}}}
private val images=android.util.LruCache<String,android.graphics.Bitmap>(24)
@Composable private fun Poster(item:Item,title:String,square:Boolean,fill:Boolean=false,onClick:()->Unit){
    var bitmap by remember(item.id,item.artworkVersion){mutableStateOf(images.get(item.id+":"+item.artworkVersion))}
    LaunchedEffect(item.id,item.artworkVersion){if(bitmap==null&&item.artwork)runCatching{withContext(Dispatchers.IO){Api.bytes("/api/v1/items/${item.id}/artwork?v=${item.artworkVersion}").let{data->val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(data,0,data.size,opts);opts.inSampleSize=(maxOf(opts.outWidth,opts.outHeight)/600).coerceAtLeast(1);opts.inJustDecodeBounds=false;BitmapFactory.decodeByteArray(data,0,data.size,opts)}}}.getOrNull()?.let{bitmap=it;images.put(item.id+":"+item.artworkVersion,it)}}
    Column((if(fill)Modifier.fillMaxWidth()else Modifier.width(145.dp)).clickable(onClick=onClick)){
        Surface(shape=RoundedCornerShape(10.dp),color=Color(0xff47322b),modifier=Modifier.fillMaxWidth().aspectRatio(if(square)1f else 2f/3f)){
            Box(contentAlignment=Alignment.Center){bitmap?.let{Image(it.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)}?:Text(title.take(1),fontSize=58.sp,color=Color(0xffdfb7a1));if(item.resumable)LinearProgressIndicator(progress={ (item.position/item.duration).toFloat() },modifier=Modifier.align(Alignment.BottomCenter).fillMaxWidth(),color=Accent)}
        }
        Text(title,fontWeight=FontWeight.SemiBold,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.padding(top=9.dp));Text(if(item.kind=="music")item.artist else if(item.kind=="tv")"S${item.season} · E${item.episode}"else if(item.kind=="games")if(item.raw.optString("container")=="gbc")"Game Boy Color"else"Game Boy"else seconds(item.duration),color=Muted,fontSize=11.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}
@Composable private fun SongRow(item:Item,onPlay:()->Unit,onDetails:()->Unit,onQueue:()->Unit){Surface(color=Panel,shape=RoundedCornerShape(8.dp)){Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f).clickable(onClick=onPlay).padding(7.dp)){Text(item.title,maxLines=1,overflow=TextOverflow.Ellipsis);Text(if(item.kind=="tv")"Season ${item.season} · Episode ${item.episode}"else item.artist+" · "+item.album,color=Muted,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)};TextButton(onClick=onQueue){Text("＋")};TextButton(onClick=onDetails){Text("•••")}}}}
@Composable private fun CrateDialog(onDismiss:()->Unit,content:@Composable ColumnScope.()->Unit){Dialog(onDismissRequest=onDismiss){Surface(shape=RoundedCornerShape(18.dp),color=Panel){Column(Modifier.verticalScroll(rememberScrollState()).padding(22.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){TextButton(onClick=onDismiss){Text("Close")}};content()}}}}
@Composable private fun PairScreen(scanPairing:()->Unit,onConnected:()->Unit,onError:(String)->Unit){
    var server by rememberSaveable{mutableStateOf(Vault.server)};var name by rememberSaveable{mutableStateOf(android.os.Build.MODEL)};var code by rememberSaveable{mutableStateOf("")};var status by remember{mutableStateOf("")};var busy by remember{mutableStateOf(false)};val scope=rememberCoroutineScope()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
        Text("Bring your collection\ncloser.",fontSize=38.sp,fontWeight=FontWeight.ExtraBold);Text("On Windows, open Server and choose Media QR code or Owner QR code for media and private Sessions. Scan here, then approve the matching request on Windows.",color=Muted)
        Button(enabled=!busy,onClick=scanPairing){Text("Scan QR code")}
        Text("Or use Server → Create pairing code for media only.",color=Muted)
        OutlinedTextField(value=server,onValueChange={server=it},label={Text("Home server's https:// address")},modifier=Modifier.fillMaxWidth(),singleLine=true)
        OutlinedTextField(value=name,onValueChange={name=it},label={Text("This device's name")},modifier=Modifier.fillMaxWidth(),singleLine=true)
        PairingCode(code, false, Modifier.fillMaxWidth()) { code=it; if(!busy) status="" }
        Button(enabled=!busy,onClick={scope.launch{
            if(code.length!=10){
                status=if(code.length==16) "That looks like a Sessions owner code. Use Server → Create pairing code first." else "Enter all 10 characters from Server → Create pairing code."
                return@launch
            }
            busy=true;try{Vault.server=Api.normalized(server);val result=Api.json("pairing/request","POST",JSONObject().put("name",name).put("code",code));status="Approve this device on the computer. Match: "+result.getString("verification");var paired=false;repeat(140){if(!paired){delay(2000);val claim=Api.json("pairing/claim","POST",JSONObject().put("id",result.getString("id")).put("poll",result.getString("poll")));if(!claim.optBoolean("pending")){Vault.token=claim.getString("token");paired=true;onConnected()}}};if(!paired)status="The pairing request expired. Create another code."}catch(e:Exception){status=e.message?:"Could not reach the home computer.";onError(status)}finally{busy=false}}}){Text(if(busy)"Waiting for approval…"else"Connect")};Text(status,color=Muted)
    }
}
@Composable private fun EditDialog(item:Item,onDismiss:()->Unit,onSaved:()->Unit,onError:(String)->Unit){
    val scope=rememberCoroutineScope();val context=LocalContext.current;var title by remember{mutableStateOf(item.title)};var artist by remember{mutableStateOf(item.artist)};var album by remember{mutableStateOf(item.album)};var series by remember{mutableStateOf(item.series)};var season by remember{mutableStateOf(item.season.toString())};var episode by remember{mutableStateOf(item.episode.toString())};var track by remember{mutableStateOf(item.track.toString())};var description by remember{mutableStateOf(item.description)}
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->if(uri!=null)scope.launch{try{val bytes=withContext(Dispatchers.IO){context.contentResolver.openInputStream(uri)?.use{input->val out=java.io.ByteArrayOutputStream();val buf=ByteArray(8192);while(out.size()<=8*1024*1024){val n=input.read(buf);if(n<0)break;out.write(buf,0,n)};out.toByteArray()}?:byteArrayOf()};Api.upload(item.id,bytes);images.remove(item.id);onSaved()}catch(e:Exception){onError(e.message?:"Could not save artwork.")}}}
    CrateDialog(onDismiss){Text("Edit details",fontSize=26.sp);OutlinedTextField(title,{title=it},label={Text("Title")});if(item.kind=="music"){OutlinedTextField(artist,{artist=it},label={Text("Artist")});OutlinedTextField(album,{album=it},label={Text("Album")});OutlinedTextField(track,{track=it},label={Text("Track")})};if(item.kind=="tv"){OutlinedTextField(series,{series=it},label={Text("Show")});OutlinedTextField(season,{season=it},label={Text("Season")});OutlinedTextField(episode,{episode=it},label={Text("Episode")})};OutlinedTextField(description,{description=it},label={Text("Description")});TextButton(onClick={pick.launch("image/*")}){Text("Choose artwork")};Button(onClick={scope.launch{try{Api.json("items/"+item.id,"PUT",JSONObject().put("title",title).put("artist",artist).put("album",album).put("series",series).put("season",season.toIntOrNull()?:0).put("episode",episode.toIntOrNull()?:0).put("track",track.toIntOrNull()?:0).put("description",description));onSaved()}catch(e:Exception){onError(e.message?:"Could not save details.")}}}){Text("Save details")}}
}
@UnstableApi
@Composable private fun PlayerDialog(now:NowPlaying,onDismiss:()->Unit,onQueue:()->Unit){
    val service=PlaybackService.instance;var slider by remember(now.item.id){mutableFloatStateOf(now.position.toFloat())};var dragging by remember{mutableStateOf(false)};var changed by remember{mutableIntStateOf(0)}
    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxWidth().padding(8.dp),color=Ink,shape=RoundedCornerShape(14.dp)){Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text(now.item.title,Modifier.weight(1f),fontWeight=FontWeight.Bold,maxLines=2);TextButton(onClick=onDismiss){Text("Minimize")}}
            if(now.item.kind!="music"&&service!=null)AndroidView(factory={c->PlayerView(c).apply{player=service.player;useController=false;keepScreenOn=true}},update={it.player=service?.player},modifier=Modifier.fillMaxWidth().aspectRatio(16f/9f))
            if(now.message.isNotEmpty())Text(now.message,color=Accent)else if(now.buffering)Text("Preparing your stream…",color=Muted)
            Slider(value=if(dragging)slider else now.position.toFloat(),onValueChange={dragging=true;slider=it},onValueChangeFinished={service?.seek(slider.toDouble());dragging=false},valueRange=0f..now.item.duration.toFloat().coerceAtLeast(1f))
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(seconds(now.position),color=Muted,fontSize=12.sp);Text(seconds(now.item.duration),color=Muted,fontSize=12.sp)}
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){TextButton(onClick={service?.skip(-1)}){Text("Previous")};TextButton(onClick={service?.seek(now.position-10)}){Text("−10")};Button(onClick={service?.toggle()}){Text(if(now.playing)"Pause"else"Play")};TextButton(onClick={service?.seek(now.position+10)}){Text("+10")};TextButton(onClick={service?.skip(1)}){Text("Next")}}
            if(now.item.kind!="music"){Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("auto","original","1080p","720p").forEach{q->FilterChip(selected=PlaybackService.quality==q,onClick={PlaybackService.quality=q;service?.start(now.item,now.position);changed++},label={Text(q.replaceFirstChar{it.uppercase()})})}}}
            val streams=now.item.raw.optJSONObject("streams")
            streams?.optJSONArray("audio")?.objects()?.takeIf{it.size>1}?.let{tracks->Text("Audio",color=Muted);Row(Modifier.horizontalScroll(rememberScrollState())){tracks.forEach{s->val n=s.optInt("index");FilterChip(selected=PlaybackService.audioIndex==n,onClick={PlaybackService.audioIndex=n;service?.start(now.item,now.position);changed++},label={Text(s.optJSONObject("tags")?.optString("language")?.ifEmpty{null}?:s.optString("codec_name"))})}}}
            streams?.optJSONArray("subtitles")?.objects()?.takeIf{it.isNotEmpty()}?.let{tracks->Text("Subtitles",color=Muted);Row(Modifier.horizontalScroll(rememberScrollState())){FilterChip(selected=PlaybackService.subtitleIndex==null,onClick={PlaybackService.subtitleIndex=null;service?.start(now.item,now.position);changed++},label={Text("Off")});tracks.forEach{s->val n=s.optInt("index");FilterChip(selected=PlaybackService.subtitleIndex==n,onClick={PlaybackService.subtitleIndex=n;service?.start(now.item,now.position);changed++},label={Text(s.optJSONObject("tags")?.optString("language")?.ifEmpty{null}?:s.optString("codec_name"))})}}}
            Row(Modifier.horizontalScroll(rememberScrollState())){TextButton(onClick={PlaybackService.shuffle=!PlaybackService.shuffle;changed++}){Text(if(PlaybackService.shuffle)"Shuffle on"else"Shuffle off")};TextButton(onClick={PlaybackService.repeat=when(PlaybackService.repeat){"off"->"all";"all"->"one";else->"off"};changed++}){Text("Repeat "+PlaybackService.repeat)};TextButton(onClick=onQueue){Text("Queue")};TextButton(onClick={service?.stopPlayback();onDismiss()}){Text("Stop")}}
        }}
    }
}

@Composable private fun NoticesDialog(onDismiss:()->Unit){
    val assets=LocalContext.current.assets
    val files=remember{val result=mutableListOf<String>();fun walk(path:String){assets.list(path)?.forEach{name->val full="$path/$name";if(assets.list(full)?.isNotEmpty()==true)walk(full)else result.add(full)}};walk("notices");result.sorted()}
    var selected by remember{mutableStateOf<String?>(null)}
    val content=remember(selected){selected?.let{assets.open(it).bufferedReader().use{reader->reader.readText()}}?:""}
    Dialog(onDismissRequest=onDismiss){Surface(color=Panel,shape=RoundedCornerShape(14.dp)){Column(Modifier.fillMaxWidth().heightIn(max=650.dp).padding(18.dp)){Row{TextButton(onClick={if(selected!=null)selected=null else onDismiss()}){Text(if(selected!=null)"← Licenses"else"Close")}};if(selected==null){Text("Open-source licenses",fontSize=24.sp);LazyColumn{items(files){file->TextButton(onClick={selected=file}){Text(file.removePrefix("notices/"))}}}}else Text(content,modifier=Modifier.verticalScroll(rememberScrollState()),fontSize=12.sp)}}}
}
