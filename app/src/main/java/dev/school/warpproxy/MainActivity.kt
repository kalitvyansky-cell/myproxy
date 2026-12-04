package dev.school.warpproxy

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { App() } } }
    }
}

@Composable
fun App() {
    var screen by remember { mutableStateOf("main") }
    if (screen == "main") MainScreen { screen = "settings" } else SettingsScreen { screen = "main" }
}

@Composable
fun MainScreen(openSettings: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val status by ProxyState.status.collectAsState()
    val log by ProxyState.log.collectAsState()
    val store = remember { SecureStore(ctx) }
    val s = remember { store.settings() }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    val running = status is Status.Running || status is Status.Starting
    val statusText = when (val st = status) {
        Status.Stopped -> "Остановлено"
        Status.Starting -> "Подключение…"
        is Status.Running -> if (st.latencyMs != null) "Подключено · ${st.latencyMs} мс" else "Туннель поднимается…"
        is Status.Error -> "Ошибка: ${st.message}"
    }
    val addr = "127.0.0.1:${s.socksPort}"

    Column(Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("WARP SOCKS5 прокси", style = MaterialTheme.typography.headlineSmall)
        Text(statusText, style = MaterialTheme.typography.titleMedium)

        Button(modifier = Modifier.fillMaxWidth(), onClick = {
            if (running) {
                ctx.startService(Intent(ctx, ProxyService::class.java).setAction(ProxyService.ACTION_STOP))
            } else {
                if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                ContextCompat.startForegroundService(ctx, Intent(ctx, ProxyService::class.java))
            }
        }) { Text(if (running) "Стоп" else "Старт") }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("SOCKS5: $addr", Modifier.weight(1f))
            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(addr)) }) { Text("Копировать") }
        }
        if (s.httpEnabled) Text("HTTP: 127.0.0.1:${s.httpPort}")

        OutlinedButton(onClick = openSettings) { Text("Настройки") }

        if (log.isNotEmpty()) {
            Text("Лог ядра", style = MaterialTheme.typography.titleSmall)
            Text(log.takeLast(15).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun SettingsScreen(back: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { SecureStore(ctx) }
    val init = remember { store.settings() }
    var endpoint by remember { mutableStateOf(init.endpoint) }
    var port by remember { mutableStateOf(init.port.toString()) }
    var sni by remember { mutableStateOf(init.sni) }
    var socksPort by remember { mutableStateOf(init.socksPort.toString()) }
    var user by remember { mutableStateOf(init.user) }
    var pass by remember { mutableStateOf(init.pass) }
    var http by remember { mutableStateOf(init.httpEnabled) }
    var httpPort by remember { mutableStateOf(init.httpPort.toString()) }

    Column(Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Настройки", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(endpoint, { endpoint = it }, label = { Text("Endpoint IP (v4/v6)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(port, { port = it.filter(Char::isDigit) }, label = { Text("Порт endpoint") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(sni, { sni = it }, label = { Text("SNI") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(socksPort, { socksPort = it.filter(Char::isDigit) }, label = { Text("Локальный порт SOCKS5") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(user, { user = it }, label = { Text("Логин (необязательно)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(pass, { pass = it }, label = { Text("Пароль (необязательно)") }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(http, { http = it }); Text("HTTP CONNECT прокси")
        }
        if (http) OutlinedTextField(httpPort, { httpPort = it.filter(Char::isDigit) }, label = { Text("Порт HTTP") }, modifier = Modifier.fillMaxWidth())
        Text("Изменения применяются при следующем нажатии «Старт».", style = MaterialTheme.typography.bodySmall)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                store.save(Settings(
                    endpoint.trim().ifEmpty { "162.159.198.2" },
                    port.toIntOrNull() ?: 443,
                    sni.trim().ifEmpty { "speed.cloudflare.com" },
                    socksPort.toIntOrNull() ?: 1080,
                    user, pass, http, httpPort.toIntOrNull() ?: 8080,
                ))
                back()
            }) { Text("Сохранить") }
            TextButton(onClick = back) { Text("Назад") }
        }
    }
}
