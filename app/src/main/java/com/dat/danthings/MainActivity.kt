package com.dat.danthings

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.work.*
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private var resumeTick by mutableIntStateOf(0)
    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Notifier.createChannel(this)
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)

        // Kiểm tra bản mới ngầm mỗi 6 giờ
        val req = PeriodicWorkRequestBuilder<UpdateWorker>(6, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(this)
            .enqueueUniquePeriodicWork("update_check", ExistingPeriodicWorkPolicy.KEEP, req)

        setContent { MaterialTheme { Screen(resumeTick) } }
    }

    override fun onResume() {
        super.onResume()
        resumeTick++ // để làm mới trạng thái quyền sau khi quay lại từ Cài đặt
    }
}

@Composable
fun Screen(tick: Int) {
    val ctx = LocalContext.current
    Surface(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.statusBarsPadding().navigationBarsPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { Text("Danthings", style = MaterialTheme.typography.headlineMedium) }
            item { UpdateCard() }
            item { Text("Tính năng", style = MaterialTheme.typography.titleMedium) }
            items(Features.all, key = { it.id }) { FeatureRow(it, tick) }
            item {
                OutlinedButton(
                    onClick = {
                        ctx.startActivity(
                            Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:${ctx.packageName}")
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Tắt tối ưu pin cho app (để Samsung không giết app)") }
            }
        }
    }
}

@Composable
fun FeatureRow(f: Feature, tick: Int) {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(FeatureStore.isEnabled(ctx, f.id)) }
    val granted = remember(tick) { f.isPermissionGranted(ctx) }

    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(f.title, style = MaterialTheme.typography.titleMedium)
                Text(f.description, style = MaterialTheme.typography.bodySmall)
                if (on && !granted) {
                    Text(
                        f.permissionHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = on && granted,
                onCheckedChange = { want ->
                    on = want
                    FeatureStore.setEnabled(ctx, f.id, want)
                    if (want && !granted) f.permissionIntent()?.let { ctx.startActivity(it) }
                }
            )
        }
    }
}

@Composable
fun UpdateCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Phiên bản hiện tại: ${Updater.currentName(ctx)}") }
    var info by remember { mutableStateOf<Updater.Info?>(null) }
    var busy by remember { mutableStateOf(false) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Cập nhật", style = MaterialTheme.typography.titleMedium)
            Text(status, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = {
                    scope.launch {
                        busy = true
                        status = "Đang kiểm tra..."
                        Updater.check(ctx)
                            .onSuccess {
                                info = it
                                status = if (it == null) "Đã là bản mới nhất (${Updater.currentName(ctx)})"
                                else "Có bản mới ${it.versionName}. ${it.notes}"
                            }
                            .onFailure { status = "Lỗi kiểm tra: ${it.message}" }
                        busy = false
                    }
                }) { Text("Kiểm tra") }

                info?.let { i ->
                    Button(enabled = !busy, onClick = {
                        scope.launch {
                            busy = true
                            try {
                                val apk = Updater.download(ctx, i) { p -> status = "Đang tải... $p%" }
                                status = "Đã tải xong, đang mở trình cài đặt"
                                Updater.install(ctx, apk)
                            } catch (e: Exception) {
                                status = "Lỗi tải: ${e.message}"
                            }
                            busy = false
                        }
                    }) { Text("Cập nhật ${i.versionName}") }
                }
            }
        }
    }
}
