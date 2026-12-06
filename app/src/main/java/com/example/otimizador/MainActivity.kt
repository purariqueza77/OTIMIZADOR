package com.example.otimizador

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private var tick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { App(tick) } }
    }

    override fun onResume() {
        super.onResume()
        tick++
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(tick: Int) {
    var tab by remember { mutableIntStateOf(0) }
    val titles = listOf("Limpeza", "Bateria", "Armazenamento")

    Scaffold(topBar = { TopAppBar(title = { Text("Otimizador") }) }) { pad ->
        Column(Modifier.padding(pad)) {
            TabRow(selectedTabIndex = tab) {
                titles.forEachIndexed { i, t ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) })
                }
            }
            when (tab) {
                0 -> CleanTab(tick)
                1 -> BatteryTab(tick)
                else -> StorageTab(tick)
            }
        }
    }
}

private fun Context.open(action: String) =
    startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

@Composable
fun CleanTab(tick: Int) {
    val ctx = LocalContext.current
    var ram by remember(tick) { mutableStateOf(Optimizer.ram(ctx)) }
    val allowed = remember(tick) { Optimizer.hasUsageAccess(ctx) }
    var result by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)
    ) {
        Text("RAM livre: ${ram.availMb} MB de ${ram.totalMb} MB",
            style = MaterialTheme.typography.titleMedium)

        if (!allowed) {
            Text("Para encerrar apps em segundo plano, o app precisa da sua permissão de “Acesso ao uso”.")
            Button(onClick = { ctx.open(Settings.ACTION_USAGE_ACCESS_SETTINGS) }) {
                Text("Conceder permissão")
            }
        } else {
            Button(
                onClick = {
                    val before = ram.availMb
                    val n = Optimizer.cleanBackground(ctx)
                    ram = Optimizer.ram(ctx)
                    result = "$n apps encerrados · ${ram.availMb - before} MB liberados"
                },
                modifier = Modifier.size(160.dp)
            ) { Text("OTIMIZAR") }
        }
        result?.let { Text(it) }
    }
}

@Composable
fun BatteryTab(tick: Int) {
    val ctx = LocalContext.current
    val b = remember(tick) { Optimizer.battery(ctx) }

    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Nível: ${b.level}%  ·  ${if (b.charging) "carregando" else "descarregando"}")
        Text("Temperatura: ${"%.1f".format(b.tempC)} °C")
        Button(onClick = { ctx.open(Settings.ACTION_BATTERY_SAVER_SETTINGS) },
            modifier = Modifier.fillMaxWidth()) { Text("Modo economia de bateria") }
        OutlinedButton(onClick = { ctx.open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) },
            modifier = Modifier.fillMaxWidth()) { Text("Otimização de bateria por app") }
    }
}

@Composable
fun StorageTab(tick: Int) {
    val ctx = LocalContext.current
    var s by remember(tick) { mutableStateOf(Optimizer.storage()) }
    var msg by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Livre: ${"%.1f".format(s.freeGb)} GB de ${"%.1f".format(s.totalGb)} GB")
        Button(onClick = {
            msg = if (Optimizer.clearOwnCache(ctx)) "Cache do app limpo" else "Nada para limpar"
            s = Optimizer.storage()
        }, modifier = Modifier.fillMaxWidth()) { Text("Limpar cache deste app") }
        OutlinedButton(onClick = { ctx.open(Settings.ACTION_INTERNAL_STORAGE_SETTINGS) },
            modifier = Modifier.fillMaxWidth()) { Text("Abrir armazenamento do sistema") }
        msg?.let { Text(it) }
    }
}
