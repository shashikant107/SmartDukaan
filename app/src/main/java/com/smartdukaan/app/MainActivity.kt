package com.smartdukaan.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Navy = Color(0xFF142D52)
private val Blue = Color(0xFF2878E5)
private val Bg = Color(0xFFF4F6FA)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Dashboard()
            }
        }
    }
}

@Composable
fun Dashboard() {
    var selected by remember { mutableIntStateOf(0) }

    Scaffold(
        containerColor = Bg,
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                val items = listOf(
                    "Home" to Icons.Default.Home,
                    "Products" to Icons.Default.Inventory2,
                    "Orders" to Icons.Default.ReceiptLong,
                    "More" to Icons.Default.Menu
                )
                items.forEachIndexed { index, item ->
                    NavigationBarItem(
                        selected = selected == index,
                        onClick = { selected = index },
                        icon = { Icon(item.second, contentDescription = item.first) },
                        label = { Text(item.first) }
                    )
                }
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("SMART DUKAAN", color = Navy,
                            fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                        Text("Your business, simplified",
                            color = Color.Gray, fontSize = 13.sp)
                    }
                    IconButton(onClick = {}) {
                        Icon(Icons.Default.Notifications,
                            contentDescription = "Notifications", tint = Navy)
                    }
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
                        Text("₹ 0.00", color = Color.White,
                            fontSize = 32.sp, fontWeight = FontWeight.Bold)
                        Text("Start selling to see your sales",
                            color = Color.White.copy(alpha = .8f))
                    }
                }
            }

            item {
                Text("Business Overview", color = Navy,
                    fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatCard("Orders", "0", Icons.Default.ShoppingBag,
                        Modifier.weight(1f))
                    StatCard("Products", "0", Icons.Default.Inventory2,
                        Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatCard("Customers", "0", Icons.Default.People,
                        Modifier.weight(1f))
                    StatCard("Low Stock", "0", Icons.Default.Warning,
                        Modifier.weight(1f))
                }
            }

            item {
                Text("Quick Actions", color = Navy,
                    fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionCard("Add Product", Icons.Default.AddBox,
                        Modifier.weight(1f))
                    ActionCard("View Orders", Icons.Default.ReceiptLong,
                        Modifier.weight(1f))
                }
            }

            item {
                Text("Recent Orders", color = Navy,
                    fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Card(colors = CardDefaults.cardColors(
                    containerColor = Color.White
                )) {
                    Column(
                        Modifier.fillMaxWidth().padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Default.ShoppingBag, null,
                            tint = Blue, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.height(8.dp))
                        Text("No orders yet", fontWeight = FontWeight.Bold)
                        Text("Your new customer orders will appear here.",
                            color = Color.Gray, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun StatCard(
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
            Text(value, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                color = Navy)
            Text(title, color = Color.Gray, fontSize = 13.sp)
        }
    }
}

@Composable
fun ActionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier
) {
    Card(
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
            Text(title, fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp, color = Navy)
        }
    }
}
