package org.cratemedia.app

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** A private, bundled player. No remote pages, file URLs or credentials enter
 * this WebView. The native side supplies only the selected cartridge bytes. */
class GameActivity:ComponentActivity(){
    private lateinit var web:WebView
    private val rom=CompletableDeferred<ByteArray>()
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState);Vault.initialize(this);PhoneLibrary.initialize(this)
        val item=PhoneLibrary.items().find{it.id==intent.getStringExtra("item_id")&&it.kind=="games"}?:run{finish();return}
        WindowCompat.setDecorFitsSystemWindows(window,false)
        WindowInsetsControllerCompat(window,window.decorView).apply{hide(WindowInsetsCompat.Type.systemBars());systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE}
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        web=WebView(this);web.setBackgroundColor(Color.rgb(18,17,17));setContentView(web)
        web.settings.apply{javaScriptEnabled=true;domStorageEnabled=true;setSupportZoom(false);allowFileAccess=false;allowContentAccess=false;javaScriptCanOpenWindowsAutomatically=false;setSupportMultipleWindows(false);mediaPlaybackRequiresUserGesture=false;mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW}
        web.addJavascriptInterface(object{
            @JavascriptInterface fun close(){runOnUiThread{finish()}}
            @JavascriptInterface fun orientation(value:String){runOnUiThread{requestedOrientation=when(value){"portrait"->ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;"landscape"->ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;else->ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR}}}
            @JavascriptInterface fun title()=item.title
            @JavascriptInterface fun identity()=Vault.server+"|"+item.id
        },"CrateGameNative")
        web.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=request.url.toString()!="https://appassets.androidplatform.net/games/index.html"
            override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse {
                val uri=request.url
                if(uri.scheme!="https"||uri.host!="appassets.androidplatform.net"||request.method!="GET")return denied()
                return try{
                    if(uri.path=="/game.rom")return WebResourceResponse("application/octet-stream",null,ByteArrayInputStream(runBlocking{rom.await()}))
                    val path=uri.path?.removePrefix("/")?:return denied()
                    if(!path.startsWith("games/")||path.contains("..")||!path.matches(Regex("[A-Za-z0-9/_.-]+")))return denied()
                    val type=when(path.substringAfterLast('.')){"html"->"text/html";"js"->"application/javascript";"css"->"text/css";"wasm"->"application/wasm";else->return denied()}
                    WebResourceResponse(type,if(type=="application/wasm")null else "UTF-8",200,"OK",mapOf("Cache-Control" to "no-store","Content-Security-Policy" to "default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'; connect-src 'self'; media-src 'self' blob:; object-src 'none'; base-uri 'none'"),assets.open(path))
                }catch(_:Exception){denied()}
            }
        }
        onBackPressedDispatcher.addCallback(this){web.evaluateJavascript("if(window.CrateClose)window.CrateClose();else CrateGameNative.close();",null)}
        web.loadUrl("https://appassets.androidplatform.net/games/index.html")
        lifecycleScope.launch(Dispatchers.IO){try{
            val local=PhoneLibrary.localUri(item.id)
            val bytes=if(local!=null)contentResolver.openInputStream(Uri.parse(local))!!.use{bounded(it)}else Api.call("/api/v1/items/${item.id}/file").use{r->r.body!!.byteStream().use{bounded(it)}}
            require(bytes.size>=0x150){"This cartridge is incomplete."};rom.complete(bytes)
        }catch(e:Exception){rom.completeExceptionally(e)}}
    }
    private fun bounded(input:java.io.InputStream):ByteArray{val out=ByteArrayOutputStream();val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;require(out.size()+n<=16_000_000){"Choose a cartridge under 16 MB."};out.write(b,0,n)};return out.toByteArray()}
    private fun denied()=WebResourceResponse("text/plain","UTF-8",403,"Unavailable",mapOf("Cache-Control" to "no-store"),ByteArrayInputStream("This game or player file is unavailable.".toByteArray()))
    override fun onPause(){if(::web.isInitialized){web.evaluateJavascript("window.CratePause&&window.CratePause();",null);web.onPause()};super.onPause()}
    override fun onResume(){super.onResume();if(::web.isInitialized)web.onResume()}
    override fun onDestroy(){rom.cancel();if(::web.isInitialized){web.removeJavascriptInterface("CrateGameNative");web.destroy()};super.onDestroy()}
}
