package com.smartdukaan.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

private val OrdersNavy = Color(0xFF172B4D)
private val OrdersTeal = Color(0xFF00897B)
private fun ordersMoney(value: Double): String = String.format(Locale.US, "%.2f", value)

private data class OnlineOrderLine(val name: String, val quantity: Int, val unitPrice: Double)
private data class OnlineOrder(
    val id: String,
    val customerName: String,
    val customerPhone: String,
    val items: List<OnlineOrderLine>,
    val total: Double,
    val status: String,
    val createdAt: Long
)

private suspend fun firebaseIdToken(): String = suspendCancellableCoroutine { continuation ->
    val user = FirebaseAuth.getInstance().currentUser
    if (user == null) {
        continuation.resume("")
    } else {
        user.getIdToken(false).addOnCompleteListener { task ->
            if (continuation.isActive) {
                continuation.resume(if (task.isSuccessful) task.result?.token.orEmpty() else "")
            }
        }
    }
}

private suspend fun ownerOrdersRequest(baseUrl: String, token: String): List<OnlineOrder> = withContext(Dispatchers.IO) {
    val connection = (URL(baseUrl.trimEnd('/') + "/api/owner/orders").openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = 15000
        readTimeout = 15000
        setRequestProperty("Authorization", "Bearer $token")
        setRequestProperty("Accept", "application/json")
    }
    try {
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val response = stream.bufferedReader().use { it.readText() }
        if (code !in 200..299) throw IllegalStateException(JSONObject(response).optString("error", "Could not load orders."))
        val array = JSONObject(response).optJSONArray("orders") ?: JSONArray()
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val lines = item.optJSONArray("items") ?: JSONArray()
            OnlineOrder(
                item.optString("id"),
                item.optString("customerName"),
                item.optString("customerPhone"),
                (0 until lines.length()).map { lineIndex ->
                    val line = lines.getJSONObject(lineIndex)
                    OnlineOrderLine(line.optString("productName"), line.optInt("quantity"), line.optDouble("unitPrice"))
                },
                item.optDouble("totalAmount"),
                item.optString("status"),
                item.optLong("createdAt")
            )
        }
    } finally {
        connection.disconnect()
    }
}

@Composable
internal fun OnlineOrdersScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE) }
    var workerUrl by remember { mutableStateOf(prefs.getString("orders_worker_url", "") ?: "") }
    var orders by remember { mutableStateOf<List<OnlineOrder>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        val base = workerUrl.trim().removeSuffix("/")
        if (!base.startsWith("https://") || base.contains(" ")) {
            error = "Enter your Cloudflare Worker HTTPS URL first."
            return
        }
        scope.launch {
            busy = true
            error = null
            try {
                val token = firebaseIdToken()
                if (token.isBlank()) throw IllegalStateException("Please sign in again.")
                orders = ownerOrdersRequest(base, token)
                loaded = true
                prefs.edit().putString("orders_worker_url", base).apply()
            } catch (e: Exception) {
                error = e.message ?: "Could not connect. Check the Worker URL and internet."
            } finally {
                busy = false
            }
        }
    }

    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Row {
                TextButton(onClick = onBack) { Text("‹ Back") }
                Text("Online Orders", color = OrdersNavy, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = { refresh() }, enabled = !busy) { Icon(Icons.Default.Refresh, contentDescription = "Refresh orders") }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Cloudflare Worker URL", color = OrdersNavy, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = workerUrl,
                    onValueChange = { workerUrl = it; error = null },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("https://your-worker.workers.dev") },
                    label = { Text("Worker HTTPS URL") }
                )
                Button(onClick = { refresh() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                    else Text(if (loaded) "Refresh orders" else "Connect and load orders")
                }
                Text("Your customer shop link and order management use this Worker. Only your signed-in shop account can view these orders.", color = Color.Gray, fontSize = 11.sp)
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        if (busy && !loaded) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = androidx.compose.ui.Alignment.Center) { CircularProgressIndicator() }
        } else if (loaded && orders.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = androidx.compose.ui.Alignment.Center) {
                Text("No online pickup orders yet.", color = Color.Gray)
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(orders, key = { it.id }) { order ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(order.customerName, color = OrdersNavy, fontWeight = FontWeight.Bold)
                                Text(order.status.replaceFirstChar { it.uppercase() }, color = if (order.status == "pending") Color(0xFFD07818) else OrdersTeal, fontWeight = FontWeight.SemiBold)
                            }
                            Text(order.customerPhone, color = Color.Gray, fontSize = 12.sp)
                            order.items.forEach { line ->
                                Text("${line.name} × ${line.quantity}  •  ₹${ordersMoney(line.unitPrice * line.quantity)}", color = OrdersNavy, fontSize = 13.sp)
                            }
                            HorizontalDivider()
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Pickup • Pay at shop", color = Color.Gray, fontSize = 11.sp)
                                Text("₹${ordersMoney(order.total)}", color = OrdersNavy, fontWeight = FontWeight.Bold)
                            }
                            Text("Order ${order.id.take(8)} • ${SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(order.createdAt * 1000))}", color = Color.Gray, fontSize = 10.sp)
                        }
                    }
                }
            }
        }
    }
}
