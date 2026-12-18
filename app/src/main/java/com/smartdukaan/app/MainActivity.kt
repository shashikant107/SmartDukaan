package com.smartdukaan.app

import android.app.Activity
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.File
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.Date
import java.text.SimpleDateFormat
import java.util.concurrent.TimeUnit
import com.google.firebase.FirebaseException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import com.google.firebase.auth.GoogleAuthProvider
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest

private val Navy = Color(0xFF10243E)
private val Blue = Color(0xFF246BCE)
private val Bg = Color(0xFFF5F7FB)
private val Teal = Color(0xFF159A91)
private val SoftBlue = Color(0xFFEAF2FF)

private data class Product(
    val name: String,
    val category: String,
    val purchasePrice: Double,
    val sellingPrice: Double,
    val stock: Int,
    val expiryDate: String = "",
    val barcode: String = "",
    val id: String = java.util.UUID.randomUUID().toString()
)

private data class SaleItem(
    val productName: String,
    val quantity: Int,
    val unitPrice: Double,
    val purchasePrice: Double? = null
)

private data class Sale(
    val createdAt: Long,
    val items: List<SaleItem>,
    val total: Double,
    val customerName: String = "",
    val customerPhone: String = "",
    val paymentMethod: String = "Cash"
)

private data class Customer(val name: String, val phone: String, val balance: Double)
private data class CustomerTransaction(val id: Long, val createdAt: Long, val customerName: String, val customerPhone: String, val type: String, val amount: Double, val note: String = "")
private data class Expense(val createdAt: Long, val category: String, val amount: Double, val note: String = "")
private data class SupplierPurchase(val createdAt: Long, val amount: Double, val paid: Double, val note: String = "", val dueAt: Long = 0L)
private data class SupplierPayment(val createdAt: Long, val amount: Double, val note: String = "")
private data class Supplier(val name: String, val phone: String, val purchases: List<SupplierPurchase> = emptyList(), val payments: List<SupplierPayment> = emptyList())
private data class SupplierPaymentHistoryEntry(val createdAt: Long, val supplierName: String, val amount: Double, val balanceAfter: Double)

private fun supplierBalanceAfterPayment(supplier: Supplier, at: Long): Double {
    val purchasesUpToDate = supplier.purchases.filter { it.createdAt <= at }
    val paymentsUpToDate = supplier.payments.filter { it.createdAt <= at }
    return (purchasesUpToDate.sumOf { it.amount } -
        purchasesUpToDate.sumOf { it.paid } -
        paymentsUpToDate.sumOf { it.amount }).coerceAtLeast(0.0)
}

private fun loadSuppliers(context: Context): List<Supplier> {
    val raw = context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE).getString("suppliers", "[]") ?: "[]"
    return try {
        val a = JSONArray(raw)
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val p = o.optJSONArray("purchases") ?: JSONArray()
            val payments = o.optJSONArray("payments") ?: JSONArray()
            Supplier(o.optString("name"), o.optString("phone"), (0 until p.length()).map { j ->
                val x = p.getJSONObject(j)
                SupplierPurchase(x.optLong("createdAt"), x.optDouble("amount"), x.optDouble("paid"), x.optString("note"), x.optLong("dueAt"))
            }, (0 until payments.length()).map { j ->
                val x = payments.getJSONObject(j)
                SupplierPayment(x.optLong("createdAt"), x.optDouble("amount"), x.optString("note"))
            })
        }
    } catch (_: Exception) { emptyList() }
}

private fun saveSuppliers(context: Context, suppliers: List<Supplier>) {
    val a = JSONArray()
    suppliers.forEach { supplier ->
        val purchases = JSONArray()
        supplier.purchases.forEach { p ->
            purchases.put(JSONObject().apply {
                put("createdAt", p.createdAt); put("amount", p.amount); put("paid", p.paid); put("note", p.note); put("dueAt", p.dueAt)
            })
        }
        val payments = JSONArray()
        supplier.payments.forEach { p -> payments.put(JSONObject().apply { put("createdAt", p.createdAt); put("amount", p.amount); put("note", p.note) }) }
        a.put(JSONObject().apply { put("name", supplier.name); put("phone", supplier.phone); put("purchases", purchases); put("payments", payments) })
    }
    context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE).edit().putString("suppliers", a.toString()).apply()
    CloudBackup.push(context, "suppliers")
}
private fun loadExpenses(context: Context): List<Expense> {
    val raw = context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE).getString("expenses", "[]") ?: "[]"
    return try { val a = JSONArray(raw); (0 until a.length()).map { val o = a.getJSONObject(it); Expense(o.optLong("createdAt"), o.optString("category"), o.optDouble("amount"), o.optString("note")) } } catch (_: Exception) { emptyList() }
}
private const val SUPPLIER_DUE_CHANNEL = "smart_dukaan_supplier_due"
private const val SUPPLIER_DUE_WORK = "smart_dukaan_supplier_due_daily"

class SupplierDueReminderWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        if (Build.VERSION.SDK_INT >= 33 &&
            applicationContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return Result.success()
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val endOfToday = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 23); set(java.util.Calendar.MINUTE, 59)
            set(java.util.Calendar.SECOND, 59); set(java.util.Calendar.MILLISECOND, 999)
        }.timeInMillis
        val startOfToday = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(
                SUPPLIER_DUE_CHANNEL, "Supplier payment reminders", NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "Reminders for supplier payments due today or overdue." })
        }
        val prefs = applicationContext.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE)
        loadSuppliers(applicationContext).forEach { supplier ->
            val pending = (supplier.purchases.sumOf { it.amount } -
                supplier.purchases.sumOf { it.paid } - supplier.payments.sumOf { it.amount }).coerceAtLeast(0.0)
            val dueAt = supplier.purchases.filter { it.dueAt > 0L }.minOfOrNull { it.dueAt } ?: return@forEach
            if (pending <= 0.0 || dueAt > endOfToday) return@forEach
            val key = "supplier_due_${supplier.name.trim().lowercase(Locale.ROOT).hashCode()}_${today}"
            if (prefs.getBoolean(key, false)) return@forEach
            val title = if (dueAt < startOfToday) "Overdue supplier payment" else "Supplier payment due today"
            val message = "${supplier.name}: Rs. ${money(pending)} pending"
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                Notification.Builder(applicationContext, SUPPLIER_DUE_CHANNEL)
            else {
                @Suppress("DEPRECATION")
                Notification.Builder(applicationContext)
            }
            builder.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title).setContentText(message)
                .setStyle(Notification.BigTextStyle().bigText(message))
                .setAutoCancel(true).setPriority(Notification.PRIORITY_HIGH)
            manager.notify(key.hashCode(), builder.build())
            prefs.edit().putBoolean(key, true).apply()
        }
        return Result.success()
    }
}

private fun scheduleSupplierDueReminders(context: Context) {
    val workManager = WorkManager.getInstance(context)
    val immediateRequest = OneTimeWorkRequestBuilder<SupplierDueReminderWorker>().build()
    workManager.enqueueUniqueWork(
        SUPPLIER_DUE_WORK + "_immediate", ExistingWorkPolicy.KEEP, immediateRequest
    )
    val request = PeriodicWorkRequestBuilder<SupplierDueReminderWorker>(15, TimeUnit.MINUTES).build()
    workManager.enqueueUniquePeriodicWork(
        SUPPLIER_DUE_WORK, ExistingPeriodicWorkPolicy.KEEP, request
    )
}

private fun saveExpenses(context: Context, expenses: List<Expense>) {
    val a = JSONArray()
    expenses.forEach { e -> a.put(JSONObject().apply { put("createdAt", e.createdAt); put("category", e.category); put("amount", e.amount); put("note", e.note) }) }
    context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE).edit().putString("expenses", a.toString()).apply()
    CloudBackup.push(context, "expenses")
}

private fun loadCustomers(context: Context): List<Customer> {
    val saved = context.getSharedPreferences(
        "smart_dukaan", Context.MODE_PRIVATE
    ).getString("customers", "[]") ?: "[]"
    return try {
        val array = JSONArray(saved)
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            Customer(
                item.optString("name"),
                item.optString("phone"),
                item.optDouble("balance")
            )
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun saveCustomers(context: Context, customers: List<Customer>) {
    val array = JSONArray()
    customers.forEach { customer ->
        array.put(JSONObject().apply {
            put("name", customer.name)
            put("phone", customer.phone)
            put("balance", customer.balance)
        })
    }
    context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE)
        .edit().putString("customers", array.toString()).apply()
    CloudBackup.push(context, "customers")
}

private fun loadCustomerTransactions(context: Context): List<CustomerTransaction> {
    val raw = context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE).getString("customer_transactions", "[]") ?: "[]"
    return try {
        val a = JSONArray(raw)
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            CustomerTransaction(o.optLong("id"), o.optLong("createdAt"), o.optString("customerName"), o.optString("customerPhone"), o.optString("type"), o.optDouble("amount"), o.optString("note"))
        }
    } catch (_: Exception) { emptyList() }
}

private fun saveCustomerTransactions(context: Context, transactions: List<CustomerTransaction>) {
    val a = JSONArray()
    transactions.forEach { t ->
        a.put(JSONObject().apply {
            put("id", t.id); put("createdAt", t.createdAt); put("customerName", t.customerName)
            put("customerPhone", t.customerPhone); put("type", t.type); put("amount", t.amount); put("note", t.note)
        })
    }
    context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE).edit().putString("customer_transactions", a.toString()).apply()
    CloudBackup.push(context, "customer_transactions")
}

private fun loadProducts(context: Context): List<Product> {
    val saved = context.getSharedPreferences(
        "smart_dukaan", Context.MODE_PRIVATE
    ).getString("products", "[]") ?: "[]"

    return try {
        val array = JSONArray(saved)
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val name = item.optString("name")
            val barcode = item.optString("barcode")
            val savedId = item.optString("id")
            val stableId = savedId.ifBlank {
                java.util.UUID.nameUUIDFromBytes(
                    "${barcode}|${name}|${index}".toByteArray()
                ).toString()
            }
            Product(
                name,
                item.optString("category"),
                item.optDouble("purchasePrice"),
                item.optDouble("sellingPrice"),
                item.optInt("stock"),
                item.optString("expiryDate"),
                barcode,
                stableId
            )
        }
    } catch (_: Exception) {
        emptyList()
    }
}


private const val STOCK_ALERT_CHANNEL = "smart_dukaan_stock_alerts"

private fun daysUntilExpiry(value: String): Long? {
    if (value.isBlank()) return null
    return try {
        val formatter = SimpleDateFormat("dd/MM/yyyy", Locale.US).apply {
            isLenient = false
        }
        val expiry = formatter.parse(value) ?: return null
        val today = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.time
        TimeUnit.MILLISECONDS.toDays(expiry.time - today.time)
    } catch (_: Exception) {
        null
    }
}

private fun notifyStockChanges(
    context: Context,
    previousProducts: List<Product>,
    updatedProducts: List<Product>
) {
    if (Build.VERSION.SDK_INT >= 33 &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    ) return

    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val channel = NotificationChannel(
            STOCK_ALERT_CHANNEL,
            "Stock alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alerts when products become low or run out of stock."
        }
        manager.createNotificationChannel(channel)
    }

    val previousByName = previousProducts.associateBy { it.name.trim().lowercase(Locale.ROOT) }
    updatedProducts.forEach { product ->
        val oldStock = previousByName[product.name.trim().lowercase(Locale.ROOT)]?.stock
        val title: String
        val message: String
        when {
            product.stock == 0 && oldStock != 0 -> {
                title = "Out of Stock"
                message = "${product.name} has run out of stock."
            }
            product.stock in 1..5 && (oldStock == null || oldStock > 5) -> {
                title = "Low Stock Alert"
                message = "${product.name}: only ${product.stock} left."
            }
            else -> return@forEach
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, STOCK_ALERT_CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        builder
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setPriority(Notification.PRIORITY_HIGH)
        manager.notify(product.name.hashCode(), builder.build())
    }
}

private fun launchBarcodeScanner(context: Context, onResult: (String) -> Unit, onError: (String) -> Unit) {
    try {
        val scanner = GmsBarcodeScanning.getClient(context)
        val request = ModuleInstallRequest.newBuilder()
            .addApi(scanner)
            .build()

        ModuleInstall.getClient(context).installModules(request)
            .addOnSuccessListener {
                scanner.startScan()
                    .addOnSuccessListener { barcode ->
                        barcode.rawValue?.takeIf { it.isNotBlank() }?.let(onResult)
                            ?: onError("No barcode was detected. Try again.")
                    }
                    .addOnCanceledListener {
                        onError("Barcode scanning was cancelled.")
                    }
                    .addOnFailureListener { error ->
                        onError("Scanner could not open: ${error.localizedMessage ?: "Check Google Play services."}")
                    }
            }
            .addOnFailureListener { error ->
                onError("Google scanner module could not install: ${error.localizedMessage ?: "Update Google Play services and try again."}")
            }
    } catch (error: Exception) {
        onError("Scanner error: ${error.localizedMessage ?: "Update Google Play services and try again."}")
    }
}

private fun saveProducts(context: Context, products: List<Product>) {
    val previousProducts = loadProducts(context)
    notifyStockChanges(context, previousProducts, products)
    val array = JSONArray()
    products.forEach { product ->
        array.put(JSONObject().apply {
            put("id", product.id)
            put("name", product.name)
            put("category", product.category)
            put("purchasePrice", product.purchasePrice)
            put("sellingPrice", product.sellingPrice)
            put("stock", product.stock)
            put("expiryDate", product.expiryDate)
            put("barcode", product.barcode)
        })
    }
    context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE)
        .edit().putString("products", array.toString()).apply()
    CloudBackup.push(context, "products")
}

private fun loadSales(context: Context): List<Sale> {
    val saved = context.getSharedPreferences(
        "smart_dukaan", Context.MODE_PRIVATE
    ).getString("sales", "[]") ?: "[]"
    return try {
        val array = JSONArray(saved)
        (0 until array.length()).map { index ->
            val obj = array.getJSONObject(index)
            val itemsJson = obj.getJSONArray("items")
            val items = (0 until itemsJson.length()).map { itemIndex ->
                val item = itemsJson.getJSONObject(itemIndex)
                SaleItem(
                    item.optString("productName"),
                    item.optInt("quantity"),
                    item.optDouble("unitPrice"),
                    if (item.has("purchasePrice")) item.optDouble("purchasePrice") else null
                )
            }
            Sale(obj.optLong("createdAt"), items, obj.optDouble("total"), obj.optString("customerName"), obj.optString("customerPhone"), obj.optString("paymentMethod", "Cash"))
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun saveSales(context: Context, sales: List<Sale>) {
    val array = JSONArray()
    sales.forEach { sale ->
        val items = JSONArray()
        sale.items.forEach { item ->
            items.put(JSONObject().apply {
                put("productName", item.productName)
                put("quantity", item.quantity)
                put("unitPrice", item.unitPrice)
                item.purchasePrice?.let { put("purchasePrice", it) }
            })
        }
        array.put(JSONObject().apply {
            put("createdAt", sale.createdAt)
            put("items", items)
            put("total", sale.total)
            put("customerName", sale.customerName)
            put("customerPhone", sale.customerPhone)
            put("paymentMethod", sale.paymentMethod)
        })
    }
    context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE)
        .edit().putString("sales", array.toString()).apply()
    CloudBackup.push(context, "sales")
}


private fun shareSaleInvoice(context: Context, sale: Sale) {
    val prefs = context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE)
    val shopName = prefs.getString("invoice_shop_name", "Nandi") ?: "Nandi"
    val shopPhone = prefs.getString("invoice_shop_phone", "8197536107") ?: "8197536107"
    val shopAddress = prefs.getString("invoice_shop_address", "Devara-Gennur, Karnataka - 586125") ?: "Devara-Gennur, Karnataka - 586125"
    if (prefs.getBoolean("invoice_gst_enabled", false)) {
        android.widget.Toast.makeText(context, "Finish GSTIN and tax setup before sharing a GST invoice.", android.widget.Toast.LENGTH_LONG).show()
        return
    }
    val document = PdfDocument()
    try {
        val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val canvas: Canvas = page.canvas
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK; textSize = 12f }
        val bold = Paint(paint).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        var y = 54f
        fun line(value: String, style: Paint = paint, gap: Float = 22f) {
            canvas.drawText(value.take(88), 42f, y, style)
            y += gap
        }
        line(shopName, Paint(bold).apply { textSize = 24f }, 30f)
        line(shopAddress)
        line("Phone: $shopPhone")
        y += 10f
        line("NON-GST INVOICE", bold)
        line("Date: " + SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(java.util.Date(sale.createdAt)))
        line("Invoice ID: SD-" + sale.createdAt)
        if (sale.customerName.isNotBlank()) line("Customer: ${sale.customerName}")
        if (sale.customerPhone.isNotBlank()) line("Customer phone: ${sale.customerPhone}")
        y += 12f
        line("Product                         Qty       Rate         Amount", bold)
        canvas.drawLine(42f, y - 8f, 553f, y - 8f, paint)
        sale.items.forEach { item ->
            val name = item.productName.take(27).padEnd(29)
            line("$name ${item.quantity.toString().padStart(3)} ${money(item.unitPrice).padStart(9)} ${money(item.unitPrice * item.quantity).padStart(10)}")
        }
        y += 8f
        canvas.drawLine(42f, y - 8f, 553f, y - 8f, paint)
        line("TOTAL: Rs. ${money(sale.total)}", Paint(bold).apply { textSize = 18f }, 34f)
        y += 18f
        line("Thank you for shopping with us!", bold)
        line("Generated by Smart Dukaan")
        document.finishPage(page)
        val folder = File(context.cacheDir, "invoices").apply { mkdirs() }
        val file = File(folder, "SmartDukaan_Invoice_${sale.createdAt}.pdf")
        file.outputStream().use { document.writeTo(it) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Invoice from $shopName")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share invoice"))
    } catch (error: Exception) {
        android.widget.Toast.makeText(context, "Could not create invoice: ${error.localizedMessage ?: "Please try again."}", android.widget.Toast.LENGTH_LONG).show()
    } finally {
        document.close()
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scheduleSupplierDueReminders(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Blue,
                    onPrimary = Color.White,
                    secondary = Teal,
                    onSecondary = Color.White,
                    background = Bg,
                    onBackground = Navy,
                    surface = Color.White,
                    onSurface = Navy,
                    surfaceVariant = SoftBlue,
                    onSurfaceVariant = Navy,
                    error = Color(0xFFCF4545)
                ),
                shapes = Shapes(
                    small = RoundedCornerShape(12.dp),
                    medium = RoundedCornerShape(18.dp),
                    large = RoundedCornerShape(24.dp)
                )
            ) {
                SmartDukaanApp()
            }
        }
    }
}

@Composable
private fun DashboardApp(uid: String, onSignOut: () -> Unit, onLinkGoogle: () -> Unit) {
    val context = LocalContext.current
    val products = remember {
        mutableStateListOf<Product>().apply {
            addAll(loadProducts(context))
        }
    }
    val sales = remember {
        mutableStateListOf<Sale>().apply {
            addAll(loadSales(context))
        }
    }
    val customers = remember { mutableStateListOf<Customer>().apply { addAll(loadCustomers(context)) } }
    val customerTransactions = remember { mutableStateListOf<CustomerTransaction>().apply { addAll(loadCustomerTransactions(context)) } }
    val expenses = remember { mutableStateListOf<Expense>().apply { addAll(loadExpenses(context)) } }
    val suppliers = remember { mutableStateListOf<Supplier>().apply { addAll(loadSuppliers(context)) } }

    var backupState by remember(uid) { mutableStateOf("syncing") }
    var backupError by remember(uid) { mutableStateOf<String?>(null) }
    var syncAttempt by remember(uid) { mutableIntStateOf(0) }

    LaunchedEffect(uid, syncAttempt) {
        backupState = "syncing"
        backupError = null
        CloudBackup.sync(context, uid) { error ->
            if (error == null) {
                products.clear()
                products.addAll(loadProducts(context))
                customers.clear()
                customers.addAll(loadCustomers(context))
                customerTransactions.clear()
                customerTransactions.addAll(loadCustomerTransactions(context))
                sales.clear()
                sales.addAll(loadSales(context))
                expenses.clear()
                expenses.addAll(loadExpenses(context))
                suppliers.clear()
                suppliers.addAll(loadSuppliers(context))
                backupState = "ready"
            } else {
                backupError = error
                backupState = "error"
            }
        }
    }

    if (backupState != "ready") {
        Column(
            modifier = Modifier.fillMaxSize().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (backupState == "syncing") {
                CircularProgressIndicator(color = Blue)
                Spacer(Modifier.height(16.dp))
                Text("Securing your shop data…", color = Navy, fontWeight = FontWeight.Bold)
                Text("Please keep the app open.", color = Color.Gray)
            } else {
                Text("Cloud backup could not sync", color = Navy, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(backupError ?: "Check your internet connection and try again.",
                    color = Color.Gray)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { syncAttempt++ }) { Text("Try Again") }
            }
        }
        return
    }

    var selected by remember { mutableIntStateOf(0) }
    var showAddProduct by remember { mutableStateOf(false) }
    var editingIndex by remember { mutableIntStateOf(-1) }
    var deletingIndex by remember { mutableIntStateOf(-1) }
    var barcodeError by remember { mutableStateOf<String?>(null) }
    val scanBarcode: ((String) -> Unit, (String) -> Unit) -> Unit = { onResult, onError ->
        launchBarcodeScanner(context, onResult, onError)
    }

    Scaffold(
        containerColor = Bg,
        bottomBar = {
            NavigationBar(
                containerColor = Color.White,
                tonalElevation = 8.dp
            ) {
                val tabs = listOf(
                    "Home" to Icons.Default.Home,
                    "Products" to Icons.Default.Inventory2,
                    "Billing" to Icons.Default.ReceiptLong,
                    "Customers" to Icons.Default.People,
                    "More" to Icons.Default.Menu
                )
                tabs.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selected == index,
                        onClick = { selected = index },
                        icon = {
                            Icon(tab.second, contentDescription = tab.first)
                        },
                        label = { Text(tab.first, fontWeight = if (selected == index) FontWeight.SemiBold else FontWeight.Normal) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Blue,
                            selectedTextColor = Navy,
                            indicatorColor = SoftBlue,
                            unselectedIconColor = Color(0xFF8491A3),
                            unselectedTextColor = Color(0xFF8491A3)
                        )
                    )
                }
            }
        },
        floatingActionButton = {
            if (selected == 1) {
                FloatingActionButton(
                    onClick = { showAddProduct = true },
                    containerColor = Blue,
                    contentColor = Color.White
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add product")
                }
            }
        }
    ) { padding ->
        key(selected) {
            when (selected) {
            0 -> HomeScreen(
                products = products,
                sales = sales,
                modifier = Modifier.padding(padding),
                onAddProduct = { showAddProduct = true },
                onViewProducts = { selected = 1 }
            )

            1 -> ProductsScreen(
                products = products,
                modifier = Modifier.padding(padding),
                onAddProduct = { showAddProduct = true },
                onEdit = { editingIndex = it },
                onDelete = { deletingIndex = it }
            )

            2 -> BillingScreen(
                products = products,
                sales = sales,
                customers = customers,
                modifier = Modifier.padding(padding),
                onScanBarcode = scanBarcode,
                onSaveSale = { sale ->
                    sale.items.forEach { item ->
                        val productIndex = products.indexOfFirst { it.name == item.productName }
                        if (productIndex >= 0) {
                            val current = products[productIndex]
                            products[productIndex] = current.copy(
                                stock = (current.stock - item.quantity).coerceAtLeast(0)
                            )
                        }
                    }
                    saveProducts(context, products)
                    sales.add(0, sale)
                    saveSales(context, sales)
                }
            )

            3 -> MoreScreen(
                modifier = Modifier.padding(padding),
                auth = FirebaseAuth.getInstance(),
                onSignOut = onSignOut,
                onCustomers = { selected = 4 },
                onExpenses = { selected = 5 },
                onSuppliers = { selected = 6 },
                onOrders = { selected = 7 },
                onLinkGoogle = onLinkGoogle
            )

            4 -> CustomersUdharScreen(
                customers = customers,
                sales = sales,
                transactions = customerTransactions,
                modifier = Modifier.padding(padding),
                onBack = { selected = 3 },
                onSaveCustomers = {
                    saveCustomers(context, customers)
                },
                onAddTransaction = { transaction ->
                    customerTransactions.add(0, transaction)
                    saveCustomerTransactions(context, customerTransactions)
                },
                onAddCustomer = { customer ->
                    customers.add(customer)
                    saveCustomers(context, customers)
                },
                onUpdateBalance = { index, newBalance ->
                    if (index in customers.indices) {
                        customers[index] = customers[index].copy(balance = newBalance.coerceAtLeast(0.0))
                        saveCustomers(context, customers)
                    }
                },
                onUpdateCustomer = { old, updated ->
                    val index = customers.indexOf(old)
                    if (index >= 0) customers[index] = updated
                    customerTransactions.indices.forEach { ti ->
                        val t = customerTransactions[ti]
                        val matches = if (old.phone.isNotBlank()) t.customerPhone == old.phone else t.customerName.equals(old.name, ignoreCase = true)
                        if (matches) customerTransactions[ti] = t.copy(customerName = updated.name, customerPhone = updated.phone)
                    }
                    saveCustomers(context, customers); saveCustomerTransactions(context, customerTransactions)
                },
                onDeleteCustomer = { customer ->
                    customers.remove(customer)
                    customerTransactions.removeAll { t -> if (customer.phone.isNotBlank()) t.customerPhone == customer.phone else t.customerName.equals(customer.name, ignoreCase = true) }
                    saveCustomers(context, customers); saveCustomerTransactions(context, customerTransactions)
                },
                onUpdateTransaction = { old, updated ->
                    val ci = customers.indexOfFirst { customer -> if (old.customerPhone.isNotBlank()) customer.phone == old.customerPhone else customer.name.equals(old.customerName, ignoreCase = true) }
                    if (ci >= 0) {
                        val oldEffect = if (old.type == "Udhar") old.amount else -old.amount
                        val newEffect = if (updated.type == "Udhar") updated.amount else -updated.amount
                        customers[ci] = customers[ci].copy(balance = (customers[ci].balance + newEffect - oldEffect).coerceAtLeast(0.0))
                        saveCustomers(context, customers)
                    }
                    val ti = customerTransactions.indexOfFirst { it.id == old.id }
                    if (ti >= 0) customerTransactions[ti] = updated
                    saveCustomerTransactions(context, customerTransactions)
                },
                onDeleteTransaction = { transaction ->
                    val ci = customers.indexOfFirst { customer -> if (transaction.customerPhone.isNotBlank()) customer.phone == transaction.customerPhone else customer.name.equals(transaction.customerName, ignoreCase = true) }
                    if (ci >= 0) {
                        val effect = if (transaction.type == "Udhar") transaction.amount else -transaction.amount
                        customers[ci] = customers[ci].copy(balance = (customers[ci].balance - effect).coerceAtLeast(0.0))
                        saveCustomers(context, customers)
                    }
                    customerTransactions.removeAll { it.id == transaction.id }
                    saveCustomerTransactions(context, customerTransactions)
                }
            )
            5 -> ExpenseManagerScreen(expenses, sales, Modifier.padding(padding), { selected = 3 }, { e -> expenses.add(0, e); saveExpenses(context, expenses) }, { e -> expenses.remove(e); saveExpenses(context, expenses) })
            6 -> SupplierManagementScreen(
                suppliers = suppliers,
                modifier = Modifier.padding(padding),
                onBack = { selected = 3 },
                onAddSupplier = { supplier -> suppliers.add(0, supplier); saveSuppliers(context, suppliers) },
                onUpdateSupplier = { oldName, updated -> val index = suppliers.indexOfFirst { it.name == oldName }; if (index >= 0) { suppliers[index] = updated; saveSuppliers(context, suppliers) } },
                onDeleteSupplier = { supplier -> suppliers.removeAll { it.name == supplier.name }; saveSuppliers(context, suppliers) },
                onAddPurchase = { supplierName, purchase ->
                    val index = suppliers.indexOfFirst { it.name == supplierName }
                    if (index >= 0) { suppliers[index] = suppliers[index].copy(purchases = listOf(purchase) + suppliers[index].purchases); saveSuppliers(context, suppliers) }
                },
                onUpdatePurchase = { supplierName, oldPurchase, updated ->
                    val index = suppliers.indexOfFirst { it.name == supplierName }
                    if (index >= 0) {
                        val current = suppliers[index]
                        suppliers[index] = current.copy(purchases = current.purchases.map { if (it.createdAt == oldPurchase.createdAt) updated else it })
                        saveSuppliers(context, suppliers)
                    }
                },
                onDeletePurchase = { supplierName, purchase ->
                    val index = suppliers.indexOfFirst { it.name == supplierName }
                    if (index >= 0) {
                        val current = suppliers[index]
                        suppliers[index] = current.copy(purchases = current.purchases.filterNot { it.createdAt == purchase.createdAt })
                        saveSuppliers(context, suppliers)
                    }
                },
                onUpdatePayment = { supplierName, oldPayment, updated ->
                    val index = suppliers.indexOfFirst { it.name == supplierName }
                    if (index >= 0) {
                        val current = suppliers[index]
                        suppliers[index] = current.copy(payments = current.payments.map { if (it.createdAt == oldPayment.createdAt) updated else it })
                        saveSuppliers(context, suppliers)
                    }
                },
                onDeletePayment = { supplierName, payment ->
                    val index = suppliers.indexOfFirst { it.name == supplierName }
                    if (index >= 0) {
                        val current = suppliers[index]
                        suppliers[index] = current.copy(payments = current.payments.filterNot { it.createdAt == payment.createdAt })
                        saveSuppliers(context, suppliers)
                    }
                },
                onAddPayment = { supplierName, payment ->
                    val index = suppliers.indexOfFirst { it.name == supplierName }
                    if (index >= 0) { suppliers[index] = suppliers[index].copy(payments = listOf(payment) + suppliers[index].payments); saveSuppliers(context, suppliers) }
                }
            )
            7 -> OnlineOrdersScreen(
                modifier = Modifier.padding(padding),
                onBack = { selected = 3 },
                onStockChanged = { stockUpdates ->
                    products.indices.forEach { index ->
                        val product = products[index]
                        stockUpdates[product.id]?.let { newStock ->
                            products[index] = product.copy(stock = newStock)
                        }
                    }
                    saveProducts(context, products)
                }
            )
            }
        }
    }

    if (showAddProduct) {
        ProductDialog(
            onScanBarcode = scanBarcode,
            onDismiss = { showAddProduct = false },
            onSave = { product ->
                products.add(product)
                saveProducts(context, products)
                showAddProduct = false
            }
        )
    }

    if (editingIndex in products.indices) {
        ProductDialog(
            initialProduct = products[editingIndex],
            onScanBarcode = scanBarcode,
            onDismiss = { editingIndex = -1 },
            onSave = { updated ->
                products[editingIndex] = updated
                saveProducts(context, products)
                editingIndex = -1
            }
        )
    }

    if (deletingIndex in products.indices) {
        AlertDialog(
            onDismissRequest = { deletingIndex = -1 },
            title = { Text("Delete Product?") },
            text = {
                Text("Are you sure you want to delete ${products[deletingIndex].name}?")
            },
            confirmButton = {
                Button(
                    onClick = {
                        products.removeAt(deletingIndex)
                        saveProducts(context, products)
                        deletingIndex = -1
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFD32F2F)
                    )
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingIndex = -1 }) {
                    Text("Cancel")
                }
            }
        )
    }
}


@Composable
fun SmartDukaanApp() {
    val activity = LocalContext.current as Activity
    val auth = remember { FirebaseAuth.getInstance() }
    var currentUser by remember { mutableStateOf(auth.currentUser) }
    var phoneNumber by remember { mutableStateOf("") }
    var otp by remember { mutableStateOf("") }
    var verificationId by remember { mutableStateOf<String?>(null) }
    var sendingCode by remember { mutableStateOf(false) }
    var verifyingCode by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showEmailLogin by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var emailBusy by remember { mutableStateOf(false) }

    val googleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            try {
                val account = GoogleSignIn.getSignedInAccountFromIntent(result.data)
                    .getResult(ApiException::class.java)
                val token = account.idToken
                if (token.isNullOrBlank()) {
                    errorMessage = "Google did not return an ID token. Check Firebase OAuth setup."
                } else {
                    val credential = GoogleAuthProvider.getCredential(token, null)
                    val existingUser = auth.currentUser
                    val authTask = if (existingUser != null) {
                        existingUser.linkWithCredential(credential)
                    } else {
                        auth.signInWithCredential(credential)
                    }
                    authTask.addOnCompleteListener(activity) { task ->
                        if (!task.isSuccessful) {
                            errorMessage = task.exception?.localizedMessage
                                ?: "Google sign-in or account linking failed."
                        } else {
                            errorMessage = null
                        }
                    }
                }
            } catch (exception: ApiException) {
                errorMessage = exception.localizedMessage ?: "Google sign-in was not completed."
            }
        } else {
            errorMessage = "Google sign-in cancelled."
        }
    }

    val launchGoogleSignIn = {
        val options = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(activity.getString(R.string.default_web_client_id))
            .requestEmail()
            .build()
        googleLauncher.launch(GoogleSignIn.getClient(activity, options).signInIntent)
    }

    DisposableEffect(auth) {
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            currentUser = firebaseAuth.currentUser
        }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }

    if (currentUser != null) {
        DashboardApp(
            uid = currentUser!!.uid,
            onSignOut = {
                CloudBackup.clearSession()
                auth.signOut()
            },
            onLinkGoogle = launchGoogleSignIn
        )
    } else if (showEmailLogin) {
        EmailLoginScreen(
            email = email,
            onEmailChange = { email = it.trim(); errorMessage = null },
            password = password,
            onPasswordChange = { password = it; errorMessage = null },
            busy = emailBusy,
            errorMessage = errorMessage,
            onLogin = {
                if (email.isBlank() || password.isBlank()) {
                    errorMessage = "Enter your email and password."
                } else {
                    emailBusy = true
                    errorMessage = null
                    auth.signInWithEmailAndPassword(email.trim(), password)
                        .addOnCompleteListener(activity) { task ->
                            emailBusy = false
                            if (!task.isSuccessful) {
                                errorMessage = task.exception?.localizedMessage
                                    ?: "Email login failed. Check your details."
                            }
                        }
                }
            },
            onPhoneLogin = { showEmailLogin = false; errorMessage = null },
            onGoogleLogin = launchGoogleSignIn
        )
    } else {
        PhoneLoginScreen(
            phoneNumber = phoneNumber,
            onPhoneNumberChange = {
                phoneNumber = it.filter(Char::isDigit).take(10)
                errorMessage = null
            },
            otp = otp,
            onOtpChange = {
                otp = it.filter(Char::isDigit).take(6)
                errorMessage = null
            },
            otpSent = verificationId != null,
            sendingCode = sendingCode,
            verifyingCode = verifyingCode,
            errorMessage = errorMessage,
            onSendCode = {
                if (phoneNumber.length != 10) {
                    errorMessage = "Enter a valid 10-digit mobile number."
                } else {
                    sendingCode = true
                    errorMessage = null
                    val callbacks = object : PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
                        override fun onVerificationCompleted(credential: PhoneAuthCredential) {
                            verifyingCode = true
                            auth.signInWithCredential(credential)
                                .addOnCompleteListener(activity) { task ->
                                    verifyingCode = false
                                    if (!task.isSuccessful) {
                                        errorMessage = task.exception?.localizedMessage
                                            ?: "Phone verification failed. Try again."
                                    }
                                }
                        }

                        override fun onVerificationFailed(exception: FirebaseException) {
                            sendingCode = false
                            errorMessage = exception.localizedMessage
                                ?: "Could not send OTP. Check Firebase phone sign-in settings."
                        }

                        override fun onCodeSent(
                            id: String,
                            token: PhoneAuthProvider.ForceResendingToken
                        ) {
                            verificationId = id
                            sendingCode = false
                            otp = ""
                            errorMessage = "OTP sent to +91 $phoneNumber"
                        }
                    }
                    val options = PhoneAuthOptions.newBuilder(auth)
                        .setPhoneNumber("+91$phoneNumber")
                        .setTimeout(60L, TimeUnit.SECONDS)
                        .setActivity(activity)
                        .setCallbacks(callbacks)
                        .build()
                    PhoneAuthProvider.verifyPhoneNumber(options)
                }
            },
            onVerifyCode = {
                val id = verificationId
                if (otp.length != 6) {
                    errorMessage = "Enter the 6-digit OTP."
                } else if (id != null) {
                    verifyingCode = true
                    errorMessage = null
                    val credential = PhoneAuthProvider.getCredential(id, otp)
                    auth.signInWithCredential(credential)
                        .addOnCompleteListener(activity) { task ->
                            verifyingCode = false
                            if (!task.isSuccessful) {
                                errorMessage = task.exception?.localizedMessage
                                    ?: "Incorrect or expired OTP. Try again."
                            }
                        }
                }
            },
            onChangeNumber = {
                verificationId = null
                otp = ""
                errorMessage = null
            },
            onEmailLogin = { showEmailLogin = true; errorMessage = null },
            onGoogleLogin = launchGoogleSignIn
        )
    }
}

@Composable
private fun PhoneLoginScreen(
    phoneNumber: String,
    onPhoneNumberChange: (String) -> Unit,
    otp: String,
    onOtpChange: (String) -> Unit,
    otpSent: Boolean,
    sendingCode: Boolean,
    verifyingCode: Boolean,
    errorMessage: String?,
    onSendCode: () -> Unit,
    onVerifyCode: () -> Unit,
    onChangeNumber: () -> Unit,
    onEmailLogin: () -> Unit,
    onGoogleLogin: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.Default.Storefront,
            contentDescription = null,
            tint = Blue,
            modifier = Modifier.size(58.dp)
        )
        Spacer(Modifier.height(14.dp))
        Text(
            "SMART DUKAAN",
            color = Navy,
            fontSize = 27.sp,
            fontWeight = FontWeight.ExtraBold
        )
        Text(
            "Your business, simplified",
            color = Color.Gray,
            fontSize = 14.sp
        )
        Spacer(Modifier.height(34.dp))
        Text(
            if (otpSent) "Verify your mobile number" else "Login or create account",
            color = Navy,
            fontSize = 21.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (otpSent) "Enter the 6-digit code sent to +91 $phoneNumber"
            else "Enter your mobile number to continue",
            color = Color.Gray,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(20.dp))

        if (!otpSent) {
            OutlinedTextField(
                value = phoneNumber,
                onValueChange = onPhoneNumberChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Mobile number") },
                leadingIcon = { Text("+91", color = Navy, fontWeight = FontWeight.Bold) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onSendCode,
                enabled = !sendingCode,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                if (sendingCode) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("Send OTP", fontSize = 16.sp)
                }
            }
        } else {
            OutlinedTextField(
                value = otp,
                onValueChange = onOtpChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("6-digit OTP") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onVerifyCode,
                enabled = !verifyingCode,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                if (verifyingCode) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("Verify & Continue", fontSize = 16.sp)
                }
            }
            TextButton(onClick = onChangeNumber) {
                Text("Change mobile number")
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(
                errorMessage,
                color = if (errorMessage.startsWith("OTP sent"))
                    Color(0xFF218838) else MaterialTheme.colorScheme.error,
                fontSize = 13.sp
            )
        }
        if (!otpSent) {
            TextButton(onClick = onEmailLogin) {
                Text("Login with email instead")
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(
            "By continuing, you agree to use Smart Dukaan responsibly.",
            color = Color.Gray,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun EmailLoginScreen(
    email: String,
    onEmailChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    busy: Boolean,
    errorMessage: String?,
    onLogin: () -> Unit,
    onPhoneLogin: () -> Unit,
    onGoogleLogin: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Default.Storefront, null, tint = Blue, modifier = Modifier.size(54.dp))
        Spacer(Modifier.height(14.dp))
        Text("SMART DUKAAN", color = Navy, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(28.dp))
        Text("Login with email", color = Navy, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(email, onEmailChange, modifier = Modifier.fillMaxWidth(),
            label = { Text("Email address") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(password, onPasswordChange, modifier = Modifier.fillMaxWidth(),
            label = { Text("Password") }, singleLine = true,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
        Spacer(Modifier.height(16.dp))
        Button(onClick = onLogin, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp)) {
            if (busy) CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White)
            else Text("Login")
        }
        if (!errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(errorMessage, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        }
        OutlinedButton(onClick = onGoogleLogin, modifier = Modifier.fillMaxWidth()) {
            Text("Continue with Google")
        }
        TextButton(onClick = onPhoneLogin) { Text("Back to phone login") }
    }
}

@Composable
private fun MoreScreen(
    modifier: Modifier = Modifier,
    auth: FirebaseAuth,
    onSignOut: () -> Unit,
    onCustomers: () -> Unit,
    onExpenses: () -> Unit,
    onSuppliers: () -> Unit,
    onOrders: () -> Unit,
    onLinkGoogle: () -> Unit
) {
    val context = LocalContext.current
    val invoicePrefs = remember { context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE) }
    var showInvoiceSettings by remember { mutableStateOf(false) }
    var shopName by remember { mutableStateOf(invoicePrefs.getString("invoice_shop_name", "Nandi") ?: "Nandi") }
    var shopPhone by remember { mutableStateOf(invoicePrefs.getString("invoice_shop_phone", "8197536107") ?: "8197536107") }
    var shopAddress by remember { mutableStateOf(invoicePrefs.getString("invoice_shop_address", "Devara-Gennur, Karnataka - 586125") ?: "Devara-Gennur, Karnataka - 586125") }
    var gstEnabled by remember { mutableStateOf(invoicePrefs.getBoolean("invoice_gst_enabled", false)) }
    var showEmailLink by remember { mutableStateOf(false) }
    var linkEmail by remember { mutableStateOf("") }
    var linkPassword by remember { mutableStateOf("") }
    var linkBusy by remember { mutableStateOf(false) }
    var linkMessage by remember { mutableStateOf<String?>(null) }
    Column(
        modifier = modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("More", color = Navy, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                Text("Shop Management", color = Navy, fontWeight = FontWeight.Bold)
                Text(
                    "Manage customers and track outstanding Udhar.",
                    color = Color.Gray,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onCustomers,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.People, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Customers & Udhar")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onExpenses, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Payments, null); Spacer(Modifier.width(8.dp)); Text("Expense Manager")
                }
                OutlinedButton(onClick = onSuppliers, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.LocalShipping, null); Spacer(Modifier.width(8.dp)); Text("Supplier Management")
                }
                OutlinedButton(onClick = onOrders, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.ShoppingBag, null); Spacer(Modifier.width(8.dp)); Text("Online Pickup Orders")
                }
                OutlinedButton(
                    onClick = { showInvoiceSettings = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.ReceiptLong, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Invoice Settings")
                }
                Spacer(Modifier.height(16.dp))
                Text("Account security", color = Navy, fontWeight = FontWeight.Bold)
                Text("Link an email and password to this same account. Your shop backup UID will stay the same.",
                    color = Color.Gray, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { showEmailLink = true; linkMessage = null },
                    modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Email, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Set up email login")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onLinkGoogle, modifier = Modifier.fillMaxWidth()) {
                    Text("Link Google account")
                }
                Spacer(Modifier.height(8.dp))
                Text("Smart Dukaan", color = Navy, fontWeight = FontWeight.Bold)
                Text("Manage your shop from one place.", color = Color.Gray,
                    fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onSignOut,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Logout, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Logout")
                }
            }
        }
    }
    if (showInvoiceSettings) {
        AlertDialog(
            onDismissRequest = { showInvoiceSettings = false },
            title = { Text("Invoice Settings", color = Navy, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("These details will appear on your shop bills.", color = Color.Gray, fontSize = 12.sp)
                    OutlinedTextField(
                        value = shopName, onValueChange = { shopName = it },
                        label = { Text("Shop name") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = shopPhone, onValueChange = { shopPhone = it.filter { ch -> ch.isDigit() }.take(10) },
                        label = { Text("Phone number") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = shopAddress, onValueChange = { shopAddress = it },
                        label = { Text("Shop address") }, minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = gstEnabled, onCheckedChange = { gstEnabled = it })
                        Column {
                            Text("GST billing", color = Navy, fontWeight = FontWeight.SemiBold)
                            Text("Off = Non-GST bills (your current setting)", color = Color.Gray, fontSize = 11.sp)
                        }
                    }
                    if (gstEnabled) {
                        Text("GSTIN and tax rates can be configured in the next GST setup step.", color = Color.Gray, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    invoicePrefs.edit()
                        .putString("invoice_shop_name", shopName.trim())
                        .putString("invoice_shop_phone", shopPhone)
                        .putString("invoice_shop_address", shopAddress.trim())
                        .putBoolean("invoice_gst_enabled", gstEnabled)
                        .apply()
                    showInvoiceSettings = false
                }) { Text("Save Settings") }
            },
            dismissButton = {
                TextButton(onClick = { showInvoiceSettings = false }) { Text("Cancel") }
            }
        )
    }
    if (showEmailLink) {
        AlertDialog(
            onDismissRequest = { if (!linkBusy) showEmailLink = false },
            title = { Text("Link email to this account") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This links email login to your currently signed-in account. Do not sign out before linking.",
                        color = Color.Gray, fontSize = 12.sp)
                    OutlinedTextField(linkEmail, { linkEmail = it.trim(); linkMessage = null },
                        label = { Text("Email address") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                    OutlinedTextField(linkPassword, { linkPassword = it; linkMessage = null },
                        label = { Text("Create password (6+ characters)") }, singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                    linkMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                }
            },
            confirmButton = {
                Button(enabled = !linkBusy, onClick = {
                    if (!android.util.Patterns.EMAIL_ADDRESS.matcher(linkEmail).matches()) {
                        linkMessage = "Enter a valid email address."
                    } else if (linkPassword.length < 6) {
                        linkMessage = "Password must be at least 6 characters."
                    } else {
                        val user = auth.currentUser
                        if (user == null) {
                            linkMessage = "Please sign in again before linking email."
                        } else {
                            linkBusy = true
                            val credential = EmailAuthProvider.getCredential(linkEmail.trim(), linkPassword)
                            user.linkWithCredential(credential).addOnCompleteListener { task ->
                                linkBusy = false
                                if (task.isSuccessful) {
                                    showEmailLink = false
                                    linkEmail = ""
                                    linkPassword = ""
                                } else {
                                    linkMessage = task.exception?.localizedMessage
                                        ?: "Could not link email. Check whether this email is already used."
                                }
                            }
                        }
                    }
                }) { Text(if (linkBusy) "Linking…" else "Link email") }
            },
            dismissButton = { TextButton(onClick = { showEmailLink = false }) { Text("Cancel") } }
        )
    }
}

private fun openWhatsAppUdharReminder(context: Context, customer: Customer) {
    val digits = customer.phone.filter(Char::isDigit)
    val internationalNumber = when {
        digits.length == 10 -> "91$digits"
        digits.length == 12 && digits.startsWith("91") -> digits
        digits.length == 11 && digits.startsWith("0") -> "91" + digits.drop(1)
        else -> ""
    }
    if (internationalNumber.isBlank()) {
        android.widget.Toast.makeText(context, "Enter a valid 10-digit mobile number for this customer.", android.widget.Toast.LENGTH_LONG).show()
        return
    }
    val shopName = context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE)
        .getString("invoice_shop_name", "Nandi") ?: "Nandi"
    val amount = String.format(Locale.ROOT, "%.2f", customer.balance)
    val message = "Hello ${customer.name}, this is a friendly reminder from $shopName. Your pending Udhar balance is ₹$amount. Please pay when convenient. Thank you!"
    val uri = Uri.parse("https://wa.me/$internationalNumber?text=" + Uri.encode(message))
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (_: Exception) {
        android.widget.Toast.makeText(context, "Could not open WhatsApp. Please install or update WhatsApp.", android.widget.Toast.LENGTH_LONG).show()
    }
}


private fun shareSupplierStatement(context: Context, supplier: Supplier) {
    val prefs = context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE)
    val shopName = prefs.getString("invoice_shop_name", "Nandi") ?: "Nandi"
    val shopPhone = prefs.getString("invoice_shop_phone", "8197536107") ?: "8197536107"
    val shopAddress = prefs.getString("invoice_shop_address", "Devara-Gennur, Karnataka - 586125") ?: "Devara-Gennur, Karnataka - 586125"
    val purchased = supplier.purchases.sumOf { it.amount }
    val paid = supplier.purchases.sumOf { it.paid } + supplier.payments.sumOf { it.amount }
    val pending = (purchased - paid).coerceAtLeast(0.0)
    val transactions = (supplier.purchases.map { listOf(it.createdAt.toString(), "Purchase", money(it.amount), it.note) } + supplier.payments.map { listOf(it.createdAt.toString(), "Payment", money(it.amount), it.note) }).sortedBy { it[0].toLong() }
    val document = PdfDocument()
    var pageNumber = 0
    var page: PdfDocument.Page? = null
    var canvas: Canvas? = null
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK; textSize = 11f }
    val bold = Paint(paint).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    var y = 0f
    fun newPage() {
        page?.let { document.finishPage(it) }
        pageNumber++
        page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNumber).create())
        canvas = page!!.canvas
        y = 48f
    }
    fun line(value: String, style: Paint = paint, gap: Float = 20f) {
        if (y > 790f) newPage()
        canvas?.drawText(value.take(92), 42f, y, style)
        y += gap
    }
    try {
        newPage()
        line(shopName, Paint(bold).apply { textSize = 23f }, 28f)
        line(shopAddress)
        line("Phone: $shopPhone")
        y += 12f
        line("SUPPLIER STATEMENT", Paint(bold).apply { textSize = 16f }, 26f)
        line("Supplier: ${supplier.name}", bold)
        if (supplier.phone.isNotBlank()) line("Supplier phone: ${supplier.phone}")
        line("Generated: " + SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date()))
        y += 8f
        line("Total purchases: Rs. ${money(purchased)}", bold)
        line("Total paid: Rs. ${money(paid)}", bold)
        line("Pending balance: Rs. ${money(pending)}", bold, 28f)
        canvas?.drawLine(42f, y - 8f, 553f, y - 8f, paint)
        line("DATE             TYPE          AMOUNT          NOTE", bold, 24f)
        transactions.forEach { tx ->
            val date = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(tx[0].toLong()))
            val note = if (tx[3].isBlank()) "-" else tx[3]
            line("$date     ${tx[1].padEnd(9)}   Rs. ${tx[2]}   $note")
        }
        if (transactions.isEmpty()) line("No supplier transactions recorded.")
        y += 12f
        line("Generated by Smart Dukaan", bold)
        page?.let { document.finishPage(it) }
        val folder = File(context.cacheDir, "supplier_statements").apply { mkdirs() }
        val safeName = supplier.name.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(folder, "Supplier_Statement_${safeName}_${System.currentTimeMillis()}.pdf")
        file.outputStream().use { document.writeTo(it) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Supplier statement - ${supplier.name}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share supplier statement"))
    } catch (error: Exception) {
        android.widget.Toast.makeText(context, "Could not create statement: ${error.localizedMessage ?: "Please try again."}", android.widget.Toast.LENGTH_LONG).show()
    } finally { document.close() }
}


private fun shareSupplierHistoryPdf(context: Context, suppliers: List<Supplier>, supplierFilter: String, dateRangeLabel: String, rangeStart: Long?, rangeEnd: Long?, datesValid: Boolean) {
    if (!datesValid) {
        android.widget.Toast.makeText(context, "Please correct the custom date range first.", android.widget.Toast.LENGTH_LONG).show()
        return
    }
    val prefs = context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE)
    val shopName = prefs.getString("invoice_shop_name", "Nandi") ?: "Nandi"
    val shopPhone = prefs.getString("invoice_shop_phone", "8197536107") ?: "8197536107"
    val shopAddress = prefs.getString("invoice_shop_address", "Devara-Gennur, Karnataka - 586125") ?: "Devara-Gennur, Karnataka - 586125"
    data class HistoryRow(val at: Long, val supplier: String, val type: String, val amount: Double, val paid: Double, val note: String)
    val rows = suppliers.flatMap { supplier ->
        supplier.purchases.map { HistoryRow(it.createdAt, supplier.name, "Purchase", it.amount, it.paid, it.note) } +
            supplier.payments.map { HistoryRow(it.createdAt, supplier.name, "Payment", it.amount, it.amount, it.note) }
    }.filter { (rangeStart == null || it.at >= rangeStart) && (rangeEnd == null || it.at <= rangeEnd) }.sortedBy { it.at }
    val purchaseTotal = rows.filter { it.type == "Purchase" }.sumOf { it.amount }
    val paymentTotal = rows.filter { it.type == "Purchase" }.sumOf { it.paid } + rows.filter { it.type == "Payment" }.sumOf { it.amount }
    val pending = (purchaseTotal - paymentTotal).coerceAtLeast(0.0)
    val document = PdfDocument()
    var pageNumber = 0
    var page: PdfDocument.Page? = null
    var canvas: Canvas? = null
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK; textSize = 10f }
    val bold = Paint(paint).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    var y = 0f
    fun newPage() {
        page?.let { document.finishPage(it) }
        pageNumber++
        page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNumber).create())
        canvas = page!!.canvas
        y = 48f
    }
    fun line(value: String, style: Paint = paint, gap: Float = 19f) {
        if (y > 790f) newPage()
        canvas?.drawText(value.take(96), 42f, y, style)
        y += gap
    }
    try {
        newPage()
        line(shopName, Paint(bold).apply { textSize = 22f }, 28f)
        line(shopAddress)
        line("Phone: $shopPhone")
        y += 10f
        line("SUPPLIER TRANSACTION HISTORY", Paint(bold).apply { textSize = 15f }, 25f)
        line("Supplier: $supplierFilter", bold)
        line("Date range: $dateRangeLabel")
        line("Generated: " + SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date()))
        y += 8f
        line("Total purchases: Rs. ${money(purchaseTotal)}", bold)
        line("Total payments: Rs. ${money(paymentTotal)}", bold)
        line("Pending balance for selected transactions: Rs. ${money(pending)}", bold, 27f)
        canvas?.drawLine(42f, y - 7f, 553f, y - 7f, paint)
        line("DATE          SUPPLIER          TYPE        AMOUNT       PAID", bold, 23f)
        rows.forEach { row ->
            val date = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(row.at))
            line("$date   ${row.supplier.take(17).padEnd(17)} ${row.type.padEnd(9)} ${money(row.amount).padStart(9)} ${money(row.paid).padStart(9)}")
            if (row.note.isNotBlank()) line("Note: ${row.note}", paint, 16f)
        }
        if (rows.isEmpty()) line("No supplier transactions found for this filter.")
        y += 10f
        line("Generated by Smart Dukaan", bold)
        page?.let { document.finishPage(it) }
        val folder = File(context.cacheDir, "supplier_history").apply { mkdirs() }
        val safeName = supplierFilter.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(folder, "Supplier_History_${safeName}_${System.currentTimeMillis()}.pdf")
        file.outputStream().use { document.writeTo(it) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Supplier transaction history - $supplierFilter")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share supplier history PDF"))
    } catch (error: Exception) {
        android.widget.Toast.makeText(context, "Could not create PDF: ${error.localizedMessage ?: "Please try again."}", android.widget.Toast.LENGTH_LONG).show()
    } finally {
        document.close()
    }
}


private fun shareSupplierPurchaseReceipt(context: Context, supplier: Supplier, purchase: SupplierPurchase) {
    val prefs = context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE)
    val shopName = prefs.getString("invoice_shop_name", "Nandi") ?: "Nandi"
    val shopPhone = prefs.getString("invoice_shop_phone", "8197536107") ?: "8197536107"
    val shopAddress = prefs.getString("invoice_shop_address", "Devara-Gennur, Karnataka - 586125") ?: "Devara-Gennur, Karnataka - 586125"
    val balanceAfter = (supplier.purchases.sumOf { it.amount } + purchase.amount - supplier.purchases.sumOf { it.paid } - purchase.paid - supplier.payments.sumOf { it.amount }).coerceAtLeast(0.0)
    val document = PdfDocument()
    try {
        val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val canvas = page.canvas
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK; textSize = 13f }
        val bold = Paint(paint).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        var y = 58f
        fun line(value: String, style: Paint = paint, gap: Float = 27f) {
            canvas.drawText(value.take(88), 48f, y, style)
            y += gap
        }
        line(shopName, Paint(bold).apply { textSize = 25f }, 34f)
        line(shopAddress)
        line("Phone: $shopPhone")
        y += 18f
        line("SUPPLIER PURCHASE RECEIPT", Paint(bold).apply { textSize = 19f }, 38f)
        line("Purchase date: " + SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(purchase.createdAt)))
        line("Receipt ID: SPUR-" + purchase.createdAt)
        y += 12f
        canvas.drawLine(48f, y, 547f, y, paint)
        y += 34f
        line("Supplier: " + supplier.name, bold)
        if (supplier.phone.isNotBlank()) line("Supplier phone: " + supplier.phone)
        y += 10f
        line("PURCHASE AMOUNT: Rs. " + money(purchase.amount), Paint(bold).apply { textSize = 20f }, 36f)
        line("Paid initially: Rs. " + money(purchase.paid))
        line("Pending for this purchase: Rs. " + money((purchase.amount - purchase.paid).coerceAtLeast(0.0)))
        if (purchase.dueAt > 0L) line("Payment due date: " + SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(purchase.dueAt)))
        line("Purchase note: " + purchase.note.ifBlank { "-" })
        y += 8f
        line("Current total supplier pending: Rs. " + money(balanceAfter), bold, 38f)
        canvas.drawLine(48f, y, 547f, y, paint)
        y += 35f
        line("This receipt confirms the supplier purchase recorded in Smart Dukaan.")
        y += 24f
        line("Generated by Smart Dukaan", bold)
        document.finishPage(page)
        val folder = File(context.cacheDir, "supplier_statements").apply { mkdirs() }
        val safeName = supplier.name.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(folder, "Supplier_Purchase_Receipt_" + safeName + "_" + purchase.createdAt + ".pdf")
        file.outputStream().use { document.writeTo(it) }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Supplier purchase receipt - " + supplier.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share supplier purchase receipt"))
    } catch (error: Exception) {
        android.widget.Toast.makeText(context, "Could not create purchase receipt: " + (error.localizedMessage ?: "Please try again."), android.widget.Toast.LENGTH_LONG).show()
    } finally {
        document.close()
    }
}

private fun shareSupplierPaymentReceipt(context: Context, supplier: Supplier, payment: SupplierPayment, balanceAfter: Double) {
    val prefs = context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE)
    val shopName = prefs.getString("invoice_shop_name", "Nandi") ?: "Nandi"
    val shopPhone = prefs.getString("invoice_shop_phone", "8197536107") ?: "8197536107"
    val shopAddress = prefs.getString("invoice_shop_address", "Devara-Gennur, Karnataka - 586125") ?: "Devara-Gennur, Karnataka - 586125"
    val document = PdfDocument()
    try {
        val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val canvas = page.canvas
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK; textSize = 13f }
        val bold = Paint(paint).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        var y = 58f
        fun line(value: String, style: Paint = paint, gap: Float = 27f) {
            canvas.drawText(value.take(88), 48f, y, style)
            y += gap
        }
        line(shopName, Paint(bold).apply { textSize = 25f }, 34f)
        line(shopAddress)
        line("Phone: $shopPhone")
        y += 18f
        line("SUPPLIER PAYMENT RECEIPT", Paint(bold).apply { textSize = 19f }, 38f)
        line("Receipt date: " + SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(payment.createdAt)))
        line("Receipt ID: SP-" + payment.createdAt)
        y += 12f
        canvas.drawLine(48f, y, 547f, y, paint)
        y += 34f
        line("Supplier: " + supplier.name, bold)
        if (supplier.phone.isNotBlank()) line("Supplier phone: " + supplier.phone)
        y += 10f
        line("PAYMENT AMOUNT: Rs. " + money(payment.amount), Paint(bold).apply { textSize = 20f }, 38f)
        line("Payment note: " + payment.note.ifBlank { "-" })
        y += 8f
        line("Remaining pending balance: Rs. " + money(balanceAfter), bold, 38f)
        canvas.drawLine(48f, y, 547f, y, paint)
        y += 35f
        line("This receipt confirms the supplier payment recorded in Smart Dukaan.")
        y += 24f
        line("Generated by Smart Dukaan", bold)
        document.finishPage(page)
        val folder = File(context.cacheDir, "supplier_statements").apply { mkdirs() }
        val safeName = supplier.name.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(folder, "Supplier_Payment_Receipt_" + safeName + "_" + payment.createdAt + ".pdf")
        file.outputStream().use { document.writeTo(it) }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Supplier payment receipt - " + supplier.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share supplier payment receipt"))
    } catch (error: Exception) {
        android.widget.Toast.makeText(context, "Could not create receipt: " + (error.localizedMessage ?: "Please try again."), android.widget.Toast.LENGTH_LONG).show()
    } finally {
        document.close()
    }
}

private fun shareSupplierLedgerCsv(context: Context, supplier: Supplier) {
    fun csv(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""
    val purchased = supplier.purchases.sumOf { it.amount }
    val paid = supplier.purchases.sumOf { it.paid } + supplier.payments.sumOf { it.amount }
    val pending = (purchased - paid).coerceAtLeast(0.0)
    val rows = mutableListOf(
        listOf("Supplier Ledger", supplier.name),
        listOf("Phone", supplier.phone),
        listOf("Total Purchases (INR)", money(purchased)),
        listOf("Total Paid (INR)", money(paid)),
        listOf("Pending Balance (INR)", money(pending)),
        emptyList<String>(),
        listOf("Date", "Type", "Amount (INR)", "Note")
    )
    supplier.purchases.forEach { p -> rows.add(listOf(SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(p.createdAt)), "Purchase", money(p.amount), p.note)) }
    supplier.payments.forEach { p -> rows.add(listOf(SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(p.createdAt)), "Payment", money(p.amount), p.note)) }
    val content = "\uFEFF" + rows.joinToString("\r\n") { row -> row.joinToString(",") { csv(it) } }
    try {
        val folder = File(context.cacheDir, "supplier_statements").apply { mkdirs() }
        val safeName = supplier.name.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(folder, "Supplier_Ledger_${safeName}_${System.currentTimeMillis()}.csv")
        file.writeText(content, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply { type = "text/csv"; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, "Supplier ledger - ${supplier.name}"); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        context.startActivity(Intent.createChooser(send, "Export supplier ledger"))
    } catch (error: Exception) {
        android.widget.Toast.makeText(context, "Could not export ledger: ${error.localizedMessage ?: "Please try again."}", android.widget.Toast.LENGTH_LONG).show()
    }
}

private fun shareAllSuppliersCsv(context: Context, suppliers: List<Supplier>) {
    fun csv(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""
    val totalPurchases = suppliers.sumOf { supplier -> supplier.purchases.sumOf { it.amount } }
    val totalPaid = suppliers.sumOf { supplier -> supplier.purchases.sumOf { it.paid } + supplier.payments.sumOf { it.amount } }
    val totalPending = (totalPurchases - totalPaid).coerceAtLeast(0.0)
    val rows = mutableListOf(
        listOf("Smart Dukaan - All Suppliers Report"),
        listOf("Generated", SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date())),
        listOf("Number of Suppliers", suppliers.size.toString()),
        listOf("Total Purchases (INR)", money(totalPurchases)),
        listOf("Total Paid (INR)", money(totalPaid)),
        listOf("Total Pending (INR)", money(totalPending)),
        emptyList<String>(),
        listOf("Date", "Supplier", "Phone", "Transaction Type", "Amount (INR)", "Initially Paid (INR)", "Note")
    )
    data class ExportRow(val at: Long, val supplier: Supplier, val type: String, val amount: Double, val paid: Double, val note: String)
    val transactions = suppliers.flatMap { supplier ->
        supplier.purchases.map { ExportRow(it.createdAt, supplier, "Purchase", it.amount, it.paid, it.note) } +
            supplier.payments.map { ExportRow(it.createdAt, supplier, "Payment", it.amount, it.amount, it.note) }
    }.sortedBy { it.at }
    transactions.forEach { row ->
        rows.add(listOf(
            SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(row.at)),
            row.supplier.name,
            row.supplier.phone,
            row.type,
            money(row.amount),
            money(row.paid),
            row.note
        ))
    }
    if (transactions.isEmpty()) rows.add(listOf("No supplier transactions recorded"))
    val content = "\uFEFF" + rows.joinToString("\r\n") { row -> row.joinToString(",") { csv(it) } }
    try {
        val folder = File(context.cacheDir, "supplier_statements").apply { mkdirs() }
        val file = File(folder, "All_Suppliers_Report_${System.currentTimeMillis()}.csv")
        file.writeText(content, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Smart Dukaan - All Suppliers Report")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share all suppliers report"))
    } catch (error: Exception) {
        android.widget.Toast.makeText(context, "Could not export supplier report: ${error.localizedMessage ?: "Please try again."}", android.widget.Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun SupplierManagementScreen(
    suppliers: List<Supplier>,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    onAddSupplier: (Supplier) -> Unit,
    onUpdateSupplier: (String, Supplier) -> Unit,
    onDeleteSupplier: (Supplier) -> Unit,
    onAddPurchase: (String, SupplierPurchase) -> Unit,
    onUpdatePurchase: (String, SupplierPurchase, SupplierPurchase) -> Unit,
    onDeletePurchase: (String, SupplierPurchase) -> Unit,
    onAddPayment: (String, SupplierPayment) -> Unit,
    onUpdatePayment: (String, SupplierPayment, SupplierPayment) -> Unit,
    onDeletePayment: (String, SupplierPayment) -> Unit
) {
    val context = LocalContext.current
    var supplierName by remember { mutableStateOf("") }
    var supplierPhone by remember { mutableStateOf("") }
    var selectedSupplier by remember { mutableStateOf("") }
    var purchaseAmount by remember { mutableStateOf("") }
    var paidAmount by remember { mutableStateOf("") }
    var purchaseNote by remember { mutableStateOf("") }
    var purchaseDueDate by remember { mutableStateOf("") }
    var paymentSupplier by remember { mutableStateOf("") }
    var paymentAmount by remember { mutableStateOf("") }
    var paymentNote by remember { mutableStateOf("") }
    var paymentError by remember { mutableStateOf<String?>(null) }
    var lastReceiptSupplier by remember { mutableStateOf<Supplier?>(null) }
    var lastReceiptPayment by remember { mutableStateOf<SupplierPayment?>(null) }
    var lastReceiptBalance by remember { mutableStateOf(0.0) }
    var lastPurchaseReceiptSupplier by remember { mutableStateOf<Supplier?>(null) }
    var lastPurchaseReceipt by remember { mutableStateOf<SupplierPurchase?>(null) }
    var editingPurchaseSupplier by remember { mutableStateOf<String?>(null) }
    var editingPurchase by remember { mutableStateOf<SupplierPurchase?>(null) }
    var editPurchaseAmount by remember { mutableStateOf("") }
    var editPurchasePaid by remember { mutableStateOf("") }
    var editPurchaseNote by remember { mutableStateOf("") }
    var editPurchaseDueDate by remember { mutableStateOf("") }
    var editPurchaseError by remember { mutableStateOf<String?>(null) }
    var deletingPurchaseSupplier by remember { mutableStateOf<String?>(null) }
    var deletingPurchase by remember { mutableStateOf<SupplierPurchase?>(null) }
    var editingPaymentSupplier by remember { mutableStateOf<String?>(null) }
    var editingPayment by remember { mutableStateOf<SupplierPayment?>(null) }
    var editPaymentAmount by remember { mutableStateOf("") }
    var editPaymentNote by remember { mutableStateOf("") }
    var editPaymentError by remember { mutableStateOf<String?>(null) }
    var deletingPaymentSupplier by remember { mutableStateOf<String?>(null) }
    var deletingPayment by remember { mutableStateOf<SupplierPayment?>(null) }
    var paymentMenu by remember { mutableStateOf(false) }
    var supplierSearch by remember { mutableStateOf("") }
    var editingSupplier by remember { mutableStateOf<Supplier?>(null) }
    var editSupplierName by remember { mutableStateOf("") }
    var editSupplierPhone by remember { mutableStateOf("") }
    var editSupplierError by remember { mutableStateOf<String?>(null) }
    var deletingSupplier by remember { mutableStateOf<Supplier?>(null) }
    var supplierError by remember { mutableStateOf<String?>(null) }
    var purchaseError by remember { mutableStateOf<String?>(null) }
    var supplierMenu by remember { mutableStateOf(false) }
    val filteredSuppliers = suppliers.filter { it.name.contains(supplierSearch.trim(), ignoreCase = true) || it.phone.contains(supplierSearch.trim(), ignoreCase = true) }
    val totalPending = suppliers.sumOf { s -> (s.purchases.sumOf { it.amount } - s.purchases.sumOf { it.paid } - s.payments.sumOf { it.amount }).coerceAtLeast(0.0) }
    val totalPurchases = suppliers.sumOf { s -> s.purchases.sumOf { it.amount } }
    val totalPaid = suppliers.sumOf { s -> s.purchases.sumOf { it.paid } + s.payments.sumOf { it.amount } }
    val supplierDueReminders = suppliers.mapNotNull { supplier ->
        val pending = (supplier.purchases.sumOf { it.amount } - supplier.purchases.sumOf { it.paid } - supplier.payments.sumOf { it.amount }).coerceAtLeast(0.0)
        val dueAt = supplier.purchases.filter { it.dueAt > 0L }.minOfOrNull { it.dueAt }
        if (pending > 0.0 && dueAt != null) Triple(supplier, pending, dueAt) else null
    }.sortedBy { it.third }
    val paymentHistory = suppliers.flatMap { supplier ->
        supplier.purchases.filter { it.paid > 0 }.map {
            SupplierPaymentHistoryEntry(it.createdAt, supplier.name, it.paid, supplierBalanceAfterPayment(supplier, it.createdAt))
        } + supplier.payments.map {
            SupplierPaymentHistoryEntry(it.createdAt, supplier.name, it.amount, supplierBalanceAfterPayment(supplier, it.createdAt))
        }
    }.sortedByDescending { it.createdAt }.take(10)

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") }
            Text("Supplier Management", color = Navy, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Navy)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Total purchases recorded", color = Color.White.copy(alpha = .8f))
                        Text("₹ " + money(totalPurchases), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        HorizontalDivider(color = Color.White.copy(alpha = .2f))
                        Text("Total paid to suppliers", color = Color.White.copy(alpha = .8f))
                        Text("₹ " + money(totalPaid), color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                        HorizontalDivider(color = Color.White.copy(alpha = .2f))
                        Text("Pending supplier payments", color = Color.White.copy(alpha = .8f))
                        Text("₹ " + money(totalPending), color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (supplierDueReminders.isNotEmpty()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF5E8)), shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Supplier payment reminders", color = Navy, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            supplierDueReminders.forEach { reminder ->
                                val dateText = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(reminder.third))
                                val dueDay = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(reminder.third))
                                val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                                val overdue = dueDay < today
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(reminder.first.name, color = Navy, fontWeight = FontWeight.SemiBold)
                                        Text((if (overdue) "Overdue • " else "Due • ") + dateText, color = if (overdue) Color(0xFFB3261E) else Color.Gray, fontSize = 12.sp)
                                    }
                                    Text("₹" + money(reminder.second), color = Navy, fontWeight = FontWeight.Bold)
                                }
                            }
                            Text("In-app reminder based on recorded due dates and current supplier balance.", color = Color.Gray, fontSize = 11.sp)
                        }
                    }
                }
            }
            if (paymentHistory.isNotEmpty()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Supplier payment summary", color = Navy, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Column(Modifier.weight(1f).background(SoftBlue, RoundedCornerShape(10.dp)).padding(12.dp)) {
                                    Text("Total paid", color = Color.Gray, fontSize = 11.sp)
                                    Text("₹" + money(totalPaid), color = Teal, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                }
                                Column(Modifier.weight(1f).background(Color(0xFFFFF5E8), RoundedCornerShape(10.dp)).padding(12.dp)) {
                                    Text("Total pending", color = Color.Gray, fontSize = 11.sp)
                                    Text("₹" + money(totalPending), color = Color(0xFFD07818), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                }
                            }
                            HorizontalDivider(color = Color(0xFFE5EAF2))
                            Text("Recent supplier payment history", color = Navy, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            paymentHistory.forEach { entry ->
                                val date = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(entry.createdAt))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(entry.supplierName, color = Navy, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text(date + " • Remaining ₹" + money(entry.balanceAfter), color = Color.Gray, fontSize = 11.sp)
                                    }
                                    Text("₹" + money(entry.amount), color = Teal, fontWeight = FontWeight.Bold)
                                }
                            }
                            Text("Showing the latest 10 payments across all suppliers.", color = Color.Gray, fontSize = 11.sp)
                        }
                    }
                }
            }
            if (suppliers.isNotEmpty()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text("Supplier-wise pending balance summary", color = Navy, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            suppliers.map { supplier ->
                                supplier to (supplier.purchases.sumOf { it.amount } - supplier.purchases.sumOf { it.paid } - supplier.payments.sumOf { it.amount }).coerceAtLeast(0.0)
                            }.sortedByDescending { it.second }.forEach { (supplier, pendingAmount) ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(supplier.name, color = Navy, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                    Text("₹" + money(pendingAmount), color = if (pendingAmount > 0.0) Color(0xFFD07818) else Teal, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                }
                            }
                            Text("Sorted from highest to lowest pending balance.", color = Color.Gray, fontSize = 11.sp)
                        }
                    }
                }
            }
            if (suppliers.isNotEmpty()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text("Supplier-wise purchase summary", color = Navy, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            suppliers.sortedByDescending { supplier -> supplier.purchases.sumOf { it.amount } }.forEach { supplier ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(supplier.name, color = Navy, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                    Text("₹" + money(supplier.purchases.sumOf { it.amount }), color = Teal, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                }
                            }
                            Text("Sorted from highest to lowest purchase amount.", color = Color.Gray, fontSize = 11.sp)
                        }
                    }
                }
            }
            if (suppliers.isNotEmpty()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Supplier-wise purchase & payment report", color = Navy, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            suppliers.map { supplier ->
                                val purchaseAmount = supplier.purchases.sumOf { it.amount }
                                val paidAmount = supplier.purchases.sumOf { it.paid } + supplier.payments.sumOf { it.amount }
                                val pendingAmount = (purchaseAmount - paidAmount).coerceAtLeast(0.0)
                                Triple(supplier, paidAmount, pendingAmount)
                            }.sortedByDescending { it.third }.forEach { (supplier, paidAmount, pendingAmount) ->
                                Column(Modifier.fillMaxWidth().background(Bg, RoundedCornerShape(10.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(supplier.name, color = Navy, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Purchases", color = Color.Gray, fontSize = 12.sp)
                                        Text("₹" + money(supplier.purchases.sumOf { it.amount }), color = Navy, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Payments made", color = Color.Gray, fontSize = 12.sp)
                                        Text("₹" + money(paidAmount), color = Teal, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Pending balance", color = Color.Gray, fontSize = 12.sp)
                                        Text("₹" + money(pendingAmount), color = Color(0xFFD07818), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    }
                                }
                            }
                            Text("Sorted by highest pending balance. Payments include amounts paid when recording purchases and later supplier payments.", color = Color.Gray, fontSize = 11.sp)
                        }
                    }
                }
            }
            if (suppliers.isNotEmpty()) {
                item {
                    OutlinedButton(
                        onClick = { shareAllSuppliersCsv(context, suppliers) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.TableChart, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Export All Suppliers Report (Excel)")
                    }
                }
            }
            if (suppliers.isNotEmpty()) {
                item {
                    var selectedHistorySupplier by remember { mutableStateOf("All suppliers") }
                    var historySupplierMenu by remember { mutableStateOf(false) }
                    var selectedHistoryDateRange by remember { mutableStateOf("All dates") }
                    var historyDateMenu by remember { mutableStateOf(false) }
                    var customStartDate by remember { mutableStateOf("") }
                    var customEndDate by remember { mutableStateOf("") }
                    val filteredSuppliers = if (selectedHistorySupplier == "All suppliers") suppliers else suppliers.filter { it.name == selectedHistorySupplier }
                    val allTransactions = filteredSuppliers.flatMap { supplier ->
                        supplier.purchases.map { purchase ->
                            Triple(purchase.createdAt, "Purchase • ${supplier.name}", "Amount ₹${money(purchase.amount)} • Paid ₹${money(purchase.paid)}" + if (purchase.note.isBlank()) "" else " • ${purchase.note}")
                        } + supplier.payments.map { payment ->
                            Triple(payment.createdAt, "Payment • ${supplier.name}", "Paid ₹${money(payment.amount)}" + if (payment.note.isBlank()) "" else " • ${payment.note}")
                        }
                    }.sortedByDescending { it.first }
                    val calendar = java.util.Calendar.getInstance()
                    calendar.set(java.util.Calendar.HOUR_OF_DAY, 0)
                    calendar.set(java.util.Calendar.MINUTE, 0)
                    calendar.set(java.util.Calendar.SECOND, 0)
                    calendar.set(java.util.Calendar.MILLISECOND, 0)
                    val todayStart = calendar.timeInMillis
                    val dateFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
                    val customStart = runCatching { dateFormatter.parse(customStartDate)?.time }.getOrNull()
                    val customEnd = runCatching {
                        dateFormatter.parse(customEndDate)?.let { parsed ->
                            java.util.Calendar.getInstance().apply {
                                time = parsed
                                set(java.util.Calendar.HOUR_OF_DAY, 23)
                                set(java.util.Calendar.MINUTE, 59)
                                set(java.util.Calendar.SECOND, 59)
                                set(java.util.Calendar.MILLISECOND, 999)
                            }.timeInMillis
                        }
                    }.getOrNull()
                    val rangeStart = when (selectedHistoryDateRange) {
                        "Today" -> todayStart
                        "This Week" -> todayStart - ((calendar.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7) * 24L * 60L * 60L * 1000L
                        "This Month" -> todayStart - (calendar.get(java.util.Calendar.DAY_OF_MONTH) - 1) * 24L * 60L * 60L * 1000L
                        "Custom range" -> customStart
                        else -> null
                    }
                    val rangeEnd = if (selectedHistoryDateRange == "Custom range") customEnd else if (rangeStart != null) System.currentTimeMillis() else null
                    val customDatesValid = selectedHistoryDateRange != "Custom range" ||
                        (customStart != null && customEnd != null && customStart <= customEnd)
                    val transactions = if (!customDatesValid) emptyList() else allTransactions.filter { transaction ->
                        (rangeStart == null || transaction.first >= rangeStart) &&
                            (rangeEnd == null || transaction.first <= rangeEnd)
                    }.take(30)
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text("Supplier transaction history", color = Navy, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Box {
                                OutlinedButton(onClick = { historySupplierMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text(selectedHistorySupplier)
                                    Spacer(Modifier.weight(1f))
                                    Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                                }
                                DropdownMenu(expanded = historySupplierMenu, onDismissRequest = { historySupplierMenu = false }) {
                                    (listOf("All suppliers") + suppliers.map { it.name }).forEach { supplierOption ->
                                        DropdownMenuItem(text = { Text(supplierOption) }, onClick = {
                                            selectedHistorySupplier = supplierOption
                                            historySupplierMenu = false
                                        })
                                    }
                                }
                            }
                            Box {
                                OutlinedButton(onClick = { historyDateMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text(selectedHistoryDateRange)
                                    Spacer(Modifier.weight(1f))
                                    Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                                }
                                DropdownMenu(expanded = historyDateMenu, onDismissRequest = { historyDateMenu = false }) {
                                    listOf("All dates", "Today", "This Week", "This Month", "Custom range").forEach { rangeOption ->
                                        DropdownMenuItem(text = { Text(rangeOption) }, onClick = {
                                            selectedHistoryDateRange = rangeOption
                                            historyDateMenu = false
                                        })
                                    }
                                }
                            }
                            if (selectedHistoryDateRange == "Custom range") {
                                OutlinedTextField(
                                    value = customStartDate,
                                    onValueChange = { customStartDate = it.take(10) },
                                    label = { Text("Start date (YYYY-MM-DD)") },
                                    placeholder = { Text("2026-12-01") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = customEndDate,
                                    onValueChange = { customEndDate = it.take(10) },
                                    label = { Text("End date (YYYY-MM-DD)") },
                                    placeholder = { Text("2026-12-17") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (!customDatesValid) {
                                    Text("Enter valid dates in YYYY-MM-DD format. Start date must not be after end date.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    shareSupplierHistoryPdf(context, filteredSuppliers, selectedHistorySupplier, selectedHistoryDateRange, rangeStart, rangeEnd, customDatesValid)
                                },
                                enabled = customDatesValid,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.PictureAsPdf, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Export / Share History PDF")
                            }
                            if (transactions.isEmpty()) {
                                Text(if (customDatesValid) "No supplier transactions found for this filter." else "Correct the custom date range to view transactions.", color = Color.Gray, fontSize = 12.sp)
                            } else {
                                transactions.forEachIndexed { index, transaction ->
                                    if (index > 0) HorizontalDivider(color = Color(0xFFE5EAF2))
                                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(transaction.second, color = Navy, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text(SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(transaction.first)), color = Color.Gray, fontSize = 11.sp)
                                        Text(transaction.third, color = Teal, fontSize = 12.sp)
                                    }
                                }
                            }
                            Text("Showing up to 30 latest purchases and payments matching the supplier and date filters.", color = Color.Gray, fontSize = 11.sp)
                        }
                    }
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Add supplier", color = Navy, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        OutlinedTextField(supplierName, { supplierName = it; supplierError = null }, label = { Text("Supplier name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(supplierPhone, { supplierPhone = it.filter { ch -> ch.isDigit() || ch == '+' }.take(15) }, label = { Text("Phone number (optional)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true, modifier = Modifier.fillMaxWidth())
                        supplierError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Button(onClick = {
                            val clean = supplierName.trim()
                            supplierError = when {
                                clean.isBlank() -> "Enter supplier name."
                                suppliers.any { it.name.equals(clean, ignoreCase = true) } -> "This supplier already exists."
                                else -> null
                            }
                            if (supplierError == null) {
                                onAddSupplier(Supplier(clean, supplierPhone.trim()))
                                supplierName = ""; supplierPhone = ""
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.PersonAdd, null); Spacer(Modifier.width(6.dp)); Text("Save Supplier") }
                    }
                }
            }
            if (suppliers.isNotEmpty()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Record supplier purchase", color = Navy, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            Box {
                                OutlinedButton(onClick = { supplierMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text(if (selectedSupplier.isBlank()) "Select supplier" else selectedSupplier)
                                    Spacer(Modifier.weight(1f)); Icon(Icons.Default.ArrowDropDown, null)
                                }
                                DropdownMenu(expanded = supplierMenu, onDismissRequest = { supplierMenu = false }) {
                                    suppliers.forEach { s -> DropdownMenuItem(text = { Text(s.name) }, onClick = { selectedSupplier = s.name; supplierMenu = false; purchaseError = null }) }
                                }
                            }
                            OutlinedTextField(purchaseAmount, { purchaseAmount = it.filter { ch -> ch.isDigit() || ch == '.' }; purchaseError = null }, label = { Text("Purchase amount (₹) *") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(paidAmount, { paidAmount = it.filter { ch -> ch.isDigit() || ch == '.' }; purchaseError = null }, label = { Text("Amount paid now (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(purchaseNote, { purchaseNote = it }, label = { Text("Note (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(purchaseDueDate, { purchaseDueDate = it.take(10); purchaseError = null }, label = { Text("Payment due date (YYYY-MM-DD)") }, placeholder = { Text("Optional") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            purchaseError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                            Button(onClick = {
                                val amount = purchaseAmount.toDoubleOrNull()
                                val paid = if (paidAmount.isBlank()) 0.0 else paidAmount.toDoubleOrNull()
                                purchaseError = when {
                                    selectedSupplier.isBlank() -> "Select a supplier."
                                    amount == null || amount <= 0 -> "Enter a valid purchase amount."
                                    paid == null || paid < 0 -> "Enter a valid paid amount."
                                    paid > amount -> "Paid amount cannot exceed purchase amount."
                                    purchaseDueDate.isNotBlank() && runCatching { SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }.parse(purchaseDueDate) ?: throw IllegalArgumentException() }.isFailure -> "Enter due date as YYYY-MM-DD."
                                    else -> null
                                }
                                if (purchaseError == null) {
                                    val dueAt = if (purchaseDueDate.isBlank()) 0L else SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }.parse(purchaseDueDate)!!.time
                                    val savedPurchase = SupplierPurchase(System.currentTimeMillis(), amount!!, paid!!, purchaseNote.trim(), dueAt)
                                    lastPurchaseReceiptSupplier = suppliers.firstOrNull { it.name == selectedSupplier }
                                    lastPurchaseReceipt = savedPurchase
                                    onAddPurchase(selectedSupplier, savedPurchase)
                                    purchaseAmount = ""; paidAmount = ""; purchaseNote = ""; purchaseDueDate = ""
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.AddShoppingCart, null); Spacer(Modifier.width(6.dp)); Text("Save Purchase") }
                            if (lastPurchaseReceiptSupplier != null && lastPurchaseReceipt != null) {
                                OutlinedButton(
                                    onClick = { shareSupplierPurchaseReceipt(context, lastPurchaseReceiptSupplier!!, lastPurchaseReceipt!!) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.PictureAsPdf, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Share Last Purchase Receipt PDF")
                                }
                            }
                            Text("Pending amount = purchase amount − amount paid.", color = Color.Gray, fontSize = 11.sp)
                        }
                    }
                }
            }
            if (suppliers.isNotEmpty()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Record supplier payment", color = Navy, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            Box {
                                OutlinedButton(onClick = { paymentMenu = true }, modifier = Modifier.fillMaxWidth()) { Text(if (paymentSupplier.isBlank()) "Select supplier" else paymentSupplier); Spacer(Modifier.weight(1f)); Icon(Icons.Default.ArrowDropDown, null) }
                                DropdownMenu(expanded = paymentMenu, onDismissRequest = { paymentMenu = false }) { suppliers.forEach { supplier -> DropdownMenuItem(text = { Text(supplier.name) }, onClick = { paymentSupplier = supplier.name; paymentMenu = false; paymentError = null }) } }
                            }
                            OutlinedTextField(paymentAmount, { paymentAmount = it.filter { ch -> ch.isDigit() || ch == '.' }; paymentError = null }, label = { Text("Payment amount (₹) *") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(paymentNote, { paymentNote = it }, label = { Text("Note (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            paymentError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                            Button(onClick = {
                                val amount = paymentAmount.toDoubleOrNull()
                                val supplier = suppliers.firstOrNull { it.name == paymentSupplier }
                                val pending = supplier?.let { (it.purchases.sumOf { p -> p.amount } - it.purchases.sumOf { p -> p.paid } - it.payments.sumOf { p -> p.amount }).coerceAtLeast(0.0) } ?: 0.0
                                paymentError = when { supplier == null -> "Select a supplier."; amount == null || amount <= 0 -> "Enter a valid payment amount."; amount > pending + 0.000001 -> "Payment cannot exceed pending balance of ₹${money(pending)}."; else -> null }
                                if (paymentError == null) {
                                    val savedPayment = SupplierPayment(System.currentTimeMillis(), amount!!, paymentNote.trim())
                                    lastReceiptSupplier = supplier
                                    lastReceiptPayment = savedPayment
                                    lastReceiptBalance = (pending - amount).coerceAtLeast(0.0)
                                    onAddPayment(paymentSupplier, savedPayment)
                                    paymentAmount = ""
                                    paymentNote = ""
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Payments, null); Spacer(Modifier.width(6.dp)); Text("Save Payment") }
                            if (lastReceiptSupplier != null && lastReceiptPayment != null) {
                                OutlinedButton(
                                    onClick = { shareSupplierPaymentReceipt(context, lastReceiptSupplier!!, lastReceiptPayment!!, lastReceiptBalance) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.PictureAsPdf, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Share Last Payment Receipt PDF")
                                }
                            }
                            Text("Payments reduce the pending supplier balance.", color = Color.Gray, fontSize = 11.sp)
                        }
                    }
                }
            }
            item {
                Text("Your suppliers", color = Navy, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                OutlinedTextField(
                    value = supplierSearch,
                    onValueChange = { supplierSearch = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Search by supplier name or phone") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search suppliers") },
                    trailingIcon = {
                        if (supplierSearch.isNotEmpty()) IconButton(onClick = { supplierSearch = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
                )
            }
            if (suppliers.isEmpty()) item { Text("No suppliers added yet.", color = Color.Gray) }
            else if (filteredSuppliers.isEmpty()) item { Text("No suppliers match your search.", color = Color.Gray) }
            itemsIndexed(filteredSuppliers) { _, supplier ->
                val purchased = supplier.purchases.sumOf { it.amount }
                val paid = supplier.purchases.sumOf { it.paid } + supplier.payments.sumOf { it.amount }
                val pending = (purchased - paid).coerceAtLeast(0.0)
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(supplier.name, color = Navy, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        if (supplier.phone.isNotBlank()) Text(supplier.phone, color = Color.Gray, fontSize = 12.sp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Purchased: ₹${money(purchased)}", color = Navy, fontSize = 12.sp)
                            Text("Paid: ₹${money(paid)}", color = Teal, fontSize = 12.sp)
                        }
                        Text("Pending: ₹${money(pending)}", color = if (pending > 0) Color(0xFFD07818) else Teal, fontWeight = FontWeight.Bold)
                        supplier.purchases.sortedByDescending { it.createdAt }.forEach { p ->
                            val date = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(p.createdAt))
                            val noteText = if (p.note.isBlank()) "" else " • " + p.note
                            Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                                Text("$date • Purchase ₹${money(p.amount)} • Paid initially ₹${money(p.paid)}$noteText", color = Color.Gray, fontSize = 11.sp)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    TextButton(onClick = {
                                        editingPurchaseSupplier = supplier.name
                                        editingPurchase = p
                                        editPurchaseAmount = p.amount.toString()
                                        editPurchasePaid = p.paid.toString()
                                        editPurchaseNote = p.note
                                        editPurchaseDueDate = if (p.dueAt > 0L) SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(p.dueAt)) else ""
                                        editPurchaseError = null
                                    }) { Icon(Icons.Default.Edit, null); Text("Edit") }
                                    TextButton(onClick = { deletingPurchaseSupplier = supplier.name; deletingPurchase = p }) {
                                        Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error)
                                        Text("Delete", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                        supplier.payments.sortedByDescending { it.createdAt }.forEach { p ->
                            val date = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(p.createdAt))
                            val noteText = if (p.note.isBlank()) "" else " • " + p.note
                            val remaining = supplierBalanceAfterPayment(supplier, p.createdAt)
                            Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                                Text("$date • Payment ₹${money(p.amount)} • Remaining ₹${money(remaining)}$noteText", color = Teal, fontSize = 11.sp)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    TextButton(onClick = {
                                        editingPaymentSupplier = supplier.name
                                        editingPayment = p
                                        editPaymentAmount = p.amount.toString()
                                        editPaymentNote = p.note
                                        editPaymentError = null
                                    }) { Icon(Icons.Default.Edit, null); Text("Edit") }
                                    TextButton(onClick = { deletingPaymentSupplier = supplier.name; deletingPayment = p }) {
                                        Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error)
                                        Text("Delete", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                        if (supplier.purchases.isEmpty()) Text("No purchases recorded yet.", color = Color.Gray, fontSize = 12.sp)
                        OutlinedButton(onClick = { shareSupplierStatement(context, supplier) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Share, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Share Supplier Statement PDF")
                        }
                        OutlinedButton(onClick = { shareSupplierLedgerCsv(context, supplier) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.TableChart, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Export Supplier Ledger (Excel)")
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { editingSupplier = supplier; editSupplierName = supplier.name; editSupplierPhone = supplier.phone; editSupplierError = null }, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.Edit, contentDescription = null); Spacer(Modifier.width(5.dp)); Text("Edit")
                            }
                            OutlinedButton(onClick = { deletingSupplier = supplier }, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(5.dp)); Text("Delete", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
    editingSupplier?.let { original ->
        AlertDialog(onDismissRequest = { editingSupplier = null }, title = { Text("Edit supplier") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(editSupplierName, { editSupplierName = it; editSupplierError = null }, label = { Text("Supplier name *") }, singleLine = true)
                OutlinedTextField(editSupplierPhone, { editSupplierPhone = it.take(15) }, label = { Text("Phone number (optional)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true)
                editSupplierError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } },
            confirmButton = { TextButton(onClick = {
                val clean = editSupplierName.trim()
                editSupplierError = when { clean.isBlank() -> "Enter supplier name."; suppliers.any { it.name.equals(clean, ignoreCase = true) && it.name != original.name } -> "Another supplier already uses this name."; else -> null }
                if (editSupplierError == null) { onUpdateSupplier(original.name, original.copy(name = clean, phone = editSupplierPhone.trim())); if (selectedSupplier == original.name) selectedSupplier = clean; if (paymentSupplier == original.name) paymentSupplier = clean; editingSupplier = null }
            }) { Text("Save changes") } },
            dismissButton = { TextButton(onClick = { editingSupplier = null }) { Text("Cancel") } }
        )
    }
    editingPurchase?.let { original ->
        AlertDialog(
            onDismissRequest = { editingPurchase = null; editingPurchaseSupplier = null },
            title = { Text("Edit supplier purchase") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(editPurchaseAmount, { editPurchaseAmount = it.filter { ch -> ch.isDigit() || ch == '.' }; editPurchaseError = null }, label = { Text("Purchase amount (₹) *") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(editPurchasePaid, { editPurchasePaid = it.filter { ch -> ch.isDigit() || ch == '.' }; editPurchaseError = null }, label = { Text("Initially paid (₹) *") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(editPurchaseDueDate, { editPurchaseDueDate = it; editPurchaseError = null }, label = { Text("Due date (YYYY-MM-DD)") }, singleLine = true)
                OutlinedTextField(editPurchaseNote, { editPurchaseNote = it }, label = { Text("Purchase note") }, singleLine = true)
                editPurchaseError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } },
            confirmButton = { TextButton(onClick = {
                val amount = editPurchaseAmount.toDoubleOrNull()
                val paid = editPurchasePaid.toDoubleOrNull()
                val validDue = editPurchaseDueDate.isBlank() || runCatching { SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }.parse(editPurchaseDueDate) ?: throw IllegalArgumentException() }.isSuccess
                editPurchaseError = when {
                    amount == null || amount <= 0 -> "Enter a valid purchase amount."
                    paid == null || paid < 0 -> "Enter a valid paid amount."
                    paid > amount -> "Paid amount cannot exceed purchase amount."
                    !validDue -> "Enter due date as YYYY-MM-DD."
                    else -> null
                }
                if (editPurchaseError == null) {
                    val due = if (editPurchaseDueDate.isBlank()) 0L else SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }.parse(editPurchaseDueDate)!!.time
                    onUpdatePurchase(editingPurchaseSupplier!!, original, original.copy(amount = amount!!, paid = paid!!, note = editPurchaseNote.trim(), dueAt = due))
                    editingPurchase = null
                    editingPurchaseSupplier = null
                }
            }) { Text("Save changes") } },
            dismissButton = { TextButton(onClick = { editingPurchase = null; editingPurchaseSupplier = null }) { Text("Cancel") } }
        )
    }
    if (deletingPurchase != null && deletingPurchaseSupplier != null) {
        AlertDialog(
            onDismissRequest = { deletingPurchase = null; deletingPurchaseSupplier = null },
            title = { Text("Delete purchase record?") },
            text = { Text("Delete this supplier purchase of ₹${money(deletingPurchase!!.amount)}? This cannot be undone.") },
            confirmButton = { TextButton(onClick = {
                onDeletePurchase(deletingPurchaseSupplier!!, deletingPurchase!!)
                deletingPurchase = null
                deletingPurchaseSupplier = null
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deletingPurchase = null; deletingPurchaseSupplier = null }) { Text("Cancel") } }
        )
    }
    editingPayment?.let { original ->
        AlertDialog(
            onDismissRequest = { editingPayment = null; editingPaymentSupplier = null },
            title = { Text("Edit supplier payment") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(editPaymentAmount, { editPaymentAmount = it.filter { ch -> ch.isDigit() || ch == '.' }; editPaymentError = null }, label = { Text("Payment amount (₹) *") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(editPaymentNote, { editPaymentNote = it }, label = { Text("Payment note") }, singleLine = true)
                editPaymentError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } },
            confirmButton = { TextButton(onClick = {
                val amount = editPaymentAmount.toDoubleOrNull()
                editPaymentError = if (amount == null || amount <= 0) "Enter a valid payment amount." else null
                if (editPaymentError == null) {
                    onUpdatePayment(editingPaymentSupplier!!, original, original.copy(amount = amount!!, note = editPaymentNote.trim()))
                    editingPayment = null
                    editingPaymentSupplier = null
                }
            }) { Text("Save changes") } },
            dismissButton = { TextButton(onClick = { editingPayment = null; editingPaymentSupplier = null }) { Text("Cancel") } }
        )
    }
    if (deletingPayment != null && deletingPaymentSupplier != null) {
        AlertDialog(
            onDismissRequest = { deletingPayment = null; deletingPaymentSupplier = null },
            title = { Text("Delete payment record?") },
            text = { Text("Delete this supplier payment of ₹${money(deletingPayment!!.amount)}? This cannot be undone.") },
            confirmButton = { TextButton(onClick = {
                onDeletePayment(deletingPaymentSupplier!!, deletingPayment!!)
                deletingPayment = null
                deletingPaymentSupplier = null
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deletingPayment = null; deletingPaymentSupplier = null }) { Text("Cancel") } }
        )
    }
    deletingSupplier?.let { supplier ->
        val hasRecords = supplier.purchases.isNotEmpty() || supplier.payments.isNotEmpty()
        AlertDialog(onDismissRequest = { deletingSupplier = null }, title = { Text("Delete supplier?") },
            text = { Text(if (hasRecords) "Delete " + supplier.name + " and all its purchase records and payment history? This cannot be undone." else "Delete " + supplier.name + "? This cannot be undone.") },
            confirmButton = { TextButton(onClick = { onDeleteSupplier(supplier); if (selectedSupplier == supplier.name) selectedSupplier = ""; if (paymentSupplier == supplier.name) paymentSupplier = ""; deletingSupplier = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deletingSupplier = null }) { Text("Cancel") } }
        )
    }

}


@Composable
private fun ExpenseManagerScreen(expenses: List<Expense>, sales: List<Sale>, modifier: Modifier, onBack: () -> Unit, onAdd: (Expense) -> Unit, onDelete: (Expense) -> Unit) {
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Rent") }
    var error by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Expense?>(null) }
    val categories = listOf("Rent", "Electricity", "Staff Salary", "Transport", "Other")
    val start = java.util.Calendar.getInstance().apply { set(java.util.Calendar.DAY_OF_MONTH,1); set(java.util.Calendar.HOUR_OF_DAY,0); set(java.util.Calendar.MINUTE,0); set(java.util.Calendar.SECOND,0); set(java.util.Calendar.MILLISECOND,0) }.timeInMillis
    val monthExpenses = expenses.filter { it.createdAt >= start }
    val monthSales = sales.filter { it.createdAt >= start }
    val gross = monthSales.flatMap { it.items }.filter { it.purchasePrice != null }.sumOf { (it.unitPrice - (it.purchasePrice ?: 0.0)) * it.quantity }
    val net = gross - monthExpenses.sumOf { it.amount }
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") }
            Text("Expense Manager", color = Navy, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Navy)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp)) {
                        Text("This month's expenses", color = Color.White.copy(alpha=.8f))
                        Text("₹ " + money(monthExpenses.sumOf { it.amount }), color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        HorizontalDivider(color = Color.White.copy(alpha=.2f))
                        Text("Estimated net profit", color = Color.White.copy(alpha=.8f))
                        Text("₹ " + money(net), color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                        Text("Estimate uses saved product costs minus recorded expenses. Taxes and other unrecorded costs are excluded.", color = Color.White.copy(alpha=.75f), fontSize = 10.sp)
                        if (monthSales.any { sale -> sale.items.any { it.purchasePrice == null } }) Text("Some sold items have no saved purchase cost; profit may be understated.", color = Color.White, fontSize = 11.sp)
                    }
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Add shop expense", color = Navy, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Box {
                            OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) { Text(category); Spacer(Modifier.weight(1f)); Icon(Icons.Default.ArrowDropDown, null) }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) { categories.forEach { c -> DropdownMenuItem(text = { Text(c) }, onClick = { category = c; menu = false }) } }
                        }
                        OutlinedTextField(amount, { amount = it.filter { c -> c.isDigit() || c == '.' }; error = null }, label = { Text("Amount (₹) *") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(note, { note = it }, label = { Text("Note (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Button(onClick = { val v = amount.toDoubleOrNull(); if (v == null || v <= 0) error = "Enter a valid amount." else { onAdd(Expense(System.currentTimeMillis(), category, v, note.trim())); amount = ""; note = ""; error = null } }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Save Expense") }
                    }
                }
            }
            item { Text("This month's expense history", color = Navy, fontWeight = FontWeight.Bold, fontSize = 17.sp) }
            if (monthExpenses.isEmpty()) item { Text("No expenses recorded this month.", color = Color.Gray) }
            itemsIndexed(monthExpenses) { _, e ->
                Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(e.category, color = Navy, fontWeight = FontWeight.Bold)
                            if (e.note.isNotBlank()) Text(e.note, color = Color.Gray, fontSize = 12.sp)
                            Text(SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(e.createdAt)), color = Color.Gray, fontSize = 11.sp)
                        }
                        Text("₹ " + money(e.amount), color = Navy, fontWeight = FontWeight.Bold)
                        IconButton(onClick = { deleting = e }) { Icon(Icons.Default.DeleteOutline, "Delete", tint = Color(0xFFD32F2F)) }
                    }
                }
            }
        }
    }
    deleting?.let { e -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete expense?") }, text = { Text("Delete " + e.category + " expense of ₹" + money(e.amount) + "?") }, confirmButton = { Button(onClick = { onDelete(e); deleting = null }) { Text("Delete") } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }) }
}

@Composable
private fun CustomersUdharScreen(
    customers: List<Customer>,
    sales: List<Sale>,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    onSaveCustomers: () -> Unit,
    onAddCustomer: (Customer) -> Unit,
    onUpdateBalance: (Int, Double) -> Unit,
    transactions: List<CustomerTransaction>,
    onAddTransaction: (CustomerTransaction) -> Unit,
    onUpdateCustomer: (Customer, Customer) -> Unit,
    onDeleteCustomer: (Customer) -> Unit,
    onUpdateTransaction: (CustomerTransaction, CustomerTransaction) -> Unit,
    onDeleteTransaction: (CustomerTransaction) -> Unit
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var actionIndex by remember { mutableIntStateOf(-1) }
    var actionType by remember { mutableStateOf("credit") }
    var amountText by remember { mutableStateOf("") }
    var historyCustomer by remember { mutableStateOf<Customer?>(null) }
    var ledgerCustomer by remember { mutableStateOf<Customer?>(null) }
    var editingCustomer by remember { mutableStateOf<Customer?>(null) }
    var deletingCustomer by remember { mutableStateOf<Customer?>(null) }
    var editingTransaction by remember { mutableStateOf<CustomerTransaction?>(null) }
    var deletingTransaction by remember { mutableStateOf<CustomerTransaction?>(null) }
    val context = LocalContext.current
    val totalUdhar = customers.sumOf { it.balance }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back")
            }
            Column {
                Text("Customers & Udhar", color = Navy, fontSize = 21.sp,
                    fontWeight = FontWeight.Bold)
                Text("${customers.size} customers", color = Color.Gray, fontSize = 12.sp)
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
            colors = CardDefaults.cardColors(containerColor = Navy),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(Modifier.padding(18.dp)) {
                Text("Total Outstanding Udhar", color = Color.White.copy(alpha = .8f))
                Text(
                    "₹ ${String.format(Locale.ROOT, "%.2f", totalUdhar)}",
                    color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold
                )
            }
        }
        Button(
            onClick = { showAddDialog = true },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            Icon(Icons.Default.PersonAdd, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Add Customer")
        }
        OutlinedButton(onClick = { shareAllCustomersCsv(context, customers, transactions) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            Icon(Icons.Default.TableChart, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Export Customers & Ledger (Excel)")
        }
        if (customers.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Default.People, contentDescription = null,
                    tint = Blue, modifier = Modifier.size(44.dp))
                Spacer(Modifier.height(8.dp))
                Text("No customers yet", fontWeight = FontWeight.Bold, color = Navy)
                Text("Add a customer to start tracking Udhar.", color = Color.Gray,
                    fontSize = 13.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(customers) { index, customer ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(customer.name, color = Navy, fontWeight = FontWeight.Bold)
                                    if (customer.phone.isNotBlank()) {
                                        Text(customer.phone, color = Color.Gray, fontSize = 12.sp)
                                    }
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("Balance", color = Color.Gray, fontSize = 11.sp)
                                    Text(
                                        "₹ ${String.format(Locale.ROOT, "%.2f", customer.balance)}",
                                        color = if (customer.balance > 0) Color(0xFFD32F2F)
                                            else Color(0xFF218838),
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { ledgerCustomer = customer },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.ReceiptLong, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Udhar & Payment History")
                            }
                            OutlinedButton(
                                onClick = { historyCustomer = customer },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.History, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("View Purchase History")
                            }
                            if (customer.balance > 0) {
                                Spacer(Modifier.height(4.dp))
                                OutlinedButton(
                                    onClick = { openWhatsAppUdharReminder(context, customer) },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = customer.phone.filter(Char::isDigit).length in 10..12
                                ) {
                                    Icon(Icons.Default.Message, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("WhatsApp Payment Reminder")
                                }
                                if (customer.phone.isBlank()) {
                                    Text("Add a mobile number to send a WhatsApp reminder.", color = Color.Gray, fontSize = 11.sp)
                                }
                            }
                            OutlinedButton(onClick = { shareCustomerLedgerPdf(context, customer, transactions) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.PictureAsPdf, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Export Customer Statement (PDF)")
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { editingCustomer = customer }, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.Edit, null); Spacer(Modifier.width(4.dp)); Text("Edit")
                                }
                                OutlinedButton(onClick = { deletingCustomer = customer }, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.Delete, null); Spacer(Modifier.width(4.dp)); Text("Delete")
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        actionIndex = index
                                        actionType = "credit"
                                        amountText = ""
                                    },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Add Udhar") }
                                Button(
                                    onClick = {
                                        actionIndex = index
                                        actionType = "payment"
                                        amountText = ""
                                    },
                                    modifier = Modifier.weight(1f),
                                    enabled = customer.balance > 0
                                ) { Text("Receive Payment") }
                            }
                        }
                    }
                }
            }
        }
    }

    if (ledgerCustomer != null) {
        val customer = ledgerCustomer!!
        val entries = transactions.filter { t ->
            if (customer.phone.isNotBlank()) t.customerPhone == customer.phone
            else t.customerName.equals(customer.name, ignoreCase = true)
        }.sortedByDescending { it.createdAt }
        AlertDialog(
            onDismissRequest = { ledgerCustomer = null },
            title = { Text("${customer.name} • Udhar History") },
            text = {
                Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Current pending: ₹${money(customer.balance)}", color = Navy, fontWeight = FontWeight.Bold)
                    if (entries.isEmpty()) {
                        Text("No transaction history recorded yet. Existing balances are preserved; older entries were not stored.", color = Color.Gray)
                    } else entries.forEach { entry ->
                        Card(colors = CardDefaults.cardColors(containerColor = Bg)) {
                            Column(Modifier.fillMaxWidth().padding(10.dp)) {
                                Text(entry.type, color = if (entry.type == "Udhar") Color(0xFFD32F2F) else Teal, fontWeight = FontWeight.Bold)
                                Text("₹${money(entry.amount)}", color = Navy, fontWeight = FontWeight.SemiBold)
                                Text(SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(entry.createdAt)), color = Color.Gray, fontSize = 12.sp)
                                if (entry.note.isNotBlank()) Text(entry.note, color = Color.Gray, fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { editingTransaction = entry }) { Text("Edit") }
                                    TextButton(onClick = { deletingTransaction = entry }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { ledgerCustomer = null }) { Text("Close") } }
        )
    }

    if (historyCustomer != null) {
        val customer = historyCustomer!!
        val customerSales = sales.filter { sale ->
            if (customer.phone.isNotBlank()) sale.customerPhone == customer.phone
            else sale.customerName.equals(customer.name, ignoreCase = true)
        }
        val spent = customerSales.sumOf { it.total }
        AlertDialog(
            onDismissRequest = { historyCustomer = null },
            title = { Text("${customer.name} • Purchase History") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("${customerSales.size} bills  •  Total spent: ₹${String.format(Locale.ROOT, "%.2f", spent)}",
                        color = Navy, fontWeight = FontWeight.Bold)
                    if (customerSales.isEmpty()) {
                        Text("No purchases found for this customer yet.", color = Color.Gray)
                    } else {
                        customerSales.forEach { sale ->
                            Card(colors = CardDefaults.cardColors(containerColor = Bg)) {
                                Column(Modifier.fillMaxWidth().padding(10.dp)) {
                                    Text(SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(sale.createdAt)),
                                        color = Color.Gray, fontSize = 12.sp)
                                    sale.items.forEach { item ->
                                        Text("${item.productName} × ${item.quantity}", color = Navy, fontSize = 13.sp)
                                    }
                                    Text("₹${String.format(Locale.ROOT, "%.2f", sale.total)}",
                                        color = Navy, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { historyCustomer = null }) { Text("Close") }
            }
        )
    }

    if (editingCustomer != null) {
        val original = editingCustomer!!
        var name by remember(original) { mutableStateOf(original.name) }
        var phone by remember(original) { mutableStateOf(original.phone) }
        AlertDialog(onDismissRequest = { editingCustomer = null }, title = { Text("Edit Customer") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Customer name") }, singleLine = true)
                OutlinedTextField(phone, { phone = it.filter(Char::isDigit).take(10) }, label = { Text("Mobile number") }, singleLine = true)
            } },
            confirmButton = { Button(onClick = {
                if (name.isNotBlank()) { onUpdateCustomer(original, original.copy(name = name.trim(), phone = phone)); editingCustomer = null }
            }, enabled = name.isNotBlank()) { Text("Save Changes") } },
            dismissButton = { TextButton(onClick = { editingCustomer = null }) { Text("Cancel") } })
    }
    if (deletingCustomer != null) {
        val customer = deletingCustomer!!
        AlertDialog(onDismissRequest = { deletingCustomer = null }, title = { Text("Delete customer?") },
            text = { Text("This removes the customer and their Udhar/Payment ledger entries. Sales and bills are not deleted.") },
            confirmButton = { TextButton(onClick = { onDeleteCustomer(customer); deletingCustomer = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deletingCustomer = null }) { Text("Cancel") } })
    }
    if (editingTransaction != null) {
        val original = editingTransaction!!
        var type by remember(original) { mutableStateOf(original.type) }
        var amount by remember(original) { mutableStateOf(original.amount.toString()) }
        var note by remember(original) { mutableStateOf(original.note) }
        AlertDialog(onDismissRequest = { editingTransaction = null }, title = { Text("Edit ledger entry") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = type == "Udhar", onClick = { type = "Udhar" }, label = { Text("Udhar") })
                    FilterChip(selected = type == "Payment", onClick = { type = "Payment" }, label = { Text("Payment") })
                }
                OutlinedTextField(amount, { amount = it.filter { ch -> ch.isDigit() || ch == '.' } }, label = { Text("Amount (₹)") }, singleLine = true)
                OutlinedTextField(note, { note = it }, label = { Text("Note (optional)") }, singleLine = true)
            } },
            confirmButton = { Button(onClick = {
                val value = amount.toDoubleOrNull()
                if (value != null && value > 0.0) { onUpdateTransaction(original, original.copy(type = type, amount = value, note = note.trim())); editingTransaction = null }
            }, enabled = (amount.toDoubleOrNull() ?: 0.0) > 0.0) { Text("Save Changes") } },
            dismissButton = { TextButton(onClick = { editingTransaction = null }) { Text("Cancel") } })
    }
    if (deletingTransaction != null) {
        val entry = deletingTransaction!!
        AlertDialog(onDismissRequest = { deletingTransaction = null }, title = { Text("Delete ledger entry?") },
            text = { Text("The customer balance will be adjusted by this entry's amount.") },
            confirmButton = { TextButton(onClick = { onDeleteTransaction(entry); deletingTransaction = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deletingTransaction = null }) { Text("Cancel") } })
    }

    if (showAddDialog) {
        var name by remember { mutableStateOf("") }
        var phone by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("Add Customer") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name, onValueChange = { name = it },
                        label = { Text("Customer name") }, singleLine = true
                    )
                    OutlinedTextField(
                        value = phone, onValueChange = { phone = it.filter(Char::isDigit).take(10) },
                        label = { Text("Mobile number (optional)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onAddCustomer(Customer(name.trim(), phone, 0.0))
                        showAddDialog = false
                    },
                    enabled = name.isNotBlank()
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (actionIndex in customers.indices) {
        val customer = customers[actionIndex]
        AlertDialog(
            onDismissRequest = { actionIndex = -1 },
            title = { Text(if (actionType == "credit") "Add Udhar" else "Receive Payment") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(customer.name)
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { amountText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("Amount (₹)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true
                    )
                    if (actionType == "payment") {
                        Text("Outstanding: ₹ ${String.format(Locale.ROOT, "%.2f", customer.balance)}",
                            color = Color.Gray, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val amount = amountText.toDoubleOrNull() ?: 0.0
                        if (amount > 0.0) {
                            val appliedAmount = if (actionType == "credit") amount else amount.coerceAtMost(customer.balance)
                            if (appliedAmount > 0.0) {
                                val updated = if (actionType == "credit")
                                    customer.balance + appliedAmount
                                else (customer.balance - appliedAmount).coerceAtLeast(0.0)
                                onUpdateBalance(actionIndex, updated)
                                val now = System.currentTimeMillis()
                                onAddTransaction(CustomerTransaction(
                                    id = now, createdAt = now, customerName = customer.name,
                                    customerPhone = customer.phone,
                                    type = if (actionType == "credit") "Udhar" else "Payment",
                                    amount = appliedAmount
                                ))
                            }
                            actionIndex = -1
                        }
                    },
                    enabled = (amountText.toDoubleOrNull() ?: 0.0) > 0.0
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { actionIndex = -1 }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun HomeScreen(
    products: List<Product>,
    sales: List<Sale>,
    modifier: Modifier = Modifier,
    onAddProduct: () -> Unit,
    onViewProducts: () -> Unit
) {
    val lowStockProducts = products.filter { it.stock <= 5 }.sortedBy { it.stock }
    val lowStock = lowStockProducts.size
    val todayStart = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    val tomorrowStart = todayStart + TimeUnit.DAYS.toMillis(1)
    val weekStart = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
        val daysSinceMonday = (get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7
        add(java.util.Calendar.DAY_OF_YEAR, -daysSinceMonday)
    }.timeInMillis
    val weekSales = sales.filter { it.createdAt >= weekStart && it.createdAt < tomorrowStart }
    val weekRevenue = weekSales.sumOf { it.total }
    val weekBillCount = weekSales.size
    val weekItemsCount = weekSales.sumOf { sale -> sale.items.sumOf { it.quantity } }
    val monthStart = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.DAY_OF_MONTH, 1)
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    val monthSales = sales.filter { it.createdAt >= monthStart && it.createdAt < tomorrowStart }
    val monthRevenue = monthSales.sumOf { it.total }
    val monthBillCount = monthSales.size
    val monthItemsCount = monthSales.sumOf { sale -> sale.items.sumOf { it.quantity } }
    val monthKnownCostItems = monthSales.flatMap { it.items }.filter { it.purchasePrice != null }
    val monthEstimatedGrossProfit = monthKnownCostItems.sumOf {
        (it.unitPrice - (it.purchasePrice ?: 0.0)) * it.quantity
    }
    val monthHasMissingCost = monthSales.any { sale -> sale.items.any { it.purchasePrice == null } }
    val todaySales = sales.filter { it.createdAt >= todayStart && it.createdAt < tomorrowStart }
    val todayRevenue = todaySales.sumOf { it.total }
    val todayCash = todaySales.filter { it.paymentMethod == "Cash" }.sumOf { it.total }
    val todayUpi = todaySales.filter { it.paymentMethod == "UPI" }.sumOf { it.total }
    val todayBillCount = todaySales.size
    val todayItemsCount = todaySales.sumOf { sale -> sale.items.sumOf { it.quantity } }
    val knownCostItems = todaySales.flatMap { it.items }.filter { it.purchasePrice != null }
    val estimatedGrossProfit = knownCostItems.sumOf {
        (it.unitPrice - (it.purchasePrice ?: 0.0)) * it.quantity
    }
    val hasMissingCost = todaySales.any { sale -> sale.items.any { it.purchasePrice == null } }
    val expiryProducts = products.mapNotNull { product ->
        daysUntilExpiry(product.expiryDate)?.let { days -> product to days }
    }.filter { (_, days) -> days <= 7 }
        .sortedBy { it.second }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        "SMART DUKAAN",
                        color = Navy,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        "Your business, simplified",
                        color = Color.Gray,
                        fontSize = 13.sp
                    )
                }
                Icon(Icons.Default.Storefront, "Shop", tint = Navy)
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = Navy),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(Modifier.padding(22.dp)) {
                    Text("Today's Sales", color = Color.White.copy(alpha = .8f))
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "₹ ${money(todayRevenue)}",
                        color = Color.White,
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "$todayBillCount bill(s) • $todayItemsCount item(s) sold today",
                        color = Color.White.copy(alpha = .8f)
                    )
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(color = Color.White.copy(alpha = .2f))
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Estimated gross profit", color = Color.White.copy(alpha = .8f), fontSize = 12.sp)
                            Text("₹ ${money(estimatedGrossProfit)}", color = Color.White,
                                fontSize = 21.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Today's report", color = Color.White.copy(alpha = .8f), fontSize = 12.sp)
                            Text(if (todaySales.isEmpty()) "No sales yet" else "Updated live",
                                color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = Color.White.copy(alpha = .2f))
                    Spacer(Modifier.height(8.dp))
                    Text("Payment breakdown", color = Color.White.copy(alpha = .85f),
                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text("Cash: ₹ ${money(todayCash)}    •    UPI: ₹ ${money(todayUpi)}",
                        color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    if (hasMissingCost) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Profit includes only bills with saved purchase costs. Older bills may be excluded.",
                            color = Color.White.copy(alpha = .75f), fontSize = 10.sp
                        )
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                    Text("This Week's Sales", color = Navy, fontSize = 17.sp,
                        fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("₹ ${money(weekRevenue)}", color = Navy, fontSize = 27.sp,
                        fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text("$weekBillCount bill(s) • $weekItemsCount item(s) sold",
                        color = Color.Gray, fontSize = 13.sp)
                    Text("Week starts Monday • Updated live",
                        color = Color.Gray, fontSize = 11.sp)
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                    Text("This Month's Sales", color = Navy, fontSize = 17.sp,
                        fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("₹ ${money(monthRevenue)}", color = Navy, fontSize = 27.sp,
                        fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text("$monthBillCount bill(s) • $monthItemsCount item(s) sold",
                        color = Color.Gray, fontSize = 13.sp)
                    Text("Estimated gross profit: ₹ ${money(monthEstimatedGrossProfit)}",
                        color = Navy, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    if (monthHasMissingCost) {
                        Text("Profit excludes items with missing purchase costs.",
                            color = Color.Gray, fontSize = 11.sp)
                    }
                    Text("Month to date • Updated live",
                        color = Color.Gray, fontSize = 11.sp)
                }
            }
        }

        item {
            Text(
                "Business Overview",
                color = Navy,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard("Orders", sales.size.toString(), Icons.Default.ShoppingBag,
                    Modifier.weight(1f))
                StatCard("Products", products.size.toString(),
                    Icons.Default.Inventory2, Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard("Customers", "0", Icons.Default.People,
                    Modifier.weight(1f))
                StatCard("Low Stock", lowStock.toString(),
                    Icons.Default.Warning, Modifier.weight(1f))
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (lowStockProducts.isEmpty()) Color(0xFFE8F5E9) else Color(0xFFFFF3E0)
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (lowStockProducts.isEmpty()) Icons.Default.CheckCircle else Icons.Default.Warning,
                            contentDescription = null,
                            tint = if (lowStockProducts.isEmpty()) Color(0xFF218838) else Color(0xFFE07B00)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (lowStockProducts.isEmpty()) "Stock Levels Healthy" else "Low Stock Alert",
                            color = Navy,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    if (lowStockProducts.isEmpty()) {
                        Text("No products need restocking right now.", color = Color.Gray, fontSize = 13.sp)
                    } else {
                        Text("$lowStock product(s) have 5 or fewer units remaining.", color = Color.Gray, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        lowStockProducts.take(5).forEach { product ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(product.name, color = Navy, fontWeight = FontWeight.Medium)
                                Text(
                                    if (product.stock == 0) "Out of stock" else "${product.stock} left",
                                    color = if (product.stock == 0) Color(0xFFD32F2F) else Color(0xFFE07B00),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        if (lowStockProducts.size > 5) {
                            Text("And ${lowStockProducts.size - 5} more…", color = Color.Gray, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (expiryProducts.isEmpty()) Color(0xFFE8F5E9) else Color(0xFFFFEBEE)
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Event, contentDescription = null,
                            tint = if (expiryProducts.isEmpty()) Color(0xFF218838) else Color(0xFFD32F2F))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (expiryProducts.isEmpty()) "Expiry Dates Healthy" else "Expiry Date Alerts",
                            color = Navy, fontWeight = FontWeight.Bold, fontSize = 16.sp
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    if (expiryProducts.isEmpty()) {
                        Text("No products are expired or expiring in the next 7 days.",
                            color = Color.Gray, fontSize = 13.sp)
                    } else {
                        expiryProducts.take(5).forEach { (product, days) ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(product.name, color = Navy, fontWeight = FontWeight.Medium)
                                Text(
                                    when {
                                        days < 0 -> "Expired"
                                        days == 0L -> "Expires today"
                                        else -> "In $days day(s)"
                                    },
                                    color = Color(0xFFD32F2F), fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        if (expiryProducts.size > 5) {
                            Text("And ${expiryProducts.size - 5} more…",
                                color = Color.Gray, fontSize = 12.sp)
                        }
                    }
                    Text("Add expiry dates while adding or editing products.",
                        color = Color.Gray, fontSize = 12.sp)
                }
            }
        }

        item {
            Text(
                "Quick Actions",
                color = Navy,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionCard("Add Product", Icons.Default.AddBox,
                    Modifier.weight(1f), onAddProduct)
                ActionCard("View Products", Icons.Default.Inventory2,
                    Modifier.weight(1f), onViewProducts)
            }
        }

        item {
            Text(
                "Recent Orders",
                color = Navy,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(10.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Default.ShoppingBag,
                        null,
                        tint = Blue,
                        modifier = Modifier.size(36.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("No orders yet", fontWeight = FontWeight.Bold)
                    Text(
                        "Your new customer orders will appear here.",
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun ProductsScreen(
    products: List<Product>,
    modifier: Modifier = Modifier,
    onAddProduct: () -> Unit,
    onEdit: (Int) -> Unit,
    onDelete: (Int) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val filteredProducts = products.mapIndexed { index, product ->
        index to product
    }.filter { (_, product) ->
        product.name.contains(searchQuery.trim(), ignoreCase = true) ||
            product.category.contains(searchQuery.trim(), ignoreCase = true)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                "Products",
                color = Navy,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                "${products.size} products in your shop",
                color = Color.Gray,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search by product or category") },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = "Search")
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = onAddProduct,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(8.dp))
                Text("Add Product")
            }
        }

        if (products.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = Color.White
                    )
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Default.Inventory2,
                            null,
                            tint = Blue,
                            modifier = Modifier.size(42.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "No products added yet",
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Tap Add Product to add your first item.",
                            color = Color.Gray,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        } else if (filteredProducts.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color.White)
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Default.SearchOff, null, tint = Blue,
                            modifier = Modifier.size(36.dp))
                        Spacer(Modifier.height(8.dp))
                        Text("No matching products", fontWeight = FontWeight.Bold)
                        Text("Try another product name or category.",
                            color = Color.Gray, fontSize = 13.sp)
                    }
                }
            }
        } else {
            itemsIndexed(filteredProducts) { _, result ->
                val index = result.first
                val product = result.second
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = Color.White
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    product.name,
                                    color = Navy,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Text(
                                    product.category.ifBlank { "General" },
                                    color = Color.Gray,
                                    fontSize = 12.sp
                                )
                                Text(
                                    "Stock: ${product.stock}",
                                    color = if (product.stock <= 5)
                                        Color(0xFFD97706) else Color.Gray,
                                    fontSize = 12.sp
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    "₹${money(product.sellingPrice)}",
                                    color = Navy,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    "Buy ₹${money(product.purchasePrice)}",
                                    color = Color.Gray,
                                    fontSize = 11.sp
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = Bg)
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(onClick = { onEdit(index) }) {
                                Icon(
                                    Icons.Default.Edit,
                                    null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Edit")
                            }
                            TextButton(onClick = { onDelete(index) }) {
                                Icon(
                                    Icons.Default.Delete,
                                    null,
                                    tint = Color(0xFFD32F2F),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    "Delete",
                                    color = Color(0xFFD32F2F)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BillingScreen(
    products: List<Product>,
    sales: List<Sale>,
    customers: List<Customer>,
    modifier: Modifier = Modifier,
    onScanBarcode: ((String) -> Unit, (String) -> Unit) -> Unit,
    onSaveSale: (Sale) -> Unit
) {
    val context = LocalContext.current
    val quantities = remember { mutableStateMapOf<Int, Int>() }
    val selectedItems = quantities.filter { (index, quantity) ->
        index in products.indices && quantity > 0
    }
    val total = selectedItems.entries.sumOf { (index, quantity) ->
        products[index].sellingPrice * quantity
    }
    var scanMessage by remember { mutableStateOf<String?>(null) }
    var customerName by remember { mutableStateOf("") }
    var customerPhone by remember { mutableStateOf("") }
    var paymentMethod by remember { mutableStateOf("Cash") }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Sales & Billing", color = Navy, fontSize = 24.sp,
                fontWeight = FontWeight.Bold)
            Text("Select products and quantities to create a bill.",
                color = Color.Gray, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    scanMessage = "Opening scanner…"
                    onScanBarcode(
                        { value ->
                            val scannedCode = value.filter { it.isLetterOrDigit() }
                            val index = products.indexOfFirst { product ->
                                product.barcode.filter { it.isLetterOrDigit() }.equals(scannedCode, ignoreCase = true)
                            }
                            if (index < 0) {
                                scanMessage = "No product found for barcode: $value"
                            } else if ((quantities[index] ?: 0) >= products[index].stock) {
                                scanMessage = "No more stock available for ${products[index].name}."
                            } else {
                                quantities[index] = (quantities[index] ?: 0) + 1
                                scanMessage = "Added ${products[index].name} to bill."
                            }
                        },
                        { message -> scanMessage = message }
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Scan Product Barcode")
            }
            scanMessage?.let { Text(it, color = Blue, fontSize = 12.sp) }
        }

        if (products.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Text("Add products first from the Products tab.",
                        modifier = Modifier.padding(20.dp), color = Color.Gray)
                }
            }
        } else {
            item {
                Text("Choose Products", color = Navy, fontWeight = FontWeight.Bold,
                    fontSize = 17.sp)
            }
            itemsIndexed(products) { index, product ->
                Card(colors = CardDefaults.cardColors(containerColor = Color.White),
                    shape = RoundedCornerShape(14.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(product.name, color = Navy, fontWeight = FontWeight.Bold)
                            Text("₹${money(product.sellingPrice)}  •  Stock: ${product.stock}",
                                color = Color.Gray, fontSize = 12.sp)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    val next = (quantities[index] ?: 0) - 1
                                    if (next <= 0) quantities.remove(index)
                                    else quantities[index] = next
                                },
                                enabled = (quantities[index] ?: 0) > 0
                            ) { Icon(Icons.Default.Remove, "Decrease quantity") }
                            Text((quantities[index] ?: 0).toString(),
                                fontWeight = FontWeight.Bold)
                            IconButton(
                                onClick = { quantities[index] = (quantities[index] ?: 0) + 1 },
                                enabled = product.stock > (quantities[index] ?: 0)
                            ) { Icon(Icons.Default.Add, "Increase quantity") }
                        }
                    }
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFEAF1FC)),
                    shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("Bill Total", color = Navy, fontWeight = FontWeight.Bold)
                        Text("Payment Method", color = Navy, fontWeight = FontWeight.SemiBold)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            listOf("Cash", "UPI").forEach { method ->
                                OutlinedButton(
                                    onClick = { paymentMethod = method },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (paymentMethod == method) SoftBlue else Color.Transparent,
                                        contentColor = Navy
                                    )
                                ) {
                                    Text(if (paymentMethod == method) "✓ $method" else method)
                                }
                            }
                        }
                        if (customers.isNotEmpty()) {
                            var showCustomerMenu by remember { mutableStateOf(false) }
                            Box(Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { showCustomerMenu = true },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Person, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Select saved customer")
                                }
                                DropdownMenu(
                                    expanded = showCustomerMenu,
                                    onDismissRequest = { showCustomerMenu = false }
                                ) {
                                    customers.forEach { customer ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    if (customer.phone.isBlank()) customer.name
                                                    else "${customer.name} • ${customer.phone}"
                                                )
                                            },
                                            onClick = {
                                                customerName = customer.name
                                                customerPhone = customer.phone
                                                showCustomerMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        OutlinedTextField(
                            value = customerName,
                            onValueChange = { customerName = it },
                            label = { Text("Customer name (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = customerPhone,
                            onValueChange = { customerPhone = it.filter { ch -> ch.isDigit() || ch == '+' }.take(15) },
                            label = { Text("Customer phone (optional)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("₹${money(total)}", color = Navy, fontSize = 28.sp,
                            fontWeight = FontWeight.ExtraBold)
                        Button(
                            onClick = {
                                val items = selectedItems.map { (index, quantity) ->
                                    SaleItem(products[index].name, quantity,
                                        products[index].sellingPrice,
                                        products[index].purchasePrice)
                                }
                                if (items.isNotEmpty()) {
                                    onSaveSale(Sale(System.currentTimeMillis(), items, total, customerName.trim(), customerPhone.trim(), paymentMethod))
                                    quantities.clear()
                                    customerName = ""
                                    customerPhone = ""
                                    paymentMethod = "Cash"
                                }
                            },
                            enabled = selectedItems.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.ReceiptLong, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Save Bill")
                        }
                    }
                }
            }
        }

        item {
            Text("Recent Bills", color = Navy, fontWeight = FontWeight.Bold,
                fontSize = 18.sp)
        }
        if (sales.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Text("No bills yet. Your saved sales will appear here.",
                        modifier = Modifier.padding(18.dp), color = Color.Gray)
                }
            }
        } else {
            itemsIndexed(sales) { _, sale ->
                Card(colors = CardDefaults.cardColors(containerColor = Color.White),
                    shape = RoundedCornerShape(14.dp)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Text("Bill • ${sale.items.sumOf { it.quantity }} items",
                            color = Navy, fontWeight = FontWeight.Bold)
                        sale.items.forEach { item ->
                            Text("${item.productName} × ${item.quantity}  —  ₹${money(item.unitPrice * item.quantity)}",
                                color = Color.Gray, fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("Total: ₹${money(sale.total)}", color = Navy,
                            fontWeight = FontWeight.Bold)
                        Text("Paid by: ${sale.paymentMethod}", color = Teal, fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { shareSaleInvoice(context, sale) },
                            modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Share, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Share PDF Invoice")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProductDialog(
    initialProduct: Product? = null,
    onScanBarcode: ((String) -> Unit, (String) -> Unit) -> Unit,
    onDismiss: () -> Unit,
    onSave: (Product) -> Unit
) {
    var name by remember(initialProduct) {
        mutableStateOf(initialProduct?.name ?: "")
    }
    var category by remember(initialProduct) {
        mutableStateOf(initialProduct?.category ?: "")
    }
    var purchasePrice by remember(initialProduct) {
        mutableStateOf(
            initialProduct?.purchasePrice?.toString() ?: ""
        )
    }
    var sellingPrice by remember(initialProduct) {
        mutableStateOf(
            initialProduct?.sellingPrice?.toString() ?: ""
        )
    }
    var stock by remember(initialProduct) {
        mutableStateOf(initialProduct?.stock?.toString() ?: "")
    }
    var expiryDate by remember(initialProduct) {
        mutableStateOf(initialProduct?.expiryDate ?: "")
    }
    var barcode by remember(initialProduct) {
        mutableStateOf(initialProduct?.barcode ?: "")
    }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (initialProduct == null) "Add New Product"
                else "Edit Product",
                color = Navy,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    name,
                    { name = it },
                    label = { Text("Product name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    category,
                    { category = it },
                    label = { Text("Category") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    purchasePrice,
                    { purchasePrice = it },
                    label = { Text("Purchase price (₹) *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    sellingPrice,
                    { sellingPrice = it },
                    label = { Text("Selling price (₹) *") },
                    singleLine = true,
                    keyboardOptions =

                        KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    stock,
                    { stock = it },
                    label = { Text("Stock quantity *") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    expiryDate,
                    { expiryDate = it },
                    label = { Text("Expiry date (DD/MM/YYYY)") },
                    placeholder = { Text("Optional") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = barcode,
                    onValueChange = { newValue -> barcode = newValue },
                    label = { Text("Barcode (optional)") },
                    placeholder = { Text("Enter or scan barcode") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        onScanBarcode(
                            { scannedValue -> barcode = scannedValue },
                            { message -> error = message }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Scan barcode")
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val buy = purchasePrice.toDoubleOrNull()
                val sell = sellingPrice.toDoubleOrNull()
                val quantity = stock.toIntOrNull()
                error = when {
                    name.isBlank() -> "Enter the product name."
                    buy == null || buy < 0 -> "Enter a valid purchase price."
                    sell == null || sell < 0 -> "Enter a valid selling price."
                    quantity == null || quantity < 0 -> "Enter a valid stock quantity."
                    expiryDate.isNotBlank() && daysUntilExpiry(expiryDate) == null ->
                        "Enter a valid expiry date as DD/MM/YYYY."
                    else -> null
                }
                if (error == null) {
                    onSave(Product(name.trim(), category.trim(), buy!!, sell!!, quantity!!, expiryDate.trim(), barcode.trim()))
                }
            }) {
                Text(if (initialProduct == null) "Save Product" else "Update Product")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}


private fun shareAllCustomersCsv(context: Context, customers: List<Customer>, transactions: List<CustomerTransaction>) {
    fun quote(value: String) = "\"" + value.replace("\"", "\"\"") + "\""
    val rows = mutableListOf(listOf("Customer", "Phone", "Current Balance (INR)", "Date", "Type", "Amount (INR)", "Note"))
    customers.forEach { customer ->
        val ledger = transactions.filter { t -> if (customer.phone.isNotBlank()) t.customerPhone == customer.phone else t.customerName.equals(customer.name, ignoreCase = true) }
        if (ledger.isEmpty()) rows.add(listOf(customer.name, customer.phone, money(customer.balance), "", "", "", ""))
        else ledger.sortedBy { it.createdAt }.forEach { t ->
            rows.add(listOf(customer.name, customer.phone, money(customer.balance),
                SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault()).format(Date(t.createdAt)), t.type, money(t.amount), t.note))
        }
    }
    val content = "\uFEFF" + rows.joinToString("\r\n") { row -> row.joinToString(",") { quote(it) } }
    try {
        val folder = File(context.cacheDir, "customer_statements").apply { mkdirs() }
        val file = File(folder, "SmartDukaan_Customers_${System.currentTimeMillis()}.csv")
        file.writeText(content, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply { type = "text/csv"; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, "Smart Dukaan - Customer Ledger Report"); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        context.startActivity(Intent.createChooser(send, "Export customer report"))
    } catch (error: Exception) {
        android.widget.Toast.makeText(context, "Could not export customers: ${error.localizedMessage ?: "Please try again."}", android.widget.Toast.LENGTH_LONG).show()
    }
}

private fun shareCustomerLedgerPdf(context: Context, customer: Customer, transactions: List<CustomerTransaction>) {
    try {
        val entries = transactions.filter { t -> if (customer.phone.isNotBlank()) t.customerPhone == customer.phone else t.customerName.equals(customer.name, ignoreCase = true) }.sortedBy { it.createdAt }
        val document = PdfDocument()
        val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val canvas = page.canvas
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK }
        var y = 48f
        fun line(value: String, size: Float = 12f, bold: Boolean = false) {
            paint.textSize = size
            paint.typeface = if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
            canvas.drawText(value.take(88), 40f, y, paint)
            y += size + 12f
        }
        line("SMART DUKAAN - CUSTOMER STATEMENT", 17f, true)
        line("Customer: ${customer.name}", 13f, true)
        line("Phone: ${customer.phone.ifBlank { "Not provided" }}")
        line("Current pending balance: Rs. ${money(customer.balance)}", 13f, true)
        line("Generated: ${SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date())}")
        y += 8f; line("TRANSACTION HISTORY", 13f, true)
        if (entries.isEmpty()) line("No recorded Udhar or Payment transactions.")
        entries.forEach { entry ->
            if (y < 780f) {
                line("${SimpleDateFormat("dd MMM yyyy hh:mm a", Locale.getDefault()).format(Date(entry.createdAt))} | ${entry.type} | Rs. ${money(entry.amount)}", 10f)
                if (entry.note.isNotBlank() && y < 780f) line("Note: ${entry.note}", 9f)
            }
        }
        document.finishPage(page)
        val folder = File(context.cacheDir, "customer_statements").apply { mkdirs() }
        val safe = customer.name.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(folder, "Customer_Statement_${safe}_${System.currentTimeMillis()}.pdf")
        file.outputStream().use { document.writeTo(it) }
        document.close()
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply { type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, "Customer statement - ${customer.name}"); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        context.startActivity(Intent.createChooser(send, "Share customer statement"))
    } catch (error: Exception) {
        android.widget.Toast.makeText(context, "Could not create statement: ${error.localizedMessage ?: "Please try again."}", android.widget.Toast.LENGTH_LONG).show()
    }
}

private fun money(value: Double): String =
    String.format(Locale.US, "%.2f", value)

@Composable
private fun StatCard(
    title: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(Modifier.padding(16.dp)) {
            Icon(icon, null, tint = Blue, modifier = Modifier.size(25.dp))
            Spacer(Modifier.height(10.dp))
            Text(value, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Navy)
            Text(title, color = Color.Gray, fontSize = 13.sp)
        }
    }
}

@Composable
private fun ActionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, null, tint = Blue, modifier = Modifier.size(30.dp))
            Spacer(Modifier.height(8.dp))
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Navy)
        }
    }
}

@Composable
private fun SimplePlaceholder(
    title: String,
    message: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(title, color = Navy, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(message, color = Color.Gray)
    }
}
