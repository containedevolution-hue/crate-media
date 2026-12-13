package org.cratemedia.app

import android.os.Build
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
internal fun rememberPairScanner(onMedia: () -> Unit, onOwner: () -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var scanning by remember { mutableStateOf(false) }
    if (scanning) PairScanner(onDismiss = { scanning = false }) { raw ->
        scanning = false
        job = scope.launch {
            message = "Connecting to your home computer…"
            try {
                val qr = runCatching { JSONObject(raw) }.getOrNull()
                require(qr != null && qr.optInt("crate") == 1) { "Scan a pairing code from Crate media on Windows." }
                val server = Api.normalized(qr.optString("server"))
                val owner = qr.optString("access") == "owner"
                val ticket = qr.optString("ticket")
                require(if (owner) ticket.matches(Regex("[a-f0-9]{64}")) else
                    qr.optString("access") == "media" && ticket.matches(Regex("[A-Z]{10}"))) {
                    "Create a new Crate media QR code on Windows."
                }
                val current = Vault.token
                val paired = current.isNotEmpty()
                // A scan must never redirect an existing credential to another host.
                require(!paired || server == Vault.server) { "This code belongs to another server. Your connection has not changed." }
                require(!paired || owner) { "Media is already connected. Choose Owner QR code on Windows to add Sessions." }
                val endpoint = if (paired) Vault.server else server
                suspend fun post(path: String, data: JSONObject, upgrade: Boolean = false) = withContext(Dispatchers.IO) {
                    val headers = if (upgrade) mapOf("Authorization" to "Bearer $current") else emptyMap()
                    Api.call("/api/v1/pairing/$path", "POST", Api.encode(data.toString().toByteArray(), "application/json"),
                        extra = headers, server = endpoint).use { JSONObject(it.body!!.string()) }
                }
                val data = JSONObject().put("name", Build.MODEL).put(if (owner) "ticket" else "code", ticket)
                val request = post(if (owner) "owner-request" else "request", data, paired)
                val access = if (owner) "Owner · media and private Sessions" else "Media only"
                message = "$access\n$server\n\nMatch this text on Windows and approve the request there.\n\n" + request.getString("verification")
                val claim = JSONObject().put("id", request.getString("id")).put("poll", request.getString("poll"))
                repeat(150) {
                    delay(2000)
                    val response = post("claim", claim)
                    if (!response.optBoolean("pending")) {
                        ensureActive()
                        check(Vault.token == current && (!paired || Vault.server == endpoint)) { "Connection changed. Scan again." }
                        if (!paired) {
                            val token = response.getString("token")
                            Vault.server = server
                            Vault.token = token
                            onMedia()
                        }
                        if (owner) {
                            try {
                                Sessions.pair(response.getString("owner_code"))
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) {
                                message = "Media is connected. Sessions could not connect. Create a fresh Owner QR code and scan it from Connection."
                                return@launch
                            }
                            onOwner()
                        }
                        message = "Connected successfully\n$access"
                        return@launch
                    }
                }
                message = "Pairing timed out. Create a new QR code on Windows."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "Could not connect. Check your server and scan again." }
            finally { job = null }
        }
    }
    if (message.isNotEmpty()) {
        fun close() { job?.cancel(); message = "" }
        AlertDialog(onDismissRequest = { close() }, title = { Text("Crate media") },
            text = { Text(message) }, confirmButton = {
                TextButton(onClick = { close() }) { Text(if (job == null) "Done" else "Cancel") }
            })
    }
    return { if (job == null) scanning = true }
}
