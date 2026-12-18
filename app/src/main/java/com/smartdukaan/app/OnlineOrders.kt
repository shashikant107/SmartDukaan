package com.smartdukaan.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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

private data class OnlineOrderLine(val productId: String, val name: String, val quantity: Int, val unitPrice: Double)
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

private fun apiResponse(connection: HttpURLConnection): String {
    val code = connection.responseCode
    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
    val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    if (code !in 200..299) {
        val message = if (code == 409) {
            "Cannot accept this order: it may already be processed, the product is unavailable, or stock is insufficient. Refresh orders, check stock and publish products again, or reject the order."
        } else {
            try { JSONObject(response).optString("error", "Request failed ($code).") }
            catch (_: Exception) { "Request failed ($code)." }
        }
        throw IllegalStateException(message)
    }
    return response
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
        val response = apiResponse(connection)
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
                    OnlineOrderLine(line.optString("productId"), line.optString("productName"), line.optInt("quantity"), line.optDouble("unitPrice"))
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

private suspend fun updateOwnerOrderRequest(baseUrl: String, token: String, orderId: String, status: String): JSONObject = withContext(Dispatchers.IO) {
    val connection = (URL(baseUrl.trimEnd('/') + "/api/owner/orders/" + orderId).openConnection() as HttpURLConnection).apply {
        requestMethod = "PATCH"
        connectTimeout = 15000
        readTimeout = 15000
        doOutput = true
        setRequestProperty("Authorization", "Bearer $token")
        setRequestProperty("Content-Type", "application/json; charset=utf-8")
        setRequestProperty("Accept", "application/json")
    }
    try {
        connection.outputStream.bufferedWriter(Charsets.UTF_8).use {
            it.write(JSONObject().put("status", status).toString())
        }
        JSONObject(apiResponse(connection))
    } finally {
        connection.disconnect()
    }
}

private suspend fun publishCatalogRequest(
    baseUrl: String,
    token: String,
    shopName: String,
    localProducts: String
): JSONObject = withContext(Dispatchers.IO) {
    val saved = JSONArray(localProducts)
    val products = JSONArray()
    for (index in 0 until saved.length()) {
        val product = saved.optJSONObject(index) ?: continue
        val name = product.optString("name").trim()
        val barcode = product.optString("barcode").trim()
        // Older saved products do not persist their generated ID. Recreate the
        // exact stable ID used by MainActivity.loadProducts() for those records.
        val savedId = product.optString("id").trim()
        val id = savedId.ifBlank {
            java.util.UUID.nameUUIDFromBytes(
                "${barcode}|${name}|${index}".toByteArray(Charsets.UTF_8)
            ).toString()
        }
        val price = product.optDouble("sellingPrice", Double.NaN)
        val stock = product.optInt("stock", 0)
        if (id.isBlank() || name.isBlank() || !price.isFinite() || price < 0 || stock < 0) continue
        products.put(JSONObject().apply {
            put("id", id)
            put("name", name)
            put("category", product.optString("category"))
            put("sellingPrice", price)
            put("stock", stock)
        })
    }
    if (products.length() == 0) throw IllegalStateException("No valid products found. Add products with a selling price first.")
    val payload = JSONObject().apply {
        put("shopName", shopName.ifBlank { "Smart Dukaan Shop" })
        put("products", products)
    }
    val connection = (URL(baseUrl.trimEnd('/') + "/api/owner/catalog").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = 20000
        readTimeout = 20000
        doOutput = true
        setRequestProperty("Authorization", "Bearer $token")
        setRequestProperty("Content-Type", "application/json; charset=utf-8")
        setRequestProperty("Accept", "application/json")
    }
    try {
        connection.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(payload.toString()) }
        JSONObject(apiResponse(connection))
    } finally {
        connection.disconnect()
    }
}

@Composable
internal fun OnlineOrdersScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    onStockChanged: (Map<String, Int>) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE) }
    var workerUrl by remember { mutableStateOf(prefs.getString("orders_worker_url", "") ?: "") }
    var orders by remember { mutableStateOf<List<OnlineOrder>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var publishing by remember { mutableStateOf(false) }
    var updatingOrderId by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var shopUrl by remember { mutableStateOf(prefs.getString("customer_shop_url", null)) }
    var loaded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun validBaseUrl(): String? {
        val base = workerUrl.trim().removeSuffix("/")
        if (!base.startsWith("https://") || base.contains(" ")) {
            error = "Enter your Cloudflare Worker HTTPS URL first."
            return null
        }
        return base
    }

    fun refresh() {
        val base = validBaseUrl() ?: return
        scope.launch {
            busy = true
            error = null
            message = null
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


    fun updateOrderStatus(order: OnlineOrder, nextStatus: String) {
        val base = validBaseUrl() ?: return
        scope.launch {
            updatingOrderId = order.id
            error = null
            message = null
            try {
                val token = firebaseIdToken()
                if (token.isBlank()) throw IllegalStateException("Please sign in again.")
                val updateResult = updateOwnerOrderRequest(base, token, order.id, nextStatus)
                if (nextStatus == "accepted") {
                    val stockRows = updateResult.optJSONArray("stocks") ?: JSONArray()
                    val stockUpdates = buildMap {
                        for (index in 0 until stockRows.length()) {
                            val row = stockRows.getJSONObject(index)
                            put(row.optString("productId"), row.optInt("stock"))
                        }
                    }
                    if (stockUpdates.isNotEmpty()) onStockChanged(stockUpdates)
                }
                orders = ownerOrdersRequest(base, token)
                loaded = true
                prefs.edit().putString("orders_worker_url", base).apply()
                message = when (nextStatus) {
                    "accepted" -> "Order accepted. Stock was deducted."
                    "rejected" -> "Order rejected."
                    "ready" -> "Order marked ready for pickup."
                    "collected" -> "Order marked collected."
                    else -> "Order updated."
                }
            } catch (e: Exception) {
                error = e.message ?: "Could not update this order."
            } finally {
                updatingOrderId = null
            }
        }
    }

    fun publishProducts() {
        val base = validBaseUrl() ?: return
        scope.launch {
            publishing = true
            error = null
            message = null
            try {
                val token = firebaseIdToken()
                if (token.isBlank()) throw IllegalStateException("Please sign in again.")
                val productJson = prefs.getString("products", "[]") ?: "[]"
                val shopName = prefs.getString("invoice_shop_name", "Smart Dukaan Shop") ?: "Smart Dukaan Shop"
                val result = publishCatalogRequest(base, token, shopName, productJson)
                shopUrl = result.optString("shopUrl").takeIf { it.startsWith("https://") }
                shopUrl?.let { savedUrl ->
                    prefs.edit().putString("customer_shop_url", savedUrl).apply()
                }
                message = "Published ${result.optInt("published")} products successfully."
                prefs.edit().putString("orders_worker_url", base).apply()
            } catch (e: Exception) {
                error = e.message ?: "Could not publish products. Please try again."
            } finally {
                publishing = false
            }
        }
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Row {
                TextButton(onClick = onBack) { Text("‹ Back") }
                Text("Online Orders", color = OrdersNavy, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = { refresh() }, enabled = !busy && !publishing) { Icon(Icons.Default.Refresh, contentDescription = "Refresh orders") }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Cloudflare Worker URL", color = OrdersNavy, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = workerUrl,
                    onValueChange = { workerUrl = it; error = null; message = null },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("https://your-worker.workers.dev") },
                    label = { Text("Worker HTTPS URL") }
                )
                Button(onClick = { publishProducts() }, enabled = !busy && !publishing, modifier = Modifier.fillMaxWidth()) {
                    if (publishing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                    else Text("Publish Products Online")
                }
                OutlinedButton(onClick = { refresh() }, enabled = !busy && !publishing, modifier = Modifier.fillMaxWidth()) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text(if (loaded) "Refresh orders" else "Connect and load orders")
                }
                Text("Only product name, category, selling price and stock are published. Purchase prices and private records stay on this phone.", color = Color.Gray, fontSize = 11.sp)
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        message?.let { Text(it, color = OrdersTeal, fontWeight = FontWeight.SemiBold, fontSize = 13.sp) }
        shopUrl?.let { url ->
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFEAF5F3))) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Your customer shop link", color = OrdersNavy, fontWeight = FontWeight.Bold)
                    Text(url, color = OrdersTeal, fontSize = 12.sp)
                    Button(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Smart Dukaan shop link", url))
                            message = "Shop link copied. You can paste it in Chrome or WhatsApp."
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Copy shop link") }
                    Text("Share this link only after checking the products and shop details.", color = Color.Gray, fontSize = 10.sp)
                }
            }
        }
        if (busy && !loaded) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = androidx.compose.ui.Alignment.Center) { CircularProgressIndicator() }
        } else if (loaded && orders.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = androidx.compose.ui.Alignment.Center) {
                Text("No online pickup orders yet.", color = Color.Gray)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                orders.forEach { order ->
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
                            if (order.status in listOf("pending", "accepted", "ready")) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    when (order.status) {
                                        "pending" -> {
                                            Button(
                                                onClick = { updateOrderStatus(order, "accepted") },
                                                enabled = updatingOrderId == null,
                                                modifier = Modifier.weight(1f)
                                            ) { Text(if (updatingOrderId == order.id) "Updating…" else "Accept") }
                                            OutlinedButton(
                                                onClick = { updateOrderStatus(order, "rejected") },
                                                enabled = updatingOrderId == null,
                                                modifier = Modifier.weight(1f)
                                            ) { Text("Reject") }
                                        }
                                        "accepted" -> Button(
                                            onClick = { updateOrderStatus(order, "ready") },
                                            enabled = updatingOrderId == null,
                                            modifier = Modifier.fillMaxWidth()
                                        ) { Text(if (updatingOrderId == order.id) "Updating…" else "Mark Ready") }
                                        "ready" -> Button(
                                            onClick = { updateOrderStatus(order, "collected") },
                                            enabled = updatingOrderId == null,
                                            modifier = Modifier.fillMaxWidth()
                                        ) { Text(if (updatingOrderId == order.id) "Updating…" else "Mark Collected") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
