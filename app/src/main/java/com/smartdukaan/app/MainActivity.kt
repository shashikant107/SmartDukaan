package com.smartdukaan.app

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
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

private val Navy = Color(0xFF142D52)
private val Blue = Color(0xFF2878E5)
private val Bg = Color(0xFFF4F6FA)

private data class Product(
    val name: String,
    val category: String,
    val purchasePrice: Double,
    val sellingPrice: Double,
    val stock: Int
)

private fun loadProducts(context: Context): List<Product> {
    val saved = context.getSharedPreferences(
        "smart_dukaan", Context.MODE_PRIVATE
    ).getString("products", "[]") ?: "[]"

    return try {
        val array = JSONArray(saved)
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            Product(
                item.optString("name"),
                item.optString("category"),
                item.optDouble("purchasePrice"),
                item.optDouble("sellingPrice"),
                item.optInt("stock")
            )
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun saveProducts(context: Context, products: List<Product>) {
    val array = JSONArray()
    products.forEach { product ->
        array.put(JSONObject().apply {
            put("name", product.name)
            put("category", product.category)
            put("purchasePrice", product.purchasePrice)
            put("sellingPrice", product.sellingPrice)
            put("stock", product.stock)
        })
    }
    context.getSharedPreferences("smart_dukaan", Context.MODE_PRIVATE)
        .edit().putString("products", array.toString()).apply()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                SmartDukaanApp()
            }
        }
    }
}

@Composable
fun SmartDukaanApp() {
    val context = LocalContext.current
    val products = remember {
        mutableStateListOf<Product>().apply {
            addAll(loadProducts(context))
        }
    }

    var selected by remember { mutableIntStateOf(0) }
    var showAddProduct by remember { mutableStateOf(false) }
    var editingIndex by remember { mutableIntStateOf(-1) }
    var deletingIndex by remember { mutableIntStateOf(-1) }

    Scaffold(
        containerColor = Bg,
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                val tabs = listOf(
                    "Home" to Icons.Default.Home,
                    "Products" to Icons.Default.Inventory2,
                    "Orders" to Icons.Default.ReceiptLong,
                    "More" to Icons.Default.Menu
                )
                tabs.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selected == index,
                        onClick = { selected = index },
                        icon = {
                            Icon(tab.second, contentDescription = tab.first)
                        },
                        label = { Text(tab.first) }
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
        when (selected) {
            0 -> HomeScreen(
                products = products,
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

            2 -> SimplePlaceholder(
                "Orders",
                "Your customer orders will appear here.",
                Modifier.padding(padding)
            )

            else -> SimplePlaceholder(
                "More",
                "More Smart Dukaan features will be added here.",
                Modifier.padding(padding)
            )
        }
    }

    if (showAddProduct) {
        ProductDialog(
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
private fun HomeScreen(
    products: List<Product>,
    modifier: Modifier = Modifier,
    onAddProduct: () -> Unit,
    onViewProducts: () -> Unit
) {
    val lowStock = products.count { it.stock <= 5 }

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
                        "₹ 0.00",
                        color = Color.White,
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Start selling to see your sales",
                        color = Color.White.copy(alpha = .8f)
                    )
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
                StatCard("Orders", "0", Icons.Default.ShoppingBag,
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
private fun ProductDialog(
    initialProduct: Product? = null,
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
                modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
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
                    else -> null
                }
                if (error == null) {
                    onSave(Product(name.trim(), category.trim(), buy!!, sell!!, quantity!!))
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
